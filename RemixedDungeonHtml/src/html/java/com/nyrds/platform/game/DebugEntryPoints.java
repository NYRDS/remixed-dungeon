package com.nyrds.platform.game;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.levels.objects.LevelObjectsFactory;
import com.nyrds.pixeldungeon.levels.objects.Trap;
import com.nyrds.pixeldungeon.utils.GameControl;
import com.nyrds.pixeldungeon.utils.Position;
import com.nyrds.pixeldungeon.windows.ScriptedWindow;
import com.nyrds.platform.audio.MusicManager;
import com.nyrds.platform.audio.Sample;
import com.nyrds.platform.storage.SaveIO;
import com.nyrds.platform.storage.SaveUtils;
import com.nyrds.platform.util.PUtil;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.actors.hero.HeroClass;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.scenes.TitleScene;
import org.teavm.jso.JSBody;

/**
 * Web debug entrypoints: query params that skip the menu flow.
 * <p>
 * ?ep=newgame[&hero=WARRIOR&difficulty=2][&level=<levelId>][&x=<n>&y=<n>|&cell=<n>]
 * — boot straight into a fresh dungeon (deletes the current game, like New
 * Game; intro story is skipped). The title screen is still built first so all
 * boot-time init happens as usual, then the new game is triggered as if the
 * user had clicked through the menus.
 * <p>
 * Optional placement: level is a levelsDesc id (e.g. Town); x&y (or cell)
 * place the hero on that level via Hero.teleportTo — same level blinks the
 * hero there, a different levelId goes through InterlevelScene(RETURN).
 * x/y without level place on the starting level.
 */
final class DebugEntryPoints {

	private static final int MAX_GAME_SCENE_POLLS = 900;

	@JSBody(params = {}, script = "return window.location.search;")
	private static native String locationSearch();

	static void scheduleFromUrl() {
		String search = locationSearch();
		if (search == null || search.isEmpty()) {
			return;
		}

		if ("continue".equals(param(search, "ep"))) {
			scheduleContinue();
			return;
		}

		final boolean fFight = "1".equals(param(search, "fight"));
		// &nosound=1: disable audio entirely (GC-vs-media stall attribution)
		final boolean fNoSound = "1".equals(param(search, "nosound"));

		if (!"newgame".equals(param(search, "ep"))) {
			return;
		}

		String hero = param(search, "hero");
		if (hero == null) {
			hero = "WARRIOR";
		}
		hero = hero.toUpperCase();

		int difficulty = 2;
		String sDiff = param(search, "difficulty");
		if (sDiff != null) {
			try {
				difficulty = Integer.parseInt(sDiff);
			} catch (NumberFormatException e) {
				PUtil.slog("game", "entrypoint: bad difficulty '" + sDiff + "', using 2");
			}
		}

		final String fLevel = param(search, "level");

		// &save=1: run the real Dungeon.save once the hero is in the game
		// (debug verification of the web save pipeline)
		final boolean fSave = "1".equals(param(search, "save"));

		// &trap=1[&step=1][&confirm=1]: the step-on-trap dialog check (html
		// has no HTTP debug API - this drives the real flow from the URL)
		final boolean fTrap = "1".equals(param(search, "trap"));
		final boolean fStep = fTrap && "1".equals(param(search, "step"));
		final boolean fConfirm = fTrap && "1".equals(param(search, "confirm"));

		int x = -1, y = -1, cell = -1;
		try {
			String sx = param(search, "x");
			String sy = param(search, "y");
			if (sx != null && sy != null) {
				x = Integer.parseInt(sx);
				y = Integer.parseInt(sy);
			} else if (sx != null || sy != null) {
				PUtil.slog("game", "entrypoint: x and y must be given together, ignoring them");
			}
			String sCell = param(search, "cell");
			if (sCell != null) {
				cell = Integer.parseInt(sCell);
			}
		} catch (NumberFormatException e) {
			PUtil.slog("game", "entrypoint: bad placement coordinates, ignoring them");
			x = -1;
			y = -1;
			cell = -1;
		}

		final int fX = x, fY = y, fCell = cell;
		final boolean place = fLevel != null || fCell >= 0 || fX >= 0;
		final String fHero = hero;
		final int fDifficulty = difficulty;

		if (place || fSave) {
			PUtil.slog("game", "entrypoint: newgame hero=" + hero + " difficulty=" + difficulty
					+ (place ? " level=" + fLevel + " x=" + fX + " y=" + fY + " cell=" + fCell : "")
					+ (fSave ? " save=1" : ""));
		} else {
			PUtil.slog("game", "entrypoint: newgame hero=" + hero + " difficulty=" + difficulty);
		}

		GameLoop.pushUiTask(new Runnable() {

			private int polls;
			private boolean fired;

			@Override
			public void run() {
				bumpPollCount();
				if (GameLoop.scene() == null) {
					// NOT pushUiTask: reposting into the uiTask queue from
					// inside its own drain loop spins the drain forever.
					// Gdx runnable queue is copied-then-drained per frame.
					Gdx.app.postRunnable(this);
					return;
				}
				if (!fired) {
					if (!(GameLoop.scene() instanceof TitleScene)) {
						return; // something else took over - stand down
					}
					// uiTasks run between frames, so TitleScene.create() has fully returned here
					PUtil.slog("EP2", "firing startNewGame " + fHero + " d" + fDifficulty);
					GamePreferences.intro(false);
					GameControl.startNewGame(fHero, fDifficulty, false);
					PUtil.slog("EP2", "startNewGame returned");
					fired = true;
					if (!place && !fSave && !fFight && !fTrap) {
						return;
					}
					Gdx.app.postRunnable(this);
					return;
				}
				// placement/save phase: wait for GameScene with a valid hero
				if (!(GameLoop.scene() instanceof GameScene)) {
					if (GameLoop.scene() instanceof TitleScene || ++polls > MAX_GAME_SCENE_POLLS) {
						PUtil.slog("EP2", "entrypoint: game scene never came up, placement skipped");
						return;
					}
					Gdx.app.postRunnable(this);
					return;
				}
				if (Dungeon.hero() == null || Dungeon.hero().invalid() || Dungeon.level == null) {
					if (++polls > MAX_GAME_SCENE_POLLS) {
						PUtil.slog("EP2", "entrypoint: hero never became valid, placement skipped");
						return;
					}
					Gdx.app.postRunnable(this);
					return;
				}
				if (fSave) {
					try {
						PUtil.slog("EP2", "saving game");
						Dungeon.save(false);
						PUtil.slog("EP2", "game saved");
						// the prevSave/autoSave slot pushes are queued on the
						// SaveIO worker - drain the queue before probing, or
						// the battery races the worker and reads slotUsed=false
						SaveIO.flush(3000);
						FileHandle[] rootList = Gdx.files.local("/").list();
						StringBuilder names = new StringBuilder();
						for (FileHandle f : rootList) {
							names.append(f.path()).append("(").append(f.name()).append(") ");
						}
						PUtil.slog("EP2", "root list [n=" + rootList.length + "]: " + names);
						PUtil.slog("EP2", "slotUsed = " + SaveUtils.slotUsed(
								SaveUtils.getAutoSave(), Dungeon.heroClass));
					} catch (Exception e) {
						PUtil.slog("EP2", "save failed: " + e.getMessage());
					}
					if (!place) {
						return;
					}
				}
				if (fFight) {
					if (fNoSound) {
						Sample.INSTANCE.enable(false);
						MusicManager.INSTANCE.mute();
						PUtil.slog("EP2", "fight: sound disabled");
					}
					startFight();
					return;
				}
				placeHero(fLevel, fX, fY, fCell);
				if (fTrap) {
					trapCheck(fStep, fConfirm);
				}
			}
		});
	}

