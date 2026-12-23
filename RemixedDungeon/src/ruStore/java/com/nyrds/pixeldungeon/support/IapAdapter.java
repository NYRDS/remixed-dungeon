package com.nyrds.pixeldungeon.support;

import android.app.Activity;
import android.content.Intent;
import androidx.annotation.NonNull;
import com.android.billingclient.api.AcknowledgePurchaseParams;
import com.android.billingclient.api.BillingClient;
import com.android.billingclient.api.BillingClientStateListener;
import com.android.billingclient.api.BillingResult;
import com.android.billingclient.api.PendingPurchasesParams;
import com.android.billingclient.api.QueryPurchasesParams;
// com.android.billingclient.api.Purchase clashes with the RuStore Purchase below -
// the one unavoidable FQN (Mike's rule: FQN only when two same-named classes coexist)
import com.nyrds.market.GoogleIapCheck;
import com.nyrds.market.GooglePlayServices;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.items.accessories.Accessory;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.game.Game;
import com.nyrds.platform.storage.Preferences;
import com.nyrds.platform.support.Iap;
import com.nyrds.platform.util.StringsManager;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Utils;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import ru.rustore.sdk.core.tasks.Task;
import ru.rustore.sdk.pay.RuStorePayClient;
import ru.rustore.sdk.pay.model.AcknowledgementState;
import ru.rustore.sdk.pay.model.PreferredPurchaseType;
import ru.rustore.sdk.pay.model.Product;
import ru.rustore.sdk.pay.model.ProductId;
import ru.rustore.sdk.pay.model.ProductPurchase;
import ru.rustore.sdk.pay.model.ProductPurchaseParams;
import ru.rustore.sdk.pay.model.ProductPurchaseResult;
import ru.rustore.sdk.pay.model.ProductPurchaseStatus;
import ru.rustore.sdk.pay.model.Purchase;
import ru.rustore.sdk.pay.model.PurchaseId;
import ru.rustore.sdk.pay.model.SdkTheme;

/**
 * ruStore flavor billing adapter (bd 5dn3). Charges go through the RuStore
 * Pay SDK only. Google Play Billing is wired read-only, so a player who
 * bought hats or supporter tiers on Google Play keeps them after switching
 * stores on the same device: purchases are queried, signature-verified and
 * acknowledged there, but nothing is ever bought via Play (Mike ruling
 * 2026-12-23). A sku missing from the RuStore console has no price and
 * cannot be bought in this build.
 *
 * The RuStore Pay client auto-initializes from manifest meta-data
 * (console_app_id_value / sdk_pay_scheme_value). All RuStore SDK entry points
 * are Throwable-guarded: on a device without RuStore services everything
 * degrades to a log line, never a crash, never a grant.
 *
 * Facade contract (Iap): sku strings arrive in arbitrary case and must be
 * lowercased here. onPurchasesUpdated() may fire ONLY on a successful purchase
 * state change - never on query failure or user cancel (it regrants cached
 * ownership state and fires the pending hat purchase callback).
 */
public class IapAdapter {

	private final Iap mIap;
	private final Map<String, Product> mProducts = new ConcurrentHashMap<>();
	private final Set<String> mOwnedSkus = ConcurrentHashMap.newKeySet();
	private volatile boolean mIsServiceConnected = false;

	// --- Google Play side (restore only) ---
	private final BillingClient mPlayClient;
	private final Set<String> mPlayOwnedSkus = ConcurrentHashMap.newKeySet();
	private final ConcurrentLinkedQueue<Runnable> mPlayRequests = new ConcurrentLinkedQueue<>();
	private boolean mPlayServiceConnected;
	private boolean mPlayServiceConnecting;

	// RuStore never reuses a product code once deleted: supporter_level_3 was
	// burned there in 2025, so the game sku is sold under this console code
	private static final String RUBY_GAME_SKU = "supporter_level_3";
	private static final String RUBY_RUSTORE_CODE = "supporter_level_3_ruby";

	// both take keys already lowercased
	private static String toRuStoreCode(String sku) {
		return RUBY_GAME_SKU.equals(sku) ? RUBY_RUSTORE_CODE : sku;
	}

	private static String toGameSku(String code) {
		return RUBY_RUSTORE_CODE.equals(code) ? RUBY_GAME_SKU : code;
	}

