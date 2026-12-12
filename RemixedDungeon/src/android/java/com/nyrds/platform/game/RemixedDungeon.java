
package com.nyrds.platform.game;

import static com.nyrds.pixeldungeon.game.GameLoop.height;
import static com.nyrds.pixeldungeon.game.GameLoop.width;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import com.nyrds.LuaInterface;
import com.nyrds.market.MarketOptions;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.support.AdsUtils;
import com.nyrds.pixeldungeon.support.EuConsent;
import com.nyrds.pixeldungeon.support.PlayGamesAdapter;
import com.nyrds.platform.audio.MusicManager;
import com.nyrds.platform.audio.Sample;
import com.nyrds.platform.storage.AndroidSAF;
import com.nyrds.platform.storage.Preferences;
import com.nyrds.platform.util.Os;
import com.nyrds.util.ModdingMode;
import com.watabou.noosa.Scene;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.scenes.TitleScene;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Utils;

public class RemixedDungeon extends Game {

	public static final double[] MOVE_TIMEOUTS = new double[]{250, 500, 1000, 2000, 5000, 10000, 30000, 60000, Double.POSITIVE_INFINITY };
	private static boolean isDev = false;

	public RemixedDungeon() {
		super(TitleScene.class);

		// remix 0.5
		com.watabou.utils.Bundle.addAlias(
				com.watabou.pixeldungeon.items.food.Ration.class,
				"com.watabou.pixeldungeon.items.food.Food");
		// remix 23.1.alpha
		com.watabou.utils.Bundle.addAlias(
				com.nyrds.pixeldungeon.mobs.guts.SuspiciousRat.class,
				"com.nyrds.pixeldungeon.mobs.guts.Wererat");
		// remix 23.2.alpha
		com.watabou.utils.Bundle.addAlias(
				com.nyrds.pixeldungeon.items.guts.weapon.melee.Claymore.class,
				"com.nyrds.pixeldungeon.items.guts.weapon.melee.BroadSword");
		// remix 24
		com.watabou.utils.Bundle.addAlias(
				com.nyrds.pixeldungeon.items.accessories.Bowknot.class,
				"com.nyrds.pixeldungeon.items.accessories.BowTie");
		// remix 24
		com.watabou.utils.Bundle.addAlias(
				com.nyrds.pixeldungeon.items.accessories.Nightcap.class,
				"com.nyrds.pixeldungeon.items.accessories.SleepyHat");
		// remix 27.2.beta
		com.watabou.utils.Bundle.addAlias(
				com.nyrds.pixeldungeon.items.books.TomeOfKnowledge.class,
				"com.nyrds.pixeldungeon.items.books.SpellBook");

		com.watabou.utils.Bundle.addAlias(
				com.nyrds.pixeldungeon.mechanics.buffs.RageBuff.class,
			"com.watabou.pixeldungeon.items.quest.CorpseDust.UndeadRageAuraBuff"
		);

		com.watabou.utils.Bundle.addAlias(
				com.watabou.pixeldungeon.actors.mobs.FireElemental.class,
				"com.watabou.pixeldungeon.actors.mobs.Elemental"
		);

	}

    public static boolean isAlpha() {
        return GameLoop.version.contains("alpha") || isDev;
    }

	public static boolean isDev() {
		return isDev;
	}

