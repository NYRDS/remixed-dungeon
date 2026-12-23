package com.nyrds.pixeldungeon.game;

import android.annotation.SuppressLint;
import com.nyrds.LuaInterface;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.audio.MusicManager;
import com.nyrds.platform.audio.Sample;
import com.nyrds.platform.game.Game;
import com.nyrds.platform.game.RemixedDungeon;
import com.nyrds.platform.gfx.SystemText;
import com.nyrds.platform.storage.CommonPrefs;
import com.nyrds.platform.storage.Preferences;
import com.nyrds.platform.support.Ads;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.ModdingBase;
import com.nyrds.util.ModdingMode;
import com.nyrds.util.TranslationPacks;
import com.watabou.pixeldungeon.Assets;
import com.watabou.pixeldungeon.Badges;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.ui.ModsButton;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.pixeldungeon.windows.elements.Tool;
import java.util.Locale;
import java.util.UUID;

@LuaInterface
public class GamePreferences {

    // --nosound cli flag: audio stays off regardless of saved prefs
    public static boolean noSound = false;

    public static void zoom(double value) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_ZOOM, value);
    }

    public static double zoom() {
        return Preferences.INSTANCE.getDouble(CommonPrefs.KEY_ZOOM, 0);
    }

    public static void music(boolean value) {
        MusicManager.INSTANCE.enable(value && !noSound);
        Preferences.INSTANCE.put(CommonPrefs.KEY_MUSIC, value);
    }

    public static boolean music() {
        return Preferences.INSTANCE.getBoolean(CommonPrefs.KEY_MUSIC, true);
    }

    public static void soundFx(boolean value) {
        Sample.INSTANCE.enable(value && !noSound);
        Preferences.INSTANCE.put(CommonPrefs.KEY_SOUND_FX, value);
    }

    public static boolean soundFx() {
        return Preferences.INSTANCE.getBoolean(CommonPrefs.KEY_SOUND_FX, true);
    }

    public static int soundFxVolume() {
        return Preferences.INSTANCE.getInt(CommonPrefs.KEY_SOUND_FX_VOLUME, 10);
    }

    public static void soundFxVolume(int value) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_SOUND_FX_VOLUME, value);
    }

    public static void musicVolume(int value) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_MUSIC_VOLUME, value);
    }

    public static int musicVolume() {
        return Preferences.INSTANCE.getInt(CommonPrefs.KEY_MUSIC_VOLUME, 10);
    }

    public static void brightness(boolean value) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_BRIGHTNESS, value);
        if (GameLoop.scene() instanceof GameScene) {
            ((GameScene) GameLoop.scene()).brightness(value);
        }
    }

    public static boolean brightness() {
        return Preferences.INSTANCE.getBoolean(CommonPrefs.KEY_BRIGHTNESS,
                false);
    }

    private static void donated(int value) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_DONATED, value);
    }

    public static int donated() {
        return Preferences.INSTANCE.getInt(CommonPrefs.KEY_DONATED, 0);
    }

    public static boolean vkPlayNoAds() {
        return Preferences.INSTANCE.getBoolean(CommonPrefs.KEY_VKPLAY_NO_ADS, false);
    }

    public static void vkPlayNoAds(boolean value) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_VKPLAY_NO_ADS, value);
    }

    public static String vkPlayToken() {
        return Preferences.INSTANCE.getString(CommonPrefs.KEY_VKPLAY_TOKEN, "");
    }

    public static void vkPlayToken(String value) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_VKPLAY_TOKEN, value);
    }

    // supporter perks bound to a Player ID live while the external
    // subscription is active (or permanently once playerIdPermanent()) -
    // playerIdLevel() is re-derived from a server token at startup
    // (SupporterEntitlements.revalidate).
    public static int playerIdLevel() {
        return Preferences.INSTANCE.getInt(CommonPrefs.KEY_PLAYERID_LEVEL, 0);
    }

    public static void playerIdLevel(int value) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_PLAYERID_LEVEL, value);
    }

    // the service grants this after two full paid months without a refund:
    // the level then survives a lapse (SupporterEntitlements.revalidate)
    public static boolean playerIdPermanent() {
        return Preferences.INSTANCE.getBoolean(CommonPrefs.KEY_PLAYERID_PERMANENT, false);
    }

    public static void playerIdPermanent(boolean value) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_PLAYERID_PERMANENT, value);
    }

    public static boolean playerIdNoAds() {
        return playerIdLevel() > 0;
    }

    public static String playerIdToken() {
        return Preferences.INSTANCE.getString(CommonPrefs.KEY_PLAYERID_TOKEN, "");
    }

    public static void playerIdToken(String value) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_PLAYERID_TOKEN, value);
    }

    public static String playerIdDevice() {
        String device = Preferences.INSTANCE.getString(CommonPrefs.KEY_PLAYERID_DEVICE, "");
        if (device.isEmpty()) {
            device = UUID.randomUUID().toString();
            Preferences.INSTANCE.put(CommonPrefs.KEY_PLAYERID_DEVICE, device);
        }
        return device;
    }

    // VK Play PC owners stand as Ruby Pixel supporters (Mike ruling 2026-12-23)
    public static final int VK_PLAY_LEVEL = 3;

    // the effective supporter ladder: one-time IAP, time-boxed external
    // subscription and the VK Play entitlement compose
    // (docs/gameplay_design_decisions.md 2026-11-22)
    public static int supporterLevel() {
        int vkPlay = vkPlayNoAds() ? VK_PLAY_LEVEL : 0;
        return Math.max(Math.max(donated(), playerIdLevel()), vkPlay);
    }

    public static void lastClass(int value) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_LAST_CLASS, value);
    }

    public static int lastClass() {
        return Preferences.INSTANCE.getInt(CommonPrefs.KEY_LAST_CLASS, 0);
    }

    public static void intro(boolean value) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_INTRO, value);
    }

    public static boolean intro() {
        return Preferences.INSTANCE.getBoolean(CommonPrefs.KEY_INTRO, true);
    }

    public static String uiLanguage() {
        String deviceLocale = Locale.getDefault().getLanguage();
        EventCollector.setSessionData("device_locale", deviceLocale);
        return Preferences.INSTANCE.getString(CommonPrefs.KEY_LOCALE,
                deviceLocale);
    }

    public static void uiLanguage(String lang) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_LOCALE, lang);

        // translation-pack layering is driven by the picker path
        // (TranslationPacks.selectLanguage) - not here: the boot-time
        // uiLanguage() re-apply must never mutate the mod stack
        setSelectedLanguage();
        GameLoop.resetScene();
    }

    public static void version(int value)  {
        Preferences.INSTANCE.put( CommonPrefs.KEY_VERSION, value );
    }

    public static int version() {
        return Preferences.INSTANCE.getInt( CommonPrefs.KEY_VERSION, 0 );
    }

    public static void versionString(String value)  {
        Preferences.INSTANCE.put( CommonPrefs.KEY_VERSION_STRING, value );
    }

    public static String versionString() {
        return Preferences.INSTANCE.getString( CommonPrefs.KEY_VERSION_STRING, Utils.UNKNOWN);
    }

    public static void fontScale(int value) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_FONT_SCALE, value);
        SystemText.updateFontScale();
    }

    public static int fontScale() {
        return Preferences.INSTANCE.getInt(CommonPrefs.KEY_FONT_SCALE, 0);
    }

    public static boolean classicFont() {
        boolean val = Preferences.INSTANCE.getBoolean(CommonPrefs.KEY_CLASSIC_FONT, false);
        ModdingMode.setClassicTextRenderingMode(val);
        return val;
    }

    public static void classicFont(boolean value) {
        ModdingMode.setClassicTextRenderingMode(value);
        Preferences.INSTANCE.put(CommonPrefs.KEY_CLASSIC_FONT, value);
    }

    /**
     * Sets the mod stack from a "|"-joined string, highest priority first
     * ("ModA|ModB"). A single name is a stack of one; "Remixed" clears it.
     */
    public static void activeMods(String mods) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_ACTIVE_MOD, mods);
        ModdingMode.selectMod(activeMods());

        setSelectedLanguage();

        EventCollector.setSessionData("RPD_active_mod", ModdingBase.activeMod());
        EventCollector.setSessionData("active_mod_version", Integer.toString(ModdingBase.activeModVersion()));
        ModsButton.modUpdated();
    }

    public static void activeMod(String mod) {
        activeMods(mod);
    }

    // raw pref value - may be a "|"-joined stack; use ModdingBase.activeMod()
    // where a single mod name is needed (saves, rankings, display)
    public static String activeMods() {
        return Preferences.INSTANCE.getString(CommonPrefs.KEY_ACTIVE_MOD, ModdingBase.REMIXED);
    }

    public static String activeMod() {
        return activeMods();
    }

    public static boolean realtime() {
            return Preferences.INSTANCE.getBoolean(CommonPrefs.KEY_REALTIME, false);
    }

    public static void realtime(boolean value) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_REALTIME, value);
    }

    // *** IMMERSIVE MODE ****
    @SuppressLint("NewApi")
    public static void immerse(boolean value) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_IMMERSIVE, value);

        GameLoop.runOnMainThread(() -> {
            RemixedDungeon.updateImmersiveMode();
            GameLoop.setNeedSceneRestart();
        });
    }

    public static boolean immersed() {
        return Preferences.INSTANCE
                .getBoolean(CommonPrefs.KEY_IMMERSIVE, true);
    }

    /**
     * Numbered keyboard hints on dialog buttons (digit keys click the Nth
     * button, like the quickslot hotkey labels). Desktop-first feature:
     * default ON everywhere except Android touch devices.
     */
    public static boolean keyHints() {
        return Preferences.INSTANCE
                .getBoolean(CommonPrefs.KEY_KEY_HINTS, !Utils.isAndroid());
    }

    public static void keyHints(boolean value) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_KEY_HINTS, value);
    }

    /*
     * <---Purchases
     */
    static public void setDonationLevel(int level) {

        if(level > 0) {
            Ads.removeEasyModeBanner();
        }

        if (level < donated()) {
            return;
        }

        if (donated() == 0 && level != 0) {
            GameLoop.pushUiTask(() -> {
                Sample.INSTANCE.play(Assets.SND_GOLD);
                Badges.validateSupporter();
            });
        }
        donated(level);
    }

    public static void setDifficulty(int _difficulty) {
        GameLoop.setDifficulty(_difficulty);
        Game.syncAdsState();
    }

    //--- Move timeouts
    public static int moveTimeout() {
        return Preferences.INSTANCE.getInt(CommonPrefs.KEY_MOVE_TIMEOUT, Integer.MAX_VALUE);
    }

    public static void moveTimeout(int value) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_MOVE_TIMEOUT,value);
    }

    public static int limitTimeoutIndex(int value) {
        return 	Math.max(Math.min(value, GameLoop.MOVE_TIMEOUTS.length-1),0);
    }

    public static double getMoveTimeout() {
        return GameLoop.MOVE_TIMEOUTS[limitTimeoutIndex(moveTimeout())];
    }

    public static int quickSlots() {
        return Preferences.INSTANCE.getInt(CommonPrefs.KEY_QUICKSLOTS, -1);
}

    public static void quickSlots(int slots) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_QUICKSLOTS, slots);
        if (GameLoop.scene() instanceof GameScene) {
            ((GameScene) GameLoop.scene()).updateToolbar(false);
        }
    }

    public static String toolStyle() {
        return Preferences.INSTANCE.getString(CommonPrefs.KEY_TOOL_STYLE, Tool.Size.Std.name());
    }

    public static void toolStyle(String style) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_TOOL_STYLE, style);
        if (GameLoop.scene() instanceof GameScene) {
            ((GameScene) GameLoop.scene()).updateToolbar(true);
        }
    }

    public static Boolean handedness() {
        return Preferences.INSTANCE.getBoolean(CommonPrefs.KEY_HANDEDNESS, false);
    }

    public static void handedness(Boolean left) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_HANDEDNESS, left);
        if (GameLoop.scene() instanceof GameScene) {
            ((GameScene) GameLoop.scene()).updateToolbar(false);
        }
    }

    static public void useLocale(String lang) {
        EventCollector.setSessionData("Locale", lang);

        Locale locale = new Locale(lang);

        if (lang.equals("pt_BR")) {
            locale = new Locale("pt", "BR");
        }

        if (lang.equals("zh_CN")) {
            locale = new Locale("zh", "CN");
        }

        if (lang.equals("zh_TW")) {
            locale = new Locale("zh", "TW");
        }

        StringsManager.useLocale(locale, lang);
        GameLoop.pushUiTask(SystemText::invalidate);

    }

    public static void setSelectedLanguage() {
        useLocale(uiLanguage());
    }

    public static void fps_limit(int value) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_FPS_LIMIT, value);
    }

    public static int fps_limit() {
        return Preferences.INSTANCE.getInt(CommonPrefs.KEY_FPS_LIMIT, 1);
    }
}