	public IapAdapter(Activity context, Iap iap) {
		mIap = iap;
		if (GooglePlayServices.googlePlayServicesUsable(context)) {
			mPlayClient = BillingClient.newBuilder(context)
					.enableAutoServiceReconnection()
					.enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
					// no purchase flow is ever launched here - the listener is
					// mandatory for the builder, that's all it is
					.setListener((billingResult, purchases) -> { })
					.build();
		} else {
			// no GMS on the device - Play inheritance silently unavailable
			mPlayClient = null;
		}
	}

	private RuStorePayClient client() {
		return RuStorePayClient.Companion.getInstance();
	}

	public void querySkuList(final List<String> skuList) {
		GameLoop.runOnMainThread(() -> {
			try {
				List<ProductId> ids = new ArrayList<>();
				for (String sku : skuList) {
					if (Accessory.nonIapSku(sku)) {
						// quest hats are never sold: don't even ask the console for them
						continue;
					}
					ids.add(new ProductId(toRuStoreCode(sku)));
				}
				client().getProductInteractor().getProducts(ids)
						.addOnSuccessListener(this::onProductsLoaded)
						.addOnFailureListener(e -> logFailure("products query failed", e));
			} catch (Throwable t) {
				EventCollector.logException(t, "Iap.querySkuList");
				GLog.w("RuStore products query error: %s", t.getMessage());
			}
		});
	}

	private void onProductsLoaded(List<Product> products) {
		for (Product product : products) {
			mProducts.put(toGameSku(product.getProductId().getValue().toLowerCase(Locale.ROOT)), product);
		}
		mIsServiceConnected = true;
	}

	public void queryPurchases() {
		GameLoop.runOnMainThread(() -> {
			try {
				// null filters (all optional in Kotlin): every purchase of this app
				// NOTE: the Kotlin $default bridges are synthetic - Java callers use
				// the full public methods; nullability verified in bytecode
				@SuppressWarnings("unchecked")
				Task<List<Purchase>> task = (Task<List<Purchase>>) (Task<?>) client().getPurchaseInteractor()
						.getPurchases(null, null, null);
				task.addOnSuccessListener(this::onPurchasesLoaded)
						.addOnFailureListener(e -> logFailure("purchases query failed", e));
			} catch (Throwable t) {
				EventCollector.logException(t, "Iap.queryPurchases");
				GLog.w("RuStore purchases query error: %s", t.getMessage());
			}
		});
		if (mPlayClient != null) {
			queryPlayPurchases();
		}
	}

	private void queryPlayPurchases() {
		executePlayRequest(() -> {
			QueryPurchasesParams params = QueryPurchasesParams.newBuilder()
					.setProductType(BillingClient.ProductType.INAPP)
					.build();
			mPlayClient.queryPurchasesAsync(params, (billingResult, purchases) -> {
				if (billingResult.getResponseCode() != BillingClient.BillingResponseCode.OK) {
					// signature mismatch (Play App Signing) or no Play account: no
					// inheritance, RuStore ownership unaffected - never notify here
					GLog.w("Play purchases query: %d %s", billingResult.getResponseCode(), billingResult.getDebugMessage());
					return;
				}
				boolean changed = false;
				for (com.android.billingclient.api.Purchase purchase : purchases) {
					if (handlePlayPurchase(purchase)) {
						changed = true;
					}
				}
				if (changed) {
					// Google grants arrived: regrant ownership state
					mIap.onPurchasesUpdated();
				}
			});
		});
	}

	private void startPlayConnection() {
		if (mPlayServiceConnecting) {
			return;
		}
		mPlayServiceConnecting = true;
		mPlayClient.startConnection(new BillingClientStateListener() {
			@Override
			public void onBillingSetupFinished(@NonNull BillingResult billingResult) {
				if (billingResult.getResponseCode() == BillingClient.BillingResponseCode.OK) {
					mPlayServiceConnected = true;
					// drain the requests queued while the service was connecting
					for (Runnable runnable = mPlayRequests.poll(); runnable != null; runnable = mPlayRequests.poll()) {
						getPlayExecutor().execute(runnable);
					}
				} else {
					GLog.w("Play billing connect: %d %s", billingResult.getResponseCode(), billingResult.getDebugMessage());
				}
				mPlayServiceConnecting = false;
			}

			@Override
			public void onBillingServiceDisconnected() {
				mPlayServiceConnected = false;
				mPlayServiceConnecting = false;
			}
		});
	}

