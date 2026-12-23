package com.nyrds.platform.support;

public interface IPurchasesUpdated {
    void onPurchasesUpdated();

    // the purchase flow ended without a purchase
    default void onPurchaseFailed() {
    }
}
