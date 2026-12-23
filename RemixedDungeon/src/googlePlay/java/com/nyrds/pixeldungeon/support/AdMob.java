package com.nyrds.pixeldungeon.support;

import com.google.android.gms.ads.AdRequest;

class AdMob {

    public static AdRequest makeAdRequest() {
        // Consent comes from the UMP flow (EuConsent): the SDK reads the IAB TCF
        // answer itself, and no request is made before canRequestAds().
        return new AdRequest.Builder().build();
    }
}