    @Override
	protected void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);

		isDev = GameLoop.version.contains("in_dev");

		if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
			// debug builds: autostart the /debug endpoints so adb forward is enough
			// to drive the game (AboutScene 4-tap stays as the manual path)
			try {
				new com.nyrds.platform.app.WebServer(8080).start();
				GLog.debug("debug build: WebServer autostarted on port 8080");
			} catch (Exception e) {
				GLog.debug("WebServer autostart failed: %s", e.getMessage());
			}
		}

		EuConsent.check(this);
		playGamesAdapter = new PlayGamesAdapter();
    }

	@Override
	public void onResume() {
		super.onResume();

		GamePreferences.activeMod(ModdingMode.activeMod());

		ModdingMode.setClassicTextRenderingMode(GamePreferences.classicFont());

		GamePreferences.setSelectedLanguage();

		updateImmersiveMode();

		DisplayMetrics metrics = new DisplayMetrics();
		getWindowManager().getDefaultDisplay().getMetrics(metrics);
		boolean landscape = metrics.widthPixels > metrics.heightPixels;

		if (Preferences.INSTANCE.getBoolean(Preferences.KEY_LANDSCAPE, false) != landscape) {
			landscape(!landscape);
		}

		MusicManager.INSTANCE.enable(GamePreferences.music());
		Sample.INSTANCE.enable(GamePreferences.soundFx());

		if (Preferences.INSTANCE.getBoolean(Preferences.KEY_USE_PLAY_GAMES, false)) {
			playGamesAdapter.connect();
		}

		AdsUtils.initRewardVideo();
	}

	@Override
	public void onWindowFocusChanged(boolean hasFocus) {
		super.onWindowFocusChanged(hasFocus);

		if (!hasFocus) {
			GameLoop.forgetHeldKeys();
		}
		if (hasFocus) {
			updateImmersiveMode();
		}
	}

	@Override
	protected void onActivityResult(int requestCode, int resultCode, Intent data) {

		String extras = Utils.EMPTY_STRING;
		if(data!=null) {
			extras = Os.bundle2string(data.getExtras());
		}

		GLog.debug("onActivityResult(" + requestCode + "," + resultCode + "," + data +" "+extras);

		if(playGamesAdapter.onActivityResult(requestCode, resultCode, data)) {
			return;
		}

		if (requestCode == REQUEST_CODE_OPEN_DOCUMENT_TREE_MOD_DIR_INSTALL && resultCode == RESULT_OK && data != null) {
			Uri selectedDirectoryUri = data.getData();
			int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
			getContentResolver().takePersistableUriPermission(selectedDirectoryUri, flags);

			GLog.debug("for install selectedDirectoryUri="  + selectedDirectoryUri);
			AndroidSAF.pickModSourceDirectory(selectedDirectoryUri);
		}

		if (requestCode == REQUEST_CODE_OPEN_DOCUMENT_TREE_MOD_DIR_EXPORT && resultCode == RESULT_OK && data != null) {
			Uri selectedDirectoryUri = data.getData();
			int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
			getContentResolver().takePersistableUriPermission(selectedDirectoryUri, flags);

			GLog.debug("for export selectedDirectoryUri="  + selectedDirectoryUri);
			AndroidSAF.pickModDstDirectory(selectedDirectoryUri);
		}

		super.onActivityResult(requestCode, resultCode, data);
	}

	public static void switchNoFade(Class<? extends PixelScene> c) {
		PixelScene.noFade = true;
		GameLoop.switchScene(c);
	}

	public static boolean canDonate() {
		return MarketOptions.haveDonations() && Game.instance().iap.isReady();/* || Util.isDebug();*/
	}
	
	/*
	 * ---> Android Preferences
	 */

	public static void landscape(boolean value) {
		Game.instance()
				.setRequestedOrientation(value ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
						: ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
		Preferences.INSTANCE.put(Preferences.KEY_LANDSCAPE, value);
	}

	public static boolean storedLandscape() {
		return Preferences.INSTANCE.getBoolean(Preferences.KEY_LANDSCAPE, false);
	}

	public static boolean landscape() {
		return width > height;
	}


	@SuppressLint("NewApi")
	public static void updateImmersiveMode() {
		if (instance() != null) {
			boolean immersed = GamePreferences.immersed();
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
				// caveman: SYSTEM_UI_FLAG_* are dead no-ops on Android 15+ (API 35
				// enforces edge-to-edge, targetSdk 36) - the nav bar drew over the
				// game and the "immersed" pref did nothing (bd 02x). The controller
				// path is the supported way from API 30 on; transient bars by swipe
				// keeps the classic immersive UX.
				WindowInsetsController controller = instance().getWindow().getDecorView().getWindowInsetsController();
				if (controller != null) {
					if (immersed) {
						controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
						controller.hide(WindowInsets.Type.systemBars());
					} else {
						controller.show(WindowInsets.Type.systemBars());
					}
				}
			} else {
				instance().getWindow()
						.getDecorView()
						.setSystemUiVisibility(
								immersed ? View.SYSTEM_UI_FLAG_LAYOUT_STABLE
										| View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
										| View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
										| View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
										| View.SYSTEM_UI_FLAG_FULLSCREEN
										| View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
										: 0);
			}
		}
	}

	//Still here for lua scripts compatibility
	@LuaInterface
	public static Scene scene() {
		return GameLoop.scene();
	}

	@LuaInterface
	public static float getDifficultyFactor() {
		return GameLoop.getDifficultyFactor();
	}

	@LuaInterface
	public static void resetScene() {
		GameLoop.resetScene();
	}

	// Method for handling Lua callbacks by ID for item selection
	@LuaInterface
	public static void luaCallByGlobalId(int callbackId, Object... params) {
		com.nyrds.pixeldungeon.game.GameLoop.callByGlobalId(callbackId, params);
	}

}