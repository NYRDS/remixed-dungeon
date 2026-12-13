package com.nyrds.platform.support;

import com.watabou.noosa.InterstitialPoint;

/**
 * HTML version of Ads with market_none flavor
 */
public class Ads {
    public static void init() {
        // Ads are not supported in HTML version
        System.out.println("Ads initialization not supported in HTML version");
    }

    public static boolean isRewardVideoReady() {
        // Reward videos are not supported in HTML version
        return false;
    }

    public static void showRewardVideo(Object listener) {
        // Reward videos are not supported in HTML version
        System.out.println("Reward video not supported in HTML version");
    }

    public static void removeEasyModeBanner() {
        // Banner ads are not supported in HTML version
        System.out.println("Banner ads not supported in HTML version");
    }

    public static void displaySaveAndLoadAd(InterstitialPoint returnOnlyOnce) {
        // Banner ads are not supported in HTML version
        System.out.println("Banner ads not supported in HTML version");
        // No ad will show: resume the interrupted work right away.
        // (direct call — reflection is not on the TeaVM allowlist and would brick save/load)
        returnOnlyOnce.returnToWork(true);
    }

    public static void displayEasyModeBanner() {
        // Banner ads are not supported in HTML version
        System.out.println("Banner ads not supported in HTML version");
    }

    public static boolean isReady() {
        // Ads are not ready in HTML version
        return false;
    }
}