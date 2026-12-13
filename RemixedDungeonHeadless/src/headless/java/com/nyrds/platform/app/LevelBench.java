package com.nyrds.platform.app;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.platform.game.Game;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.levels.RegularLevel;
import com.watabou.utils.Random;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Level generation benchmark: builds the same level kind several times per
 * map size from a fixed seed and prints one line per size. Needs a started
 * game (level generation reads dungeon state), and runs on the UI thread
 * because it takes the game step lock.
 */
public class LevelBench {

	/**
	 * @param levelClassName fully qualified Level subclass, created through its
	 *                       no-arg constructor (anything taking per-level JSON
	 *                       is created through the game's own loader instead)
	 * @param levelId        Dungeon.json entry the level stands in for - depth,
	 *                       feeling, music and exits come from it
	 * @param sizes          cells per side to sweep
	 * @param runs           generations per size
	 * @param seed           stream position every generation starts from
	 */
	public static void run(String levelClassName, String levelId, int[] sizes, int runs, long seed) {
		GameLoop.pushUiTaskAndWait(() -> {
			try {
				bench(levelClassName, levelId, sizes, runs, seed);
			} catch (Exception e) {
				System.out.println("LevelBench failed: " + e);
				e.printStackTrace();
			}
			GameLoop.pushUiTaskAndWait(() -> Game.exit(0));
		});
	}

	private static void bench(String levelClassName, String levelId, int[] sizes, int runs, long seed) throws Exception {
		Constructor<? extends Level> ctor = ctor(levelClassName);

		System.out.println("LEVELBENCH level=" + levelClassName + " id=" + levelId
				+ " runs=" + runs + " seed=" + seed
				+ " columns: side cells rooms avgMs minMs maxMs buildPasses maxBuildPasses mapHash");

		for (int side : sizes) {
			List<Level> levels = new ArrayList<>(runs);

			long totalNs = 0;
			long minNs = Long.MAX_VALUE;
			long maxNs = 0;
			int buildPasses = 0;
			int maxBuildPasses = 0;

			for (int i = 0; i < runs; i++) {
				Level level = ctor.newInstance();
				level.levelId = levelId;

				Random.seedNewGame(seed);
				Random.enterDeterministicScope();
				// generation reads "the current level" (visibility, hero position) -
				// stand in for it, the way a real level load does
				Level previousLevel = Dungeon.level;
				Dungeon.level = level;
				long ns;
				try {
					long started = System.nanoTime();
					level.create(side, side);
					ns = System.nanoTime() - started;
				} catch (RuntimeException e) {
					// this size is beyond what the level kind supports - say so and go on
					levels = null;
					System.out.println("LEVELBENCH " + side + " " + side * side + " FAILED after "
							+ level.buildAttempts + " build passes: " + e);
					break;
				} finally {
					Random.exitDeterministicScope();
					Dungeon.level = previousLevel;
				}

				totalNs += ns;
				minNs = Math.min(minNs, ns);
				maxNs = Math.max(maxNs, ns);
				buildPasses += level.buildAttempts;
				maxBuildPasses = Math.max(maxBuildPasses, level.buildAttempts);
				levels.add(level);
			}

			if (levels == null) {
				continue;
			}

			System.out.println(String.format(
					"LEVELBENCH %d %d %d %.1f %.1f %.1f %d %d %s",
					side, side * side, rooms(levels.get(0)),
					totalNs / 1e6 / runs, minNs / 1e6, maxNs / 1e6,
					buildPasses, maxBuildPasses, mapHash(levels.get(0))));
		}
	}

	@SuppressWarnings("unchecked")
	private static Constructor<? extends Level> ctor(String levelClassName) throws Exception {
		Class<?> clazz = Class.forName(levelClassName);
		if (!Level.class.isAssignableFrom(clazz)) {
			throw new IllegalArgumentException(levelClassName + " is not a Level");
		}
		return (Constructor<? extends Level>) clazz.getConstructor();
	}

	private static int rooms(Level level) {
		return level instanceof RegularLevel ? ((RegularLevel) level).getRooms().size() : -1;
	}

	// identity of the first generation at this size - must stay the same
	// before/after a generation change at every size that worked before
	private static String mapHash(Level level) {
		return Integer.toHexString(Arrays.hashCode(level.map)) + ":" + level.getLength();
	}
}
