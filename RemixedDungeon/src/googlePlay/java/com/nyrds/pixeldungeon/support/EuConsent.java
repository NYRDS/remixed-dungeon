package com.nyrds.pixeldungeon.support;
import android.app.Activity;
import android.content.Context;
import com.google.android.ump.ConsentDebugSettings;
import com.google.android.ump.ConsentInformation;
import com.google.android.ump.ConsentRequestParameters;
import com.google.android.ump.UserMessagingPlatform;
import com.nyrds.platform.EventCollector;
import com.nyrds.util.Util;
import com.watabou.pixeldungeon.utils.GLog;

/**
 * GDPR / regulated-states consent through Google's UMP SDK (replaces the
 * retired consent-library). Runs at every launch, before any AdMob request:
 * the form shows only where a privacy message is required, and the outcome
 * gates the direct AdMob stack (AdsUtils.onConsentResolved). Appodeal reads
 * the same IAB TCF answer its own consent manager, so it does not ask again.
 */
public class EuConsent {

    private static ConsentInformation consentInformation;
    private static Activity activity;

    private static long checkStartedAt;
    private static int statusAfterUpdate;
    private static String firstError;

    static public void check(final Activity activity) {
        checkStartedAt = System.currentTimeMillis();
        EuConsent.activity = activity;

        // UMP 4.x reads the display cutout off its "Google consent worker" thread
        // through activity.getWindow().getDecorView(). Game.onCreate never installs
        // content (setContentView lives in onResume), so that call builds the decor
        // concurrently with the framework's own install in performCreate - a torn
        // PhoneWindow then throws "Window couldn't find content container view" on
        // the main thread (32.4.fix.1, half of the Play installs on launch day).
        // Installed here first, on the main thread, the SDK's call is a plain read.
        activity.getWindow().getDecorView();

        consentInformation = UserMessagingPlatform.getConsentInformation(activity);

        ConsentRequestParameters.Builder params = new ConsentRequestParameters.Builder();
        if (Util.isDebug()) {
            // debug builds: exercise the form path everywhere (emulators are test devices)
            params.setConsentDebugSettings(new ConsentDebugSettings.Builder(activity)
                    .setDebugGeography(ConsentDebugSettings.DebugGeography.DEBUG_GEOGRAPHY_EEA)
                    .build());
        }

        consentInformation.requestConsentInfoUpdate(activity, params.build(),
                () -> {
                    // a status change between here and the form's dismissal = the form was answered
                    statusAfterUpdate = consentInformation.getConsentStatus();
                    UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity, formError -> {
                        if (formError != null) {
                            firstError = "form:" + formError.getErrorCode();
                            EventCollector.logEvent("ump_form_error",
                                    String.valueOf(formError.getErrorCode()), String.valueOf(formError.getMessage()));
                        }
                        consentResolved();
                    });
                },
                requestError -> {
                    // offline: the SDK falls back to the previous session's status
                    firstError = "info:" + requestError.getErrorCode();
                    EventCollector.logEvent("ump_info_update_error",
                            String.valueOf(requestError.getErrorCode()), String.valueOf(requestError.getMessage()));
                    consentResolved();
                });
    }

    static public boolean canRequestAds() {
        return consentInformation != null && consentInformation.canRequestAds();
    }

    // canRequestAds() is true after a refusal too (the SDK then allows limited ads);
    // personalized ads additionally need TCF purpose 1. The SDK keeps its answer in
    // the default SharedPreferences.
    static public boolean personalizedAllowed() {
        if (activity == null) {
            return false;
        }
        String purposes = activity.getSharedPreferences(activity.getPackageName() + "_preferences", Context.MODE_PRIVATE)
                .getString("IABTCF_PurposeConsents", "");
        return !purposes.isEmpty() && purposes.charAt(0) == '1';
    }

    private static void consentResolved() {
        boolean canRequestAds = consentInformation.canRequestAds();
        // release funnel: status after the flow, whether ads may be requested, are
        // personalized ads allowed, was a form answered, is the privacy entry point
        // offered, how long it took, first error
        EventCollector.logEvent("ads_consent",
                "status=" + consentInformation.getConsentStatus() + " can=" + (canRequestAds ? 1 : 0),
                "form=" + (statusAfterUpdate != consentInformation.getConsentStatus() ? 1 : 0)
                        + " pers=" + (personalizedAllowed() ? 1 : 0)
                        + " opt=" + (privacyOptionsRequired() ? 1 : 0)
                        + " ms=" + (System.currentTimeMillis() - checkStartedAt)
                        + (firstError == null ? "" : " err=" + firstError));
        GLog.debug("AdsTest: consent status=%d can=%b pers=%b formAnswered=%b err=%s",
                consentInformation.getConsentStatus(), canRequestAds, personalizedAllowed(),
                statusAfterUpdate != consentInformation.getConsentStatus(), firstError);
        AdsUtils.onConsentResolved(canRequestAds);
    }

    // Google requires a way back to the form wherever a message applied
    static public boolean privacyOptionsRequired() {
        return consentInformation != null
                && consentInformation.getPrivacyOptionsRequirementStatus()
                == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED;
    }

    static public void showPrivacyOptions(final Activity activity) {
        if (consentInformation == null) {
            return;
        }
        UserMessagingPlatform.showPrivacyOptionsForm(activity, formError -> {
            if (formError != null) {
                EventCollector.logEvent("ump_privacy_options_error", String.valueOf(formError.getErrorCode()), String.valueOf(formError.getMessage()));
            }
            EventCollector.logEvent("ump_privacy_options", "status", String.valueOf(consentInformation.getConsentStatus()));
        });
    }
}
