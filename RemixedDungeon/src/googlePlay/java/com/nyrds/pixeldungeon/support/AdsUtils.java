package com.nyrds.pixeldungeon.support;

import android.view.View;
import android.webkit.WebView;
import android.widget.LinearLayout;
import com.appodeal.ads.Appodeal;
import com.appodeal.ads.BannerView;
import com.google.android.gms.ads.AdView;
import com.google.android.gms.ads.MobileAds;
import com.google.android.gms.ads.initialization.InitializationStatus;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.app.RemixedDungeonApp;
import com.nyrds.platform.game.Game;
import com.nyrds.platform.support.AAdsComboProvider;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.Util;
import com.watabou.pixeldungeon.utils.GLog;
import com.yandex.mobile.ads.banner.BannerAdView;
import com.yandex.mobile.ads.common.AdRequest;
import com.yandex.mobile.ads.common.AdRequestError;
import com.yandex.mobile.ads.common.YandexAds;
import com.yandex.mobile.ads.interstitial.InterstitialAd;
import com.yandex.mobile.ads.interstitial.InterstitialAdLoadListener;
import com.yandex.mobile.ads.interstitial.InterstitialAdLoader;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jetbrains.annotations.NotNull;



//This is flavor specific class
public class AdsUtils {

    static Map<AdsUtilsCommon.IBannerProvider, Integer> bannerFails = new ConcurrentHashMap<>();
    static Map<AdsUtilsCommon.IInterstitialProvider, Integer> interstitialFails = new ConcurrentHashMap<>();
    static Map<AdsUtilsCommon.IRewardVideoProvider, Integer> rewardVideoFails = new ConcurrentHashMap<>();

    static InitializationStatus initializationStatus;
    static boolean YandexInitialized = false;

    static {
        try {
            if (Util.isDebug()) {
                // verbose ad request lifecycle in logcat, live-fill debugging
                YandexAds.enableLogging(true);
                GameLoop.runOnMainThread(AdsUtils::adsFillProbe);
            }
            YandexAds.initialize(RemixedDungeonApp.getContext(), () -> {
                YandexInitialized = true;
                EventCollector.logEvent("yandex_initialized");

            });

            bannerFails.put(new YandexBannerProvider(StringsManager.getVar(R.string.banner_yandex)), -2);
            interstitialFails.put(new YandexInterstitialProvider(StringsManager.getVar(R.string.interstitial_yandex)), -2);

            if (!RemixedDungeonApp.checkOwnSignature()) {
                bannerFails.put(new AAdsComboProvider(), 0);
                interstitialFails.put(new AAdsComboProvider(), 0);
            }
        } catch (Exception e) {
            EventCollector.logException(e,"AdsUtils init error");
        }
    }

    // the Google stack (AdMob + Appodeal) starts only once consent is resolved
    // (EuConsent). Without consent AdMob is never requested; Appodeal keeps its
    // own consent manager, which reads the same answer.
    static boolean googleStackInitialized = false;
    static boolean rewardVideoInit = false;

