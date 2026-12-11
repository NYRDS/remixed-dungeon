package com.watabou.pixeldungeon.windows;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.windows.ScriptedWindow;
import com.nyrds.platform.util.StringsManager;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.platform.EventCollector;
import java.lang.ref.WeakReference;
import com.watabou.pixeldungeon.Badges;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.ui.Window;
import com.watabou.pixeldungeon.utils.GLog;

/**
 * The ranking-window shell (windows r2 s6): the layout moved to
 * scripts/windows/wndRanking.lua (stats/items/badges tabs); this class keeps
 * the background save load (the java thread + the busy window) - the load
 * swaps the live Dungeon, so it must not run on the UI thread.
 */
@LuaInterface
public class WndRanking {

	private static WeakReference<Window> busy;

	public static void show(final String gameFile) {
		// the loading placeholder (the java busy spinner window) - hidden
		// when the load lands
		busy = new WeakReference<>(ScriptedWindow.show("wndRankingLoading"));

		Thread thread = new Thread() {
			@Override
			public void run() {
				String error = null;
				try {
					Badges.loadGlobal();
					Dungeon.loadGameForRankings(gameFile);
				} catch (Exception e) {
					EventCollector.logException(e);
					// caveman: getMessage() alone is null for NPEs - the user would
					// see a bare "null" error window with nothing to triage from
					error = e.toString();
				}

				final String finalError = error;
				GameLoop.pushUiTask(() -> {
					Window loading = busy != null ? busy.get() : null;
					if (loading != null) {
						loading.hide();
					}
					if (finalError == null) {
						ScriptedWindow.show("wndRanking");
					} else {
						GameLoop.addToScene(new WndError(StringsManager.getVar(com.nyrds.pixeldungeon.ml.R.string.WndRanking_Error) + "\n" + finalError));
					}
				});
			}
		};
		thread.start();
	}
}