	// &trap=1: place a visible trap next to the hero once in the game
	// &step=1: drive one real Hero.getCloser toward it (the step-on-trap
	//          question - scripts/windows/stepOnTrap.lua on every platform)
	// &confirm=1: wait for the dialog, press its Yes button (the lua
	//             callback path), re-step and report where the hero ended up
	private static void trapCheck(final boolean step, final boolean confirm) {
		Level level = Dungeon.level;
		int heroPos = Dungeon.hero().getPos();
		int trapCell = -1;
		// the cell to the right first, then the other straight neighbours
		for (int d : new int[]{1, -1, -level.getWidth(), level.getWidth()}) {
			int c = heroPos + d;
			if (level.cellValid(c) && level.passable[c] && Actor.findChar(c) == null) {
				trapCell = c;
				break;
			}
		}
		if (trapCell < 0) {
			PUtil.slog("EP2", "trap: no passable neighbour of " + heroPos);
			return;
		}
		level.putLevelObject(Trap.makeSimpleTrap(trapCell, LevelObjectsFactory.TOXIC_TRAP, false));
		PUtil.slog("EP2", "trap: visible ToxicTrap at " + trapCell + ", hero at " + heroPos);
		if (!step && !confirm) {
			return;
		}

		final int fTrapCell = trapCell;
		GameLoop.pushUiTask(new Runnable() {

			private int polls;
			private boolean stepped;
			private boolean confirmed;
			private int settle;

			@Override
			public void run() {
				bumpPollCount();
				if (!stepped) {
					PUtil.slog("EP2", "trap: hero.getCloser(" + fTrapCell + ")");
					Dungeon.hero().getCloser(fTrapCell);
					stepped = true;
					if (!confirm) {
						return;
					}
					Gdx.app.postRunnable(this);
					return;
				}
				if (!confirmed) {
					ScriptedWindow wnd = ScriptedWindow.lastShown();
					if (wnd == null) {
						if (++polls > MAX_GAME_SCENE_POLLS) {
							PUtil.slog("EP2", "trap: the step-on-trap dialog never appeared");
							return;
						}
						Gdx.app.postRunnable(this);
						return;
					}
					PUtil.slog("EP2", "trap: dialog is up, pressing Yes");
					wnd.debugClick(1);
					confirmed = true;
					Gdx.app.postRunnable(this);
					return;
				}
				// after Yes: confirmed step, re-step and let the trap fire
				if (settle == 0) {
					PUtil.slog("EP2", "trap: stepConfirmed=" + Dungeon.hero().isStepConfirmed());
					Dungeon.hero().getCloser(fTrapCell);
				}
				if (++settle <= 120) {
					Gdx.app.postRunnable(this);
					return;
				}
				PUtil.slog("EP2", "trap: done, hero at " + Dungeon.hero().getPos()
						+ " hp=" + Dungeon.hero().hp() + " (trap cell " + fTrapCell + ")");
			}
		});
	}