    static void onConsentResolved(boolean canRequestAds) {
		boolean admob = canRequestAds && !GamePreferences.uiLanguage().equals("ru");
        if (googleStackInitialized) {
            return;
        }
        googleStackInitialized = true;

        try {
            if (canRequestAds && !GamePreferences.uiLanguage().equals("ru")) {
                //AdMob
                MobileAds.initialize(RemixedDungeonApp.getContext(), initializationStatus -> {
                    AdsUtils.initializationStatus = initializationStatus;
                    var status = initializationStatus.getAdapterStatusMap();

                    String statusString = "";
                    for (var entry : status.entrySet()) {
                        statusString += entry.getKey() + " : " + entry.getValue().getInitializationState() + "\n";
                    }

                    EventCollector.logEvent("AdMob", "status", statusString);
                });

                bannerFails.put(new AdMobBannerProvider(StringsManager.getVar(R.string.easyModeAdUnitId)), -3);
                interstitialFails.put(new AdMobInterstitialProvider(StringsManager.getVar(R.string.saveLoadAdUnitId)), -3);
            }

            if (AppodealAdapter.usable()) {
                AppodealAdapter.init();
                bannerFails.put(AppodealBannerProvider.getInstance(), -1);
                interstitialFails.put(new AppodealInterstitialProvider(), -1);
            }

            if (rewardVideoInit) {
                addGoogleRewarded(canRequestAds);

			// release funnel: which ad networks are live for this session
			EventCollector.logEvent("ads_stack", "can=" + (canRequestAds ? 1 : 0),
					"admob=" + (admob ? 1 : 0) + " appodeal=" + (Appodeal.isInitialized(Appodeal.BANNER) ? 1 : 0) + " rw=1");
								GLog.debug("AdsTest: consent resolved, canRequestAds=%b admob=%b appodeal=%b lang=%s",
										canRequestAds, admob, Appodeal.isInitialized(Appodeal.BANNER), GamePreferences.uiLanguage());
            }
        } catch (Exception e) {
            EventCollector.logException(e,"AdsUtils google stack init error");
        }
    }

    private static void addGoogleRewarded(boolean canRequestAds) {
        if (AppodealAdapter.usable()) {
            rewardVideoFails.put(new AppodealRewardVideoProvider(), -1);
        }

        if (canRequestAds && !GamePreferences.uiLanguage().equals("ru")) {
            rewardVideoFails.put(new GoogleRewardVideoAds(StringsManager.getVar(R.string.cinemaRewardAdUnitId)), -20);
        }
    }


    // debug-only: one-shot demo-unit load proving the 8.x load path end-to-end,
    // result lands in logcat under the GAME tag
    static private InterstitialAdLoader mProbeLoader;

    static private void adsFillProbe() {
        mProbeLoader = new InterstitialAdLoader(RemixedDungeonApp.getContext());
        mProbeLoader.loadAd(new AdRequest.Builder("demo-interstitial-yandex").build(), new InterstitialAdLoadListener() {
            @Override
            public void onAdLoaded(@NotNull InterstitialAd ad) {
                GLog.debug("AdsTest: yandex demo interstitial LOADED");
            }

            @Override
            public void onAdFailedToLoad(@NotNull AdRequestError error) {
                GLog.w("AdsTest: yandex demo interstitial failed: %s", error.toString());
            }
        });
    }


    public static void initRewardVideo() {
        try {
            if (rewardVideoInit) {
                return;
            }
            rewardVideoInit = true;

            rewardVideoFails.put(new YandexRewardVideoAds(StringsManager.getVar(R.string.rewarded_yandex)), -2);

            if (googleStackInitialized) {
                addGoogleRewarded(EuConsent.canRequestAds());
            }

        } catch (Exception e) {
            EventCollector.logException(e,"AdsUtils init rw");
        }
    }

    public static void removeBannerView(int index, View adview) {
        boolean bannerFound = false;
        if (adview instanceof BannerView) {
            Appodeal.hide(Game.instance(), Appodeal.BANNER);
            bannerFound = true;
        }
        if (adview instanceof AdView) {
            ((AdView) adview).destroy();
            bannerFound = true;
        }
        if(adview instanceof BannerAdView) {
            ((BannerAdView) adview).destroy();
            bannerFound = true;
        }
        if(adview instanceof WebView) {
            ((WebView) adview).destroy();
            bannerFound = true;
        }

        if(bannerFound) {
            Game.instance().getLayout().removeViewAt(index);
        }
    }

    public static int bannerIndex() {
        final LinearLayout layout = Game.instance().getLayout();

        int childs = layout.getChildCount();
        for (int i = 0; i < childs; ++i) {
            View view = layout.getChildAt(i);
            if (view instanceof AdView || view instanceof WebView || view instanceof BannerView || view instanceof BannerAdView) {
                return i;
            }
        }
        return -1;
    }

}
