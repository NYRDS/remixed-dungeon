package com.nyrds.platform.support;

import com.watabou.noosa.ReturnOnlyOnce;

public class Ads {
    // ad consent: a way back to the consent form where one was shown (googlePlay)
    public static boolean privacyOptionsRequired() {
    	return false;
    }
    
    public static void showPrivacyOptions() {
    }
    
    public static void removeEasyModeBanner() {}

    public static boolean isRewardVideoReady() {
        return false;
    }

    public static void displayEasyModeBanner() {
    }

    public static void displaySaveAndLoadAd(ReturnOnlyOnce returnOnlyOnce) {
        returnOnlyOnce.returnToWork(true);
    }
}
