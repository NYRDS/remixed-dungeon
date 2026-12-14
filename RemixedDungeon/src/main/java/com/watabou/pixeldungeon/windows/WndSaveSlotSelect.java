package com.watabou.pixeldungeon.windows;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.windows.ScriptedWindow;
import com.nyrds.platform.game.Game;
import com.nyrds.platform.game.RemixedDungeon;
import com.nyrds.platform.storage.FileSystem;
import com.nyrds.platform.storage.SaveIO;
import com.nyrds.platform.storage.SaveSlots;
import com.nyrds.platform.storage.SaveUtils;
import com.nyrds.platform.support.Ads;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.ModdingBase;
import com.nyrds.util.Util;
import com.watabou.noosa.InterstitialPoint;
import com.watabou.noosa.ReturnOnlyOnce;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.GamesInProgress;
import com.watabou.pixeldungeon.actors.hero.HeroClass;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.ui.DonateButton;
import com.watabou.pixeldungeon.utils.Utils;

import java.util.Calendar;

/**
 * The save/load slot-picker API shell (windows r2 s6): the layout moved to
 * scripts/windows/wndSaveSlotSelect.lua (the ScriptedWindow tab pages); this
 * class keeps the java-side machinery the lua window calls - slot data, the
 * ad-gated save/load flow, the delete confirm, the donate button and the
 * Play Games sync actions (platform channels stay java, Mike's ruling).
 */
@LuaInterface
public class WndSaveSlotSelect implements InterstitialPoint {

	private static boolean saving;
	private static String title;
	private static int difficulty;

	// the slot the ad flow picked (openSlot/openAutoSave record it)
	private static String pendingSlot;

	public static void show(boolean _saving, String _title) {
		show(_saving, _title, GameLoop.getDifficulty());
	}

	public static void show(boolean _saving, String _title, int _difficulty) {
		saving = _saving;
		title = _title;
		difficulty = Util.clamp(_difficulty, 0, 3);
		ScriptedWindow.show("wndSaveSlotSelect", _saving, _title, difficulty);
	}

