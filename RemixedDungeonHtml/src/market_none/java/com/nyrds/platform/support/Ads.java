package com.nyrds.platform.support;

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

    // ad consent: a way back to the consent form where one was shown (googlePlay)
    public static boolean privacyOptionsRequired() {
    	return false;
    }
    
    public static void showPrivacyOptions() {
    }
    
    public static void removeEasyModeBanner() {
        // Banner ads are not supported in HTML version
        System.out.println("Banner ads not supported in HTML version");
    }

    public static void displaySaveAndLoadAd(Object returnOnlyOnce) {
        // Banner ads are not supported in HTML version
        System.out.println("Banner ads not supported in HTML version");
        // In HTML, we just call the callback immediately
        try {
            // Try to call returnToWork(true) on the returnOnlyOnce object
            returnOnlyOnce.getClass().getMethod("returnToWork", boolean.class).invoke(returnOnlyOnce, true);
        } catch (Exception e) {
            // If we can't call it, just ignore
            System.out.println("Could not call returnToWork on returnOnlyOnce");
        }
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