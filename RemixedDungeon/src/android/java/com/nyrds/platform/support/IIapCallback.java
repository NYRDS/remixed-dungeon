package com.nyrds.platform.support;

public interface IIapCallback {
    void onPurchaseOk();

    // the flow was cancelled or failed: whatever was promised for onPurchaseOk is off
    default void onPurchaseFail() {
    }
}
