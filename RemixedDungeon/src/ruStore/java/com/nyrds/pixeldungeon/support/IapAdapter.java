package com.nyrds.pixeldungeon.support;

import android.app.Activity;
import android.content.Intent;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.android.billingclient.api.AcknowledgePurchaseParams;
import com.android.billingclient.api.BillingClient;
import com.android.billingclient.api.BillingClientStateListener;
import com.android.billingclient.api.BillingResult;
import com.android.billingclient.api.PendingPurchasesParams;
import com.android.billingclient.api.ProductDetails;
import com.android.billingclient.api.PurchasesResponseListener;
import com.android.billingclient.api.QueryProductDetailsParams;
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
import java.util.HashMap;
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
 * Composite billing adapter for the ruStore flavor: purchases happen ONLY via
 * the RuStore Pay SDK (billingclient is deprecated, payments stop with it;
 * auto-init from console_app_id_value / sdk_pay_scheme_value manifest
 * meta-data), but ownership ALSO inherits Google Play purchases read-only via
 * Play Billing (bd 5dn3) - a player switching stores on the same device keeps
 * hats and supporter tiers bought on Google Play. Play is never charged here.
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

	// --- Google Play restore-only side (bd 5dn3) ---
	private final BillingClient mPlayClient;
	private final Map<String, ProductDetails> mPlayProducts = new HashMap<>();
	private final Set<String> mPlayOwnedSkus = ConcurrentHashMap.newKeySet();
	private final ConcurrentLinkedQueue<Runnable> mPlayRequests = new ConcurrentLinkedQueue<>();
	private boolean mPlayServiceConnected;
	private boolean mPlayServiceConnecting;

	public IapAdapter(Activity context, Iap iap) {
		mIap = iap;
		BillingClient.Builder builder = BillingClient.newBuilder(context)
				.enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build());
		if (GooglePlayServices.googlePlayServicesUsable(context)) {
			// no PurchasesUpdatedListener: this client only reads and acknowledges,
			// it never launches a purchase flow
			builder.enableAutoServiceReconnection();
			mPlayClient = builder.build();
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
					Accessory accessory = Accessory.getByName(sku);
					if (accessory != null && accessory.nonIap()) {
						// quest hats are never sold: don't even ask the console for them
						continue;
					}
					ids.add(new ProductId(sku));
				}
				// products missing from RuStore Console are simply absent from the
				// result - their prices stay empty and the buy buttons disabled
				client().getProductInteractor().getProducts(ids)
						.addOnSuccessListener(this::onProductsLoaded)
						.addOnFailureListener(e -> logFailure("products query failed", e));
			} catch (Throwable t) {
				EventCollector.logException(t, "RuStoreIap.querySkuList");
				GLog.w("RuStore products query error: %s", t.getMessage());
			}
		});
		if (mPlayClient != null) {
			queryPlaySkuList(skuList);
		}
	}

	private void onProductsLoaded(List<Product> products) {
		for (Product product : products) {
			mProducts.put(product.getProductId().getValue().toLowerCase(Locale.ROOT), product);
		}
		mIsServiceConnected = true;
	}

	// ==================== Google Play restore-only ====================

	private void queryPlaySkuList(final List<String> skuList) {
		executePlayRequest(() -> {
			List<QueryProductDetailsParams.Product> productList = new ArrayList<>();
			for (String sku : skuList) {
				productList.add(QueryProductDetailsParams.Product.newBuilder()
						.setProductId(sku)
						.setProductType(BillingClient.ProductType.INAPP)
						.build());
			}
			QueryProductDetailsParams params = QueryProductDetailsParams.newBuilder()
					.setProductList(productList)
					.build();
			mPlayClient.queryProductDetailsAsync(params, (billingResult, result) -> {
				if (billingResult.getResponseCode() == BillingClient.BillingResponseCode.OK) {
					synchronized (mPlayProducts) {
						mPlayProducts.clear();
						for (ProductDetails productDetails : result.getProductDetailsList()) {
							mPlayProducts.put(productDetails.getProductId().toLowerCase(Locale.ROOT), productDetails);
						}
					}
				} else {
					GLog.w("Play products query: %d %s", billingResult.getResponseCode(), billingResult.getDebugMessage());
				}
			});
		});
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
				EventCollector.logException(t, "RuStoreIap.queryPurchases");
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
				Set<String> fresh = ConcurrentHashMap.newKeySet();
				for (com.android.billingclient.api.Purchase purchase : purchases) {
					// bare Purchase = the RuStore one above; Play constants stay FQN
					if (purchase.getPurchaseState() != com.android.billingclient.api.Purchase.PurchaseState.PURCHASED) {
						continue;
					}
					if (!verifyPlaySignature(purchase.getOriginalJson(), purchase.getSignature())) {
						EventCollector.logException("bad play signature");
						continue;
					}
					if (!purchase.isAcknowledged()) {
						mPlayClient.acknowledgePurchase(
								AcknowledgePurchaseParams.newBuilder()
										.setPurchaseToken(purchase.getPurchaseToken())
										.build(),
								ackResult -> GLog.i("Play ack: %d %s", ackResult.getResponseCode(), ackResult.getDebugMessage()));
					}
					for (String product : purchase.getProducts()) {
						String sku = product.toLowerCase(Locale.ROOT);
						fresh.add(sku);
						String orderId = purchase.getOrderId();
						if (!orderId.isEmpty() && !Preferences.INSTANCE.getBoolean(orderId, false)) {
							String purchaseData = orderId + "," + purchase.getPackageName() + ","
									+ sku + "," + purchase.getPurchaseToken();
							EventCollector.logEvent("iap_data", purchaseData);
							Preferences.INSTANCE.put(orderId, true);
						}
					}
				}
				if (!fresh.equals(mPlayOwnedSkus)) {
					mPlayOwnedSkus.clear();
					mPlayOwnedSkus.addAll(fresh);
					// Google grants arrived (or went away): regrant ownership state
					mIap.onPurchasesUpdated();
				}
			});
		});
	}

	private boolean verifyPlaySignature(String signedData, String signature) {
		try {
			return GoogleIapCheck.verifyPurchase(StringsManager.getVar(R.string.iapKey), signedData, signature);
		} catch (IOException e) {
			EventCollector.logException(e, "RuStoreIap.verifyPlaySignature");
			return false;
		}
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

	// ==================== RuStore side (unchanged) ====================

	private void onPurchasesLoaded(List<Purchase> purchases) {
		Set<String> fresh = ConcurrentHashMap.newKeySet();
		for (Purchase purchase : purchases) {
			if (!(purchase instanceof ProductPurchase)) {
				continue;
			}
			ProductPurchase productPurchase = (ProductPurchase) purchase;
			String sku = productPurchase.getProductId().getValue().toLowerCase(Locale.ROOT);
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
			EventCollector.logException(t, "RuStoreIap.confirmPurchase");
		}
	}

	private void acknowledgePurchase(PurchaseId purchaseId) {
		try {
			client().getPurchaseInteractor().updateAcknowledgementState(purchaseId, AcknowledgementState.ACKNOWLEDGED, null)
					.addOnSuccessListener(state -> GLog.i("RuStore purchase %s acknowledged: %s", purchaseId.getValue(), state))
					.addOnFailureListener(e -> logFailure("ack failed for " + purchaseId.getValue(), e));
		} catch (Throwable t) {
			EventCollector.logException(t, "RuStoreIap.acknowledgePurchase");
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
		String key = sku.toLowerCase(Locale.ROOT);
		Product product = mProducts.get(key);
		if (product != null) {
			return product.getAmountLabel().getValue();
		}
		// fallback: show the Google Play price for a sku RuStore doesn't carry yet
		synchronized (mPlayProducts) {
			ProductDetails details = mPlayProducts.get(key);
			if (details != null) {
				List<ProductDetails.OneTimePurchaseOfferDetails> offers = details.getOneTimePurchaseOfferDetailsList();
				if (offers != null && !offers.isEmpty()) {
					return offers.get(0).getFormattedPrice();
				}
			}
		}
		return Utils.EMPTY_STRING;
	}

	public void doPurchase(final String productId) {
		GameLoop.runOnMainThread(() -> {
			try {
				String sku = productId.toLowerCase(Locale.ROOT);
				if (!mProducts.containsKey(sku)) {
					EventCollector.logException("No sku: |" + productId + "|");
					return;
				}
				// quantity/orderId/developerPayload/appUserId/appUserEmail are
				// nullable (null-checked only for productId) - nulls reproduce the
				// Kotlin defaults: auto orderId, quantity 1
				ProductPurchaseParams params = new ProductPurchaseParams(
						new ProductId(sku), null, null, null, null, null);

				// sdkTheme default = SdkTheme.LIGHT (verified in purchase$default)
				Task<ProductPurchaseResult> task = client().getPurchaseInteractor()
						.purchase(params, PreferredPurchaseType.ONE_STEP, SdkTheme.LIGHT, null);
				task.addOnSuccessListener(this::onPurchaseResult)
						.addOnFailureListener(e -> {
							// cancel or failure: never call onPurchasesUpdated here, the
							// pending hat callback would grant the item without a purchase
							logFailure("purchase of " + sku + " failed", e);
						});
			} catch (Throwable t) {
				EventCollector.logException(t, "RuStoreIap.doPurchase");
				GLog.w("RuStore purchase error: %s", t.getMessage());
			}
		});
	}

	private void onPurchaseResult(ProductPurchaseResult result) {
		String sku = result.getProductId().getValue().toLowerCase(Locale.ROOT);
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
			EventCollector.logException(t, "RuStoreIap.onNewIntent");
		}
	}

	private void logFailure(String what, Throwable e) {
		EventCollector.logException(e, "RuStoreIap." + what);
		GLog.w("RuStore %s: %s", what, e.getMessage());
	}
}
