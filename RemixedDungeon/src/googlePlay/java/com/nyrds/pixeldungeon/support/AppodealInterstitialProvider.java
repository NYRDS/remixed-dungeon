package com.nyrds.pixeldungeon.support;

import com.appodeal.ads.Appodeal;
import com.appodeal.ads.InterstitialCallbacks;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.game.RemixedDungeon;
import com.watabou.noosa.InterstitialPoint;
import com.watabou.pixeldungeon.utils.Utils;

class AppodealInterstitialProvider implements AdsUtilsCommon.IInterstitialProvider {

    private InterstitialPoint returnTo = new Utils.SpuriousReturn();
    private boolean showing = false;

    @Override
    public void showInterstitial(InterstitialPoint ret) {
        AppodealAdapter.init();

        showing = true;
        returnTo = ret;

        Appodeal.setInterstitialCallbacks(new AppodealInterstitialCallbacks());

        if(!Appodeal.isLoaded(Appodeal.INTERSTITIAL)) {
            showFailed();
            return;
        }

        if(!Appodeal.show(RemixedDungeon.instance(), Appodeal.INTERSTITIAL)) {
            showFailed();
        }
    }

    private void showFailed() {
        showing = false;
        AdsUtilsCommon.interstitialFailed(AppodealInterstitialProvider.this, returnTo);
    }

    @Override
    public boolean isReady() {
        return Appodeal.isLoaded(Appodeal.INTERSTITIAL);
    }

    private class AppodealInterstitialCallbacks implements InterstitialCallbacks {
        @Override
        public void onInterstitialLoaded(boolean b) {
            EventCollector.logEvent("appodeal_interstitial_loaded");
        }

        @Override
        public void onInterstitialFailedToLoad() {
            EventCollector.logEvent("appodeal_interstitial_load_error");
            // auto-cache keeps loading in the background: this also fires with no
            // show request pending, and a stale returnTo would pop an unsolicited ad
            if (!showing) {
                return;
            }
            showFailed();
        }

        @Override
        public void onInterstitialShown() {
            EventCollector.logEvent("appodeal_interstitial_shown");
        }

        @Override
        public void onInterstitialShowFailed() {
            EventCollector.logEvent("appodeal_interstitial_show_error");
            if (!showing) {
                return;
            }
            showFailed();
        }

        @Override
        public void onInterstitialClicked() {
            EventCollector.logEvent("appodeal_interstitial_clicked");
        }

        @Override
        public void onInterstitialClosed() {
            showing = false;
            InterstitialPoint ret = returnTo;
            returnTo = new Utils.SpuriousReturn();
            ret.returnToWork(true);
        }

        @Override
        public void onInterstitialExpired() {
        }
    }
}