	private void executePlayRequest(final Runnable runnable) {
		GameLoop.runOnMainThread(() -> {
			if (mPlayServiceConnected) {
				getPlayExecutor().execute(runnable);
			} else {
				mPlayRequests.add(runnable);
				startPlayConnection();
			}
		});
	}

	private Executor getPlayExecutor() {
		return Game.instance().serviceExecutor;
	}

	/**
	 * Verifies, acknowledges and records one Play purchase. Returns true if it
	 * added ownership the set did not have before.
	 */
	private boolean handlePlayPurchase(com.android.billingclient.api.Purchase purchase) {
		// bare Purchase = the RuStore one above; Play constants stay FQN
		if (purchase.getPurchaseState() != com.android.billingclient.api.Purchase.PurchaseState.PURCHASED) {
			return false;
		}
		if (!verifyPlaySignature(purchase.getOriginalJson(), purchase.getSignature())) {
			EventCollector.logException("bad play signature");
			return false;
		}
		if (!purchase.isAcknowledged()) {
			mPlayClient.acknowledgePurchase(
					AcknowledgePurchaseParams.newBuilder()
							.setPurchaseToken(purchase.getPurchaseToken())
							.build(),
					ackResult -> GLog.i("Play ack: %d %s", ackResult.getResponseCode(), ackResult.getDebugMessage()));
		}
		boolean changed = false;
		for (String product : purchase.getProducts()) {
			String sku = product.toLowerCase(Locale.ROOT);
			if (mPlayOwnedSkus.add(sku)) {
				changed = true;
			}
			String orderId = purchase.getOrderId();
			if (!orderId.isEmpty() && !Preferences.INSTANCE.getBoolean(orderId, false)) {
				String purchaseData = orderId + "," + purchase.getPackageName() + ","
						+ sku + "," + purchase.getPurchaseToken();
				EventCollector.logEvent("iap_data", purchaseData);
				Preferences.INSTANCE.put(orderId, true);
			}
		}
		return changed;
	}

	private boolean verifyPlaySignature(String signedData, String signature) {
		try {
			return GoogleIapCheck.verifyPurchase(StringsManager.getVar(R.string.iapKey), signedData, signature);
		} catch (IOException e) {
			EventCollector.logException(e, "Iap.verifyPlaySignature");
			return false;
		}
	}

	// ==================== RuStore side ====================

	private void onPurchasesLoaded(List<Purchase> purchases) {
		Set<String> fresh = ConcurrentHashMap.newKeySet();
		for (Purchase purchase : purchases) {
			if (!(purchase instanceof ProductPurchase)) {
				continue;
			}
			ProductPurchase productPurchase = (ProductPurchase) purchase;
			String sku = toGameSku(productPurchase.getProductId().getValue().toLowerCase(Locale.ROOT));
			ProductPurchaseStatus status = productPurchase.getStatus();

			if (status == ProductPurchaseStatus.CONFIRMED || status == ProductPurchaseStatus.PAID) {
				fresh.add(sku);
				if (status == ProductPurchaseStatus.PAID) {
					// interrupted two-step checkout: the payment is held, finalize it
					confirmPurchase(productPurchase.getPurchaseId());
				} else if (productPurchase.getAcknowledgementState() != AcknowledgementState.ACKNOWLEDGED) {
					acknowledgePurchase(productPurchase.getPurchaseId());
				}
				logPurchaseTelemetry(productPurchase, sku);
			}
		}

		if (!fresh.equals(mOwnedSkus)) {
			mOwnedSkus.clear();
			mOwnedSkus.addAll(fresh);
			// success only: a failed query must never regrant/wipe ownership state
			mIap.onPurchasesUpdated();
		}
	}

	private void confirmPurchase(PurchaseId purchaseId) {
		try {
			client().getPurchaseInteractor().confirmTwoStepPurchase(purchaseId, null)
					.addOnSuccessListener(u -> GLog.i("RuStore purchase %s confirmed", purchaseId.getValue()))
					.addOnFailureListener(e -> logFailure("confirm failed for " + purchaseId.getValue(), e));
		} catch (Throwable t) {
			EventCollector.logException(t, "Iap.confirmPurchase");
		}
	}

