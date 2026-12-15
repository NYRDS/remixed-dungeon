package com.nyrds.platform.app.client;

import com.badlogic.gdx.Files;
import com.github.xpenatan.gdx.backends.teavm.TeaPreloadApplicationListener;
import com.github.xpenatan.gdx.backends.teavm.assetloader.AssetLoaderListener;
import com.github.xpenatan.gdx.backends.teavm.assetloader.AssetType;
import com.github.xpenatan.gdx.backends.teavm.assetloader.TeaBlob;
import com.nyrds.platform.EventCollector;

/**
 * Boot preload with the lazy-load split (bd nc4c).
 *
 * The backend's stock TeaPreloadApplicationListener fetches every entry of
 * assets.txt before the first frame; make_webapp.py now lists only the
 * boot-critical files there and defers the rest to assets_deferred.txt (a
 * second preload() kicked once the app runs). The one thing the boot split
 * cannot express statically is WHICH locale file the player needs (the pref
 * lives in this browser's localStorage) - this listener adds it to the boot
 * queue dynamically, so the first StringsManager.useLocale always finds its
 * file in the in-memory FS. Missing locale files degrade to English strings,
 * exactly like a failed fetch did before the split.
 */
public class RpdPreloadApplicationListener extends TeaPreloadApplicationListener {

    @Override
    protected void setupPreloadAssets() {
        String locale = savedLocale();
        if (!locale.isEmpty() && !locale.equals("en")) {
            String resource = "strings_" + locale + ".json";
            addQueue();
            assetLoader.loadAsset(resource, AssetType.Binary, Files.FileType.Internal,
                    new AssetLoaderListener<TeaBlob>() {
                        @Override
                        public void onSuccess(String file, TeaBlob result) {
                            subtractQueue();
                        }

                        @Override
                        public void onFailure(String file) {
                            EventCollector.logEvent("boot_locale_fetch_failed", resource);
                            subtractQueue();
                        }
                    });
        }
        super.setupPreloadAssets();
    }

    /**
     * The locale the game will pick at startup: the saved pref if set, else
     * "en" (TeaVM's Locale.getDefault is baked at build time and resolves to
     * en for this build, so GamePreferences.uiLanguage()'s device-locale
     * fallback is en too - the same guess made here).
     */
    private static String savedLocale() {
        try {
            return readSavedLocale();
        } catch (Throwable t) {
            return "";
        }
    }

    @org.teavm.jso.JSBody(params = {}, script =
            "var keys = Object.keys(localStorage);"
            + "for (var i = 0; i < keys.length; i++) {"
            + "  var k = keys[i];"
            + "  if (k.indexOf('pref:app:RemixedDungeon') === 0) {"
            + "    try {"
            + "      var raw = JSON.parse(localStorage.getItem(k));"
            + "      var d = (raw && raw.data) ? raw.data : raw;"
            + "      if (d && typeof d.locale === 'string') { return d.locale; }"
            + "    } catch (e) {}"
            + "  }"
            + "}"
            + "return '';")
    private static native String readSavedLocale();
}