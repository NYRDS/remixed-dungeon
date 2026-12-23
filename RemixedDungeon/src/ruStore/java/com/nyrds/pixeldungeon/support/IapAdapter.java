package com.nyrds.pixeldungeon.support;

import android.app.Activity;
import android.content.Intent;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.items.accessories.Accessory;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.storage.Preferences;
import com.nyrds.platform.support.Iap;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Utils;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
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
 * RuStore billing adapter on the Pay SDK (ru.rustore.sdk:pay - billingclient is
 * deprecated, payments stop with it). The client auto-initializes from manifest
 * meta-data (console_app_id_value / sdk_pay_scheme_value).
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

	public IapAdapter(Activity context, Iap iap) {
		mIap = iap;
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
	}

	private void onProductsLoaded(List<Product> products) {
		for (Product product : products) {
			mProducts.put(product.getProductId().getValue().toLowerCase(Locale.ROOT), product);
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
				EventCollector.logException(t, "RuStoreIap.queryPurchases");
				GLog.w("RuStore purchases query error: %s", t.getMessage());
			}
		});
	}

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

		mOwnedSkus.clear();
		mOwnedSkus.addAll(fresh);
		// success only: a failed query must never regrant/wipe ownership state
		mIap.onPurchasesUpdated();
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
		return mOwnedSkus.contains(item.toLowerCase(Locale.ROOT));
	}

	public String getSkuPrice(String sku) {
		Product product = mProducts.get(sku.toLowerCase(Locale.ROOT));
		if (product != null) {
			return product.getAmountLabel().getValue();
		}
		return Utils.EMPTY_STRING;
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
						new ProductId(sku), null, null, null, null, null);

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
				EventCollector.logException(t, "RuStoreIap.doPurchase");
				GLog.w("RuStore purchase error: %s", t.getMessage());
				mIap.onPurchaseFailed();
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
