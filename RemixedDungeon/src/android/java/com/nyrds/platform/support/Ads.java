package com.nyrds.platform.support;

import android.view.View;
import android.widget.LinearLayout;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.support.AdsUtils;
import android.app.Activity;
import com.nyrds.pixeldungeon.ml.BuildConfig;
import com.nyrds.pixeldungeon.support.EuConsent;
import com.nyrds.pixeldungeon.support.AdsUtilsCommon;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.game.RemixedDungeon;
import com.nyrds.platform.game.Game;
import com.watabou.noosa.InterstitialPoint;

/**
 * Created by mike on 24.05.2016.
 */
public class Ads {

    private static boolean isSmallScreen() {
        return (GameLoop.width < 400 || GameLoop.height < 400);
    }

    public static void displayEasyModeBanner() {
        if (!isSmallScreen()) {
            AdsUtilsCommon.displayTopBanner();
        }
    }

    public static boolean isRewardVideoReady(){
        return AdsUtilsCommon.isRewardVideoReady();
    }

    public static void showRewardVideo(final InterstitialPoint work) {
        AdsUtilsCommon.showRewardVideo(work);
    }

    public static void displaySaveAndLoadAd(final InterstitialPoint work) {
        AdsUtilsCommon.showInterstitial(work);
    }

    // ad consent: a way back to the consent form where one was shown (googlePlay)
    public static boolean privacyOptionsRequired() {
		return BuildConfig.FLAVOR_market.equals("googlePlay") && EuConsent.privacyOptionsRequired();
    }
    
    public static void showPrivacyOptions() {
		if (BuildConfig.FLAVOR_market.equals("googlePlay")) {
			EuConsent.showPrivacyOptions((Activity) RemixedDungeon.instance());
		}
    }
    
    public static void removeEasyModeBanner() {
        GameLoop.runOnMainThread(() -> {
            int index = AdsUtils.bannerIndex();
            if (index >= 0) {
                View adview = Game.instance().getLayout().getChildAt(index);
                AdsUtils.removeBannerView(index, adview);
            }
        });
    }

    public static void updateBanner(final View view) {
        GameLoop.runOnMainThread(() -> {

            int index = AdsUtils.bannerIndex();
            final LinearLayout layout = Game.instance().getLayout();

            if (index >= 0) {

                View adview = layout.getChildAt(index);
                if(adview == view) {
                    return;
                }
                AdsUtils.removeBannerView(index, adview);
            }

            try {
                layout.addView(view, 0);
            } catch (IllegalStateException e) {
                EventCollector.logException(e);
            }
        });
    }
}
