package com.nyrds.pixeldungeon.support;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.platform.EventCollector;
import com.watabou.noosa.ReturnOnlyOnce;
import com.watabou.noosa.InterstitialPoint;
import java.util.Map;
import org.jetbrains.annotations.Nullable;

public class AdsUtilsCommon {

    static int bannerAttempts;
    static int interstitialAttempts;
    static int rvAttempts;

    public static void bannerFailed(IBannerProvider provider) {
        EventCollector.logEvent("banner load failed", provider.getClass().getSimpleName());
        incFailCount(AdsUtils.bannerFails,provider);
        //if(bannerAttempts-- > 0) {
        //    tryNextBanner();
        //}
    }

    static void interstitialFailed(IInterstitialProvider provider, InterstitialPoint retTo) {
        EventCollector.logEvent("interstitial load failed", provider.getClass().getSimpleName());
        incFailCount(AdsUtils.interstitialFails,provider);
        if(interstitialAttempts-- > 0) {
            tryNextInterstitial(retTo);
        } else {
            retTo.returnToWork(false);
        }
    }

    static void rewardVideoFailed(IRewardVideoProvider provider) {
        if(rvAttempts-- > 0) {
            incFailCount(AdsUtils.rewardVideoFails, provider);
        }
        EventCollector.logEvent("reward video load failed", provider.getClass().getSimpleName());
    }

    private static <T> void incFailCount(Map<T,Integer> map, T provider) {
        Integer failCount = map.get(provider);
        if(failCount!=null) {
            map.put(provider,failCount+1);
        } else {
            map.put(provider,1);
        }
    }

    @Nullable
    private static <T extends IProvider> T choseLessFailedFrom(Map<T,Integer> map, int maxFails) {
        int minima = Integer.MAX_VALUE;

        T chosenProvider = null;

        for (T provider: map.keySet()) {
            if(provider.isReady()) {
                Integer failRate = map.get(provider);
                if (failRate != null && failRate < minima) {
                    minima = failRate;
                    chosenProvider = provider;
                }
            }
        }

        if(minima<maxFails) {
            return chosenProvider;
        }
        return null;
    }

    private static void tryNextRewardVideo(final InterstitialPoint retTo) {
        final IRewardVideoProvider chosenProvider = choseLessFailedFrom(AdsUtils.rewardVideoFails, Integer.MAX_VALUE);

        if(chosenProvider!=null) {
            EventCollector.logEvent("trying reward video", chosenProvider.getClass().getSimpleName());
            GameLoop.runOnMainThread(() -> chosenProvider.showRewardVideo(retTo));
        } else {
            retTo.returnToWork(false);
        }
    }

    private static void tryNextInterstitial(final InterstitialPoint retTo) {
        final IInterstitialProvider chosenProvider = choseLessFailedFrom(AdsUtils.interstitialFails, Integer.MAX_VALUE);

        if(chosenProvider!=null) {
            EventCollector.logEvent("trying interstitial", chosenProvider.getClass().getSimpleName());
            GameLoop.runOnMainThread(() -> chosenProvider.showInterstitial(retTo));
        } else {
            retTo.returnToWork(false);
        }
    }

    static private void tryNextBanner() {
        IBannerProvider chosenProvider = choseLessFailedFrom(AdsUtils.bannerFails, Integer.MAX_VALUE);

        if(chosenProvider!=null) {
            EventCollector.logEvent("trying banner", chosenProvider.getClass().getSimpleName());
            GameLoop.runOnMainThread(chosenProvider::displayBanner);
        }
    }

    // one completion per show; every outcome is reported as ads_show / <type> / <result>
	static private class TrackedShow implements InterstitialPoint {
		private final InterstitialPoint target;
		private final String type;

		TrackedShow(InterstitialPoint target, String type) {
			this.target = target;
			this.type = type;
		}

		@Override
		public void returnToWork(boolean result) {
			EventCollector.logEvent("ads_show", type, result ? "completed" : "aborted");
			target.returnToWork(result);
		}
	}

    public static void displayTopBanner() {
        if(GamePreferences.vkPlayNoAds() || GamePreferences.playerIdNoAds()) {
            return;
        }
        if(AdsUtils.bannerIndex()<0) {
            tryNextBanner();
        }
    }

    public static void showInterstitial(InterstitialPoint retTo) {
        if(GamePreferences.vkPlayNoAds() || GamePreferences.playerIdNoAds()) {
            retTo.returnToWork(true);
            return;
        }
        interstitialAttempts = 3;
        // one completion per show: providers may report a failure and then a dismiss,
        // or (rewarded) a finish and then a close
        tryNextInterstitial(new ReturnOnlyOnce(retTo));
    }


    public static void showRewardVideo(InterstitialPoint retTo) {
        tryNextRewardVideo(new ReturnOnlyOnce(retTo));
    }


    public static boolean isRewardVideoReady() {
        for(IRewardVideoProvider provider: AdsUtils.rewardVideoFails.keySet()) {
            if(provider.isReady()) {
                return true;
            }
        }
        return false;
    }

    public static void rewardVideoLoaded(IRewardVideoProvider provider) {
        EventCollector.logEvent("reward video loaded", provider.getClass().getSimpleName());

    }

    interface IProvider {
        boolean isReady();
    }

    public interface IBannerProvider extends IProvider {
        void displayBanner();
    }

    public interface IInterstitialProvider extends IProvider  {
        void showInterstitial(final InterstitialPoint ret);
    }

    interface IRewardVideoProvider extends IProvider {
        void showRewardVideo(final InterstitialPoint ret);
    }
}
