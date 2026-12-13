package com.nyrds.platform.app;

import com.nyrds.platform.game.Game;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.utils.PathFinder;
import com.watabou.utils.Random;

import java.lang.reflect.Constructor;
import java.util.Collections;

/**
 * Per-turn cost benchmark on a generated level: for each map size, builds a
 * level, enters it the way the game does (switch level, switch scene) and
 * times a round of the simulation (every actor acts once), one observation
 * and one long path search. Headless, so nothing is drawn: rendering costs
 * are not in these numbers, everything else is the real code path.
 */
public class TurnBench {

	private static final int PATH_RUNS = 200;
	private static final long SCENE_TIMEOUT_MS = 30000;
	// frames a scene switch needs before the shown scene is the new level's
	private static final long SCENE_SETTLE_FRAMES = 10;

	/**
	 * @param levelClassName as for LevelBench
	 * @param levelId        as for LevelBench
	 * @param sizes          cells per side to sweep
	 * @param turns          simulation rounds timed per size
	 * @param seed           stream position generation starts from
	 */
	public static void run(String levelClassName, String levelId, int[] sizes, int turns, long seed) {
		System.out.println("TURNBENCH level=" + levelClassName + " id=" + levelId + " turns=" + turns
				+ " seed=" + seed
				+ " columns: side cells actors roundMs maxRoundMs observeMs pathMs heroTicks turnsPlayed"
				+ " fovMs sceneUpdateMapMs sceneAfterObserveMs");

		// the automated game start loads the town asynchronously; let it land
		if (!awaitSceneReady(-SCENE_SETTLE_FRAMES)) {
			System.out.println("TurnBench: the game never became ready");
			return;
		}

		for (int side : sizes) {
			long requestedAtFrame = enter(levelClassName, levelId, side, seed);
			if (requestedAtFrame < 0) {
				continue;
			}
			if (!awaitSceneReady(requestedAtFrame)) {
				System.out.println("TURNBENCH " + side + " game scene never became ready");
				continue;
			}
			GameLoop.pushUiTaskAndWait(() -> measure(side, turns));
		}

		GameLoop.pushUiTaskAndWait(() -> Game.exit(0));
	}

	// returns the frame counter when the scene switch was requested, -1 on failure
	private static long enter(String levelClassName, String levelId, int side, long seed) {
		long[] requestedAtFrame = {-1};
		GameLoop.pushUiTaskAndWait(() -> {
			try {
				@SuppressWarnings("unchecked")
				Constructor<? extends Level> ctor =
						(Constructor<? extends Level>) Class.forName(levelClassName).getConstructor();

				Level level = ctor.newInstance();
				level.levelId = levelId;
				// as during a real level load: effects born while generating
				// must not attach to the scene still showing the old level
				GameLoop.loadingOrSaving.incrementAndGet();
				Random.seedNewGame(seed);
				Random.enterDeterministicScope();
				try {
					level.create(side, side);
				} finally {
					Random.exitDeterministicScope();
					GameLoop.loadingOrSaving.decrementAndGet();
				}

				// the real loader publishes the level before switchLevel; its
				// effects validate cells against "the current level"
				Dungeon.level = level;
				Dungeon.switchLevel(level, level.entrance, Collections.emptyList());

				// the hero just stands there: without this it dies during warm-up
				Dungeon.hero().ht(1000000);
				Dungeon.hero().hp(1000000);

				GameLoop.switchScene(GameScene.class);
				requestedAtFrame[0] = GameLoop.instance().framesSinceInit;
			} catch (Exception e) {
				System.out.println("TurnBench " + side + " could not enter the level: " + e);
				e.printStackTrace(System.out);
			}
		});
		return requestedAtFrame[0];
	}

	// true once the game scene is live and the frame counter has moved well
	// past a switch request
	private static boolean awaitSceneReady(long requestedAtFrame) {
		long deadline = System.currentTimeMillis() + SCENE_TIMEOUT_MS;
		boolean[] ready = new boolean[1];
		while (System.currentTimeMillis() < deadline) {
			GameLoop.pushUiTaskAndWait(() -> ready[0] = GameScene.isSceneReady()
					&& GameLoop.instance().framesSinceInit > requestedAtFrame + SCENE_SETTLE_FRAMES);
			if (ready[0]) {
				return true;
			}
			try {
				Thread.sleep(50);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return false;
			}
		}
		return false;
	}

	private static void measure(int side, int turns) {
		// a few rounds first: JIT, and lazily built room/path maps
		for (int i = 0; i < 10 + side * side / 500; i++) {
			playRound();
		}

		long roundNs = 0;
		long maxRoundNs = 0;
		long observeNs = 0;
		long stale = 0;
		long fovNs = 0;
		long updateMapNs = 0;
		long afterObserveNs = 0;
		float heroTicks = 0;
		int played = 0;
		for (int i = 0; i < turns && Dungeon.hero().isAlive(); i++, played++) {
			float heroTimeBefore = Dungeon.hero().actorTime();

			long started = System.nanoTime();
			playRound();
			long ns = System.nanoTime() - started;
			roundNs += ns;
			maxRoundNs = Math.max(maxRoundNs, ns);
			heroTicks += Dungeon.hero().actorTime() - heroTimeBefore;

			started = System.nanoTime();
			Dungeon.level.updateFieldOfView(Dungeon.hero().getControlTarget());
			fovNs += System.nanoTime() - started;

			started = System.nanoTime();
			Dungeon.observeImpl();
			observeNs += System.nanoTime() - started;

			// what a real observe then does on the scene side, minus drawing
			started = System.nanoTime();
			GameScene.afterObserve();
			afterObserveNs += System.nanoTime() - started;

			// the incremental update must leave exactly the map a full rebuild would
			stale += GameScene.staleBaseTileCount();

			// the hero stands on a spot it has never seen: the next observe maps cells
			if (i % 3 == 0) {
				Dungeon.hero().setPos(Dungeon.level.randomRespawnCell());
			}

			started = System.nanoTime();
			GameScene.updateMap();
			updateMapNs += System.nanoTime() - started;
		}

		if (played == 0) {
			System.out.println("TURNBENCH " + side + " the hero died during warm-up");
			return;
		}

		// turns stops early when an idle hero dies
		System.out.println(String.format("TURNBENCH %d %d %d %.3f %.3f %.3f %.3f %.2f %d %.3f %.3f %.3f",
				side, side * side, Actor.count(),
				roundNs / 1e6 / played, maxRoundNs / 1e6, observeNs / 1e6 / played,
				pathSearchMs(), heroTicks / played, played,
				fovNs / 1e6 / played, updateMapNs / 1e6 / played, afterObserveNs / 1e6 / played) + " staleCells=" + stale);
	}

	// every actor acts once: the hero idles a tick, the rest of the queue drains
	private static void playRound() {
		Dungeon.hero().spendAndNext(1f);
		Actor.processTurnBased(0);
	}

	// one search from the hero towards the exit, averaged
	private static double pathSearchMs() {
		Level level = Dungeon.level;
		int from = Dungeon.hero().getPos();
		int to = level.hasExit(0) ? level.getExit(0) : level.getLength() - 1;

		long ns = 0;
		for (int i = 0; i < PATH_RUNS; i++) {
			long started = System.nanoTime();
			PathFinder.getStep(from, to, level.passable);
			ns += System.nanoTime() - started;
		}
		return ns / 1e6 / PATH_RUNS;
	}
}
