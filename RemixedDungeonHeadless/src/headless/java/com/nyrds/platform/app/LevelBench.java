package com.nyrds.platform.app;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.platform.game.Game;
import com.watabou.pixeldungeon.Dungeon;
import com.nyrds.pixeldungeon.items.Treasury;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.levels.RegularLevel;
import com.watabou.pixeldungeon.levels.TerrainFlags;
import com.nyrds.pixeldungeon.utils.DungeonGenerator;
import com.watabou.utils.Random;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Paths;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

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
	 * @param dumpDir        when set, the first level of each size is written
	 *                       there as text (header line, then terrain ints per
	 *                       row) for rendering outside the game
	 */
	public static void run(String levelClassName, String levelId, int[] sizes, int runs, long seed, String dumpDir) {
		GameLoop.pushUiTaskAndWait(() -> {
			try {
				bench(levelClassName, levelId, sizes, runs, seed, dumpDir);
			} catch (Exception e) {
				System.out.println("LevelBench failed: " + e);
				e.printStackTrace();
			}
			GameLoop.pushUiTaskAndWait(() -> Game.exit(0));
		});
	}

	private static void bench(String levelClassName, String levelId, int[] sizes, int runs, long seed, String dumpDir) throws Exception {
		Constructor<? extends Level> ctor = ctor(levelClassName);

		System.out.println("LEVELBENCH level=" + levelClassName + " id=" + levelId
				+ " runs=" + runs + " seed=" + seed
				+ " columns: side cells rooms avgMs minMs maxMs buildPasses maxBuildPasses mapHash"
				+ " (+ UNSTABLE line when runs of a size produce different maps)");

		// the descriptor's depth drives feelings, chamber counts, feelings of the level kind
		int depthBefore = Dungeon.depth;
		Dungeon.depth = DungeonGenerator.getLevelDepth(levelId);

		for (int side : sizes) {
			List<Level> levels = new ArrayList<>(runs);

			long totalNs = 0;
			long minNs = Long.MAX_VALUE;
			long maxNs = 0;
			int buildPasses = 0;
			int maxBuildPasses = 0;
			String runHash = null;
			Set<Long> rngEnds = new HashSet<>();
			int firstDifferingRun = -1;

			for (int i = 0; i < runs; i++) {
				Level level = ctor.newInstance();
				level.levelId = levelId;

				Random.seedNewGame(seed);
				// loot category odds decay with every roll of a run - start each
				// generation from the fresh odds a new run does
				Treasury.reset();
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
				} catch (Exception e) {
					// this size is beyond what the level kind supports - say so and go on
					// (paintRoom throws a checked Exception, not only runtime ones)
					levels = null;
					System.out.println("LEVELBENCH " + side + " " + side * side + " FAILED after "
							+ level.buildAttempts + " build passes: " + e);
					break;
				} finally {
					Random.exitDeterministicScope();
					Dungeon.level = previousLevel;
				}

				// every run of a size must produce the same map; a differing map is
				// state leaking between generations
				if (runHash != null && !runHash.equals(mapHash(level)) && firstDifferingRun < 0) {
					firstDifferingRun = i;
				}
				runHash = mapHash(level);
				// the stream position may still differ: one-time run events (a
				// quest NPC spawn) do not repeat - reported as a note, not a failure
				if (rngEnds.add(Random.getState()) && rngEnds.size() == 2) {
					System.out.println("LEVELBENCH " + side + " note: stream position differs between runs"
							+ " (one-time run events carried over, maps compared separately)");
				}

				totalNs += ns;
				minNs = Math.min(minNs, ns);
				maxNs = Math.max(maxNs, ns);
				buildPasses += level.buildAttempts;
				maxBuildPasses = Math.max(maxBuildPasses, level.buildAttempts);
				levels.add(level);
			}

			if (dumpDir != null && levels != null) {
				// always the first generation, the one the hash below is for
				Level first = levels.get(0);
				Files.createDirectories(Paths.get(dumpDir));
				String name = levelClassName.substring(levelClassName.lastIndexOf('.') + 1) + "_" + levelId
						+ "_s" + seed + "_" + side + ".txt";
				try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(Paths.get(dumpDir, name)))) {
					out.println(first.getWidth() + " " + first.getHeight() + " " + first.entrance + " " + first.getExit(0));
					for (int y = 0; y < first.getHeight(); y++) {
						StringBuilder row = new StringBuilder();
						for (int x = 0; x < first.getWidth(); x++) {
							row.append(first.map[y * first.getWidth() + x]).append(' ');
						}
						out.println(row.toString().trim());
					}
					// terrain flags of every value used: mod terrains are numbered
					// past the built-in range and only their flags describe them
					TreeSet<Integer> used = new TreeSet<>();
					for (int cell : first.map) {
						used.add(cell);
					}
					out.println("FLAGS");
					for (int terr : used) {
						out.println(terr + ":" + TerrainFlags.flags[terr]);
					}
				}
			}

			if (levels == null) {
				continue;
			}

			System.out.println(String.format(
					"LEVELBENCH %d %d %d %.1f %.1f %.1f %d %d %s",
					side, side * side, rooms(levels.get(0)),
					totalNs / 1e6 / runs, minNs / 1e6, maxNs / 1e6,
					buildPasses, maxBuildPasses, mapHash(levels.get(0))));
			if (firstDifferingRun >= 0) {
				System.out.println("LEVELBENCH " + side + " UNSTABLE: run #" + firstDifferingRun
						+ " has a different map than the previous one - state leaks into generation");
			}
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