	// "d:%2d l:%2d 12/13 14:03" or "" - the slot button label
	@LuaInterface
	public static String slotInfoText(int index, int forDifficulty) {
		GamesInProgress.Info info = SaveUtils.slotInfo(getSlotToLoad(index, forDifficulty), Dungeon.heroClass);
		if (info != null) {
			if (info.timestamp > 0) {
				Calendar cal = Calendar.getInstance();
				cal.setTimeInMillis(info.timestamp);
				return Utils.format("d:%2d l:%2d %02d/%02d %02d:%02d",
						info.depth, info.level,
						cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH),
						cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE));
			}
			return Utils.format("d:%2d l:%2d", info.depth, info.level);
		}
		return Utils.EMPTY_STRING;
	}

	// the slot files exist but do not parse - render as broken, offer delete
	@LuaInterface
	public static boolean slotBroken(int index, int forDifficulty) {
		String localName = getSlotToLoad(index, forDifficulty) + "/" + SaveUtils.gameFile(Dungeon.heroClass);
		return GamesInProgress.fileBroken(localName);
	}

	@LuaInterface
	public static boolean slotUsed(int index, int forDifficulty) {
		return SaveUtils.slotUsed(getSlotToLoad(index, forDifficulty), Dungeon.heroClass);
	}

	@LuaInterface
	public static boolean autoSaveUsed(int forDifficulty) {
		return SaveUtils.slotUsed(SaveUtils.getAutoSave(forDifficulty), Dungeon.heroClass);
	}

	// the java onSelect: save into the picked slot, then the ad-gated load
	@LuaInterface
	public static void openSlot(int index, int forDifficulty) {
		int savedDifficulty = difficulty;
		difficulty = Util.clamp(forDifficulty, 0, 3);
		if (saving) {
			Dungeon.save(false);
			// the slot copy below reads the files the save just wrote - drain
			// the async save queue first or it would copy stale bytes
			SaveIO.flush(3000);
			String slot = SaveUtils.buildSlotFromTag(Integer.toString(index + 1), difficulty);
			SaveUtils.copySaveToSlot(slot, Dungeon.heroClass);
		}
		showAd(getSlotToLoad(index, difficulty));
		difficulty = savedDifficulty;
	}

	@LuaInterface
	public static void openAutoSave(int forDifficulty) {
		int savedDifficulty = difficulty;
		difficulty = Util.clamp(forDifficulty, 0, 3);
		showAd(SaveUtils.getAutoSave(difficulty));
		difficulty = savedDifficulty;
	}

	// the Undo row: restore the state from before the last slot load / new game
	@LuaInterface
	public static boolean preLoadUsed(int forDifficulty) {
		return SaveUtils.slotUsed(SaveUtils.getPreLoad(), Dungeon.heroClass);
	}

	@LuaInterface
	public static void openPreLoad(int forDifficulty) {
		int savedDifficulty = difficulty;
		difficulty = Util.clamp(forDifficulty, 0, 3);
		showAd(SaveUtils.getPreLoad(difficulty));
		difficulty = savedDifficulty;
	}

	// the delete button: the confirm dialog stays java (WndOptions base),
	// then the slots are purged and the lua window re-shows
	@LuaInterface
	public static void deleteSlot(final int index, final int forDifficulty) {
		WndOptions reallyDelete = new WndOptions(StringsManager.getVar(R.string.WndSaveSlotSelect_Delete_Title), Utils.EMPTY_STRING,
				StringsManager.getVar(R.string.WndSaveSlotSelect_Delete_Yes),
				StringsManager.getVar(R.string.WndSaveSlotSelect_Delete_No)) {
			@Override
			public void onSelect(int choice) {
				if (choice == 0) {
					int savedDifficulty = difficulty;
					difficulty = Util.clamp(forDifficulty, 0, 3);
					// the anonymous WndOptions carries its own title/message
					// fields - the picker state is the outer statics
					while (SaveUtils.slotUsed(getSlotToLoad(index, difficulty), Dungeon.heroClass)) {
						SaveUtils.deleteSaveFromSlot(getSlotToLoad(index, difficulty), Dungeon.heroClass);
					}
					difficulty = savedDifficulty;
					WndSaveSlotSelect.show(WndSaveSlotSelect.saving, WndSaveSlotSelect.title);
				}
			}
		};
		GameScene.show(reallyDelete);
	}

	@LuaInterface
	public static boolean canDonate() {
		return GamePreferences.donated() == 0 && RemixedDungeon.canDonate();
	}

	// the ready donate button for the lua bottom row (payment UI stays java).
	// The dialogs stack onto the LIVE picker window - by the time the button
	// is clickable, ScriptedWindow.lastShown() is this very window (the ctor
	// registers it after the build, so the parent resolves at click time)
	@LuaInterface
	public static DonateButton donateButton() {
		return new DonateButton(ScriptedWindow.lastShown());
	}

	// ==== Play Games (the sync buttons only exist when connected) ====

	@LuaInterface
	public static boolean playGamesConnected() {
		return Game.instance().playGamesAdapter.isConnected();
	}

	@LuaInterface
	public static boolean slotHasSnapshot(int index) {
		String snapshotId = slotNameFromIndex(index) + "_" + Dungeon.heroClass.toString();
		return Game.instance().playGamesAdapter.haveSnapshot(snapshotId);
	}

	@LuaInterface
	public static void syncSlot(int index, int forDifficulty) {
		HeroClass heroClass = Dungeon.heroClass;
		String modernSlotDir = SaveUtils.buildSlotFromTag(slotNameFromIndex(index), forDifficulty);
		String snapshotId = slotNameFromIndex(index) + "_" + heroClass.toString();

		if (saving) {
			boolean res = Game.instance().playGamesAdapter.packFilesToSnapshot(snapshotId,
					FileSystem.getInternalStorageFile(modernSlotDir),
					pathname -> SaveUtils.isRelatedTo(pathname.getPath(), heroClass));
			reportSyncResult(res);
		} else {
			// the snapshot unzip writes files in place - break the hardlinks
			// first or it would write through them into the live root saves
			SaveSlots.dereferenceDir(FileSystem.getInternalStorageFile(modernSlotDir));
			Game.instance().playGamesAdapter.unpackSnapshotTo(snapshotId,
					FileSystem.getInternalStorageFile(modernSlotDir),
					res -> GameLoop.pushUiTask(() -> reportSyncResult(res)));
		}
	}

	// refresh the snapshots, then re-show (the java refresh button)
	@LuaInterface
	public static void refresh() {
		Game.instance().playGamesAdapter.loadSnapshots(() -> GameLoop.pushUiTask(() -> show(saving, title)));
	}

	private static void reportSyncResult(boolean res) {
		GameLoop.addToScene(new WndMessage(res ? "ok!" : "something went wrong..."));
	}

	// ==== the ad-gated open flow (java: Ads + soft pause + load) ====

	private static void showAd(String slotName) {
		pendingSlot = slotName;
		Game.softPaused = true;

		if (GamePreferences.donated() < 1 && !GamePreferences.vkPlayNoAds() && !GamePreferences.playerIdNoAds()) {
			Ads.displaySaveAndLoadAd(new ReturnOnlyOnce(new WndSaveSlotSelect()));
		} else {
			new WndSaveSlotSelect().returnToWork(true);
		}
	}

	@Override
	public void returnToWork(boolean res) {
		Game.softPaused = false;

		GameLoop.pushUiTask(() -> {
			if (!saving) {
				SaveUtils.loadGame(pendingSlot, Dungeon.heroClass);
			}
		});
	}

	// ==== slot naming (the java statics) ====

	private static String getSlotToLoad(int index, int forDifficulty) {
		String slot = SaveUtils.buildSlotFromTag(slotNameFromIndex(index), forDifficulty);
		if (SaveUtils.slotUsed(slot, Dungeon.heroClass)) {
			return slot;
		}

		slot = slotNameFromIndexAndMod(index);
		if (SaveUtils.slotUsed(slot, Dungeon.heroClass)) {
			return slot;
		}

		return slotNameFromIndex(index);
	}

	private static String slotNameFromIndex(int i) {
		return Integer.toString(i + 1);
	}

	private static String slotNameFromIndexAndMod(int i) {
		return ModdingBase.activeMod() + "_" + slotNameFromIndex(i);
	}
}