	private static void scheduleContinue() {
		PUtil.slog("game", "entrypoint: continue");
		GameLoop.pushUiTask(new Runnable() {

			private int polls;

			@Override
			public void run() {
				bumpPollCount();
				if (!(GameLoop.scene() instanceof TitleScene)) {
					if (++polls > MAX_GAME_SCENE_POLLS) {
						PUtil.slog("EP2", "continue: title scene never came up");
						return;
					}
					Gdx.app.postRunnable(this);
					return;
				}
				// GameLoop.difficulty is only set by the difficulty-select UI
				// (or ?ep=newgame) - scan the sane range instead of trusting it
				for (int difficulty = 0; difficulty <= 5; difficulty++) {
					String slot = SaveUtils.buildSlotFromTag("autoSave", difficulty);
					for (HeroClass heroClass : HeroClass.values()) {
						if (SaveUtils.slotUsed(slot, heroClass)) {
							PUtil.slog("EP2", "continue: loading " + slot + " for " + heroClass);
							// deleteGame inside loadGame reads Dungeon.heroClass -
							// the menu flow sets it before loading, so must we
							Dungeon.heroClass = heroClass;
							GameLoop.setDifficulty(difficulty);
							SaveUtils.loadGame(slot, heroClass);
							return;
						}
					}
				}
				PUtil.slog("EP2", "continue: no autosave found");
			}
		});
	}

	// &fight=1: teleport the hero next to the first hostile mob and strike it
	// directly (then again after ~1.5s and ~3s) - deterministic combat for
	// performance probing, independent of mob AI
	private static void startFight() {
		Level level = Dungeon.level;
		Mob target = null;
		for (Mob m : level.mobs) {
			if (m.isAlive() && !m.isNpc()) {
				target = m;
				break;
			}
		}
		if (target == null) {
			PUtil.slog("EP2", "fight: no hostile mob on level");
			return;
		}
		int cell = level.getEmptyCellNextTo(target.getPos());
		if (!level.cellValid(cell)) {
			PUtil.slog("EP2", "fight: no empty cell next to mob");
			return;
		}
		Dungeon.hero().teleportTo(new Position(level.levelId, cell));
		target.setState("HUNTING");

		PUtil.slog("EP2", "fight: hero teleported to " + cell + " vs " + target.getEntityKind());

		final Mob fTarget = target;
		GameLoop.pushUiTask(new Runnable() {

			private int polls;
			private int strikes;

			@Override
			public void run() {
				bumpPollCount();
				if (strikes >= 12 || !fTarget.isAlive()) {
					PUtil.slog("EP2", "fight: finished after " + strikes + " strikes");
					return;
				}
				if (++polls % 45 != 1) {
					Gdx.app.postRunnable(this);
					return;
				}
				strikes++;
				try {
					PUtil.slog("EP2", "fight: strike " + strikes);
					Dungeon.hero().attack(fTarget);
				} catch (Exception e) {
					PUtil.slog("EP2", "fight: strike failed: " + e.getMessage());
				}
				Gdx.app.postRunnable(this);
			}
		});
	}

	private static void placeHero(String levelId, int x, int y, int cell) {
		try {
			String target = levelId != null ? levelId : Dungeon.level.levelId;
			Position position;
			if (x >= 0 && y >= 0) {
				position = new Position(target, x, y);
			} else if (cell >= 0) {
				position = new Position(target, cell);
			} else {
				position = new Position(target, -1);
			}
			PUtil.slog("EP2", "placing hero at " + target + " x=" + x + " y=" + y + " cell=" + cell);
			Dungeon.hero().teleportTo(position);
			PUtil.slog("EP2", "hero placed");
		} catch (Exception e) {
			PUtil.slog("EP2", "placement failed: " + e.getMessage());
		}
	}

	// browser debug: count entrypoint task invocations (window.__epPoll)
	@org.teavm.jso.JSBody(script =
			"window.__epPoll = (window.__epPoll || 0) + 1;")
	private static native void bumpPollCount();

	private static String param(String search, String name) {
		String prefix = name + "=";
		for (String part : search.substring(1).split("&")) {
			if (part.startsWith(prefix)) {
				return part.substring(prefix.length());
			}
		}
		return null;
	}
}