	private void acknowledgePurchase(PurchaseId purchaseId) {
		try {
			client().getPurchaseInteractor().updateAcknowledgementState(purchaseId, AcknowledgementState.ACKNOWLEDGED, null)
					.addOnSuccessListener(state -> GLog.i("RuStore purchase %s acknowledged: %s", purchaseId.getValue(), state))
					.addOnFailureListener(e -> logFailure("ack failed for " + purchaseId.getValue(), e));
		} catch (Throwable t) {
			EventCollector.logException(t, "Iap.acknowledgePurchase");
		}
	}

	private void logPurchaseTelemetry(ProductPurchase purchase, String sku) {
		String orderId = purchase.getOrderId() != null ? purchase.getOrderId().getValue() : "";
		if (orderId.isEmpty()) {
			return;
		}
		if (!Preferences.INSTANCE.getBoolean(orderId, false)) {
			String invoiceId = purchase.getInvoiceId() != null ? purchase.getInvoiceId().getValue() : "";
			String purchaseData = orderId + "," + invoiceId + "," + sku;
			EventCollector.logEvent("iap_data", purchaseData);
			GLog.i("RuStore iap_data: %s", purchaseData);
			Preferences.INSTANCE.put(orderId, true);
		}
	}

	public boolean checkPurchase(String item) {
		String sku = item.toLowerCase(Locale.ROOT);
		return mOwnedSkus.contains(sku) || mPlayOwnedSkus.contains(sku);
	}

	public String getSkuPrice(String sku) {
		Product product = mProducts.get(sku.toLowerCase(Locale.ROOT));
		return product != null ? product.getAmountLabel().getValue() : Utils.EMPTY_STRING;
	}

	public void doPurchase(final String productId) {
		GameLoop.runOnMainThread(() -> {
			try {
				String sku = productId.toLowerCase(Locale.ROOT);
				if (!mProducts.containsKey(sku)) {
					EventCollector.logException("No sku: |" + productId + "|");
					EventCollector.logEvent("iap_failed", "no_sku", productId);
					mIap.onPurchaseFailed();
					return;
				}
				// quantity/orderId/developerPayload/appUserId/appUserEmail are
				// nullable (null-checked only for productId) - nulls reproduce the
				// Kotlin defaults: auto orderId, quantity 1
				ProductPurchaseParams params = new ProductPurchaseParams(
						new ProductId(toRuStoreCode(sku)), null, null, null, null, null);

				// sdkTheme default = SdkTheme.LIGHT (verified in purchase$default)
				Task<ProductPurchaseResult> task = client().getPurchaseInteractor()
						.purchase(params, PreferredPurchaseType.ONE_STEP, SdkTheme.LIGHT, null);
				task.addOnSuccessListener(this::onPurchaseResult)
						.addOnFailureListener(e -> {
							// cancel or failure: never call onPurchasesUpdated here, the
							// pending hat callback would grant the item without a purchase
							logFailure("purchase of " + sku + " failed", e);
							EventCollector.logEvent("iap_failed", "rustore", e.getClass().getSimpleName());
							mIap.onPurchaseFailed();
						});
			} catch (Throwable t) {
				EventCollector.logException(t, "Iap.doRuStorePurchase");
				GLog.w("RuStore purchase error: %s", t.getMessage());
				mIap.onPurchaseFailed();
			}
		});
	}

	private void onPurchaseResult(ProductPurchaseResult result) {
		String sku = toGameSku(result.getProductId().getValue().toLowerCase(Locale.ROOT));
		mOwnedSkus.add(sku);
		if (result.getPurchaseId() != null) {
			acknowledgePurchase(result.getPurchaseId());
		}
		GLog.i("RuStore purchase success: %s", sku);
		mIap.onPurchasesUpdated();
	}

	public boolean isServiceConnected() {
		return mIsServiceConnected;
	}

	public void onNewIntent(Intent intent) {
		try {
			// restores the payment sheet when returning from banking apps / SBP;
			// sdkTheme is non-null-typed, LIGHT = the SDK Kotlin default
			client().getIntentInteractor().proceedIntent(intent, SdkTheme.LIGHT);
		} catch (Throwable t) {
			EventCollector.logException(t, "Iap.onNewIntent");
		}
	}

	private void logFailure(String what, Throwable e) {
		EventCollector.logException(e, "Iap." + what);
		GLog.w("RuStore %s: %s", what, e.getMessage());
	}
}
