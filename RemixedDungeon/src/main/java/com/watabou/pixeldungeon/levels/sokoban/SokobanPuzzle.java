package com.watabou.pixeldungeon.levels.sokoban;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure Sokoban board model with the generator and solvers ported from the
 * standalone tool (tools/sokoban_generator). Board coordinates are local
 * (0..w-1, 0..h-1), cell index = y*w + x; boards are <= 8x8 and <= 62 cells
 * so cell sets fit into a long bit mask.
 *
 * The heavy lifting lives in {@link SokobanGenerator}; this class keeps the
 * board data and the stable game-facing API used by SokobanPainter and the
 * headless tests.
 */
public class SokobanPuzzle {

	public static final int[] DX = {0, 1, 0, -1};
	public static final int[] DY = {-1, 0, 1, 0};

	public final int w;
	public final int h;
	public final long walls;
	public final long goals;
	public final long crates;
	public final int player;

	// Metadata of the last generated board (null / -1 when constructed by hand).
	public int[] solution;
	public int[] pushDirs;
	public int pushes;
	public int minPushes = -1;
	public int detour;
	public int turns;
	public int statesExpanded;
	public boolean movesOptimal;
	public String shape = "rect";
	public double score;

	public SokobanPuzzle(int w, int h, long walls, long goals, long crates, int player) {
		this.w = w;
		this.h = h;
		this.walls = walls;
		this.goals = goals;
		this.crates = crates;
		this.player = player;
	}

	public boolean inside(int x, int y) {
		return x >= 0 && y >= 0 && x < w && y < h;
	}

	public boolean floor(int x, int y) {
		return inside(x, y) && ((walls >>> (y * w + x)) & 1L) == 0;
	}

	public long bit(int x, int y) {
		return 1L << (y * w + x);
	}

	/** Move-optimal solution from the initial state, or null if unsolvable / cap hit. */
	public int[] solve() {
		SokobanGenerator.Solution sol = SokobanGenerator.solveMoves(w, h, walls, goals, crates, player, 60000);
		if (sol == null) {
			sol = SokobanGenerator.solvePush(w, h, walls, goals, crates, player, 60000);
		}
		return sol == null ? null : sol.moves;
	}

	/** Indices of all floor cells. */
	public List<Integer> floorCells() {
		List<Integer> res = new ArrayList<>();
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				if (floor(x, y)) {
					res.add(y * w + x);
				}
			}
		}
		return res;
	}

	/**
	 * Generates a solvable non-trivial puzzle on a w*h board. The cell
	 * requiredStart (local index) is kept free of walls/crates/goals and is the
	 * start position used for the solution and for the in-game entrance.
	 */
	public static SokobanPuzzle generate(int w, int h, int requiredStart) {
		if (w < 3 || h < 3 || w * h > 62 || requiredStart < 0 || requiredStart >= w * h) {
			return null;
		}
		if (w < 4 || h < 4) {
			return SokobanGenerator.generateLegacy(w, h, requiredStart);
		}

		int area = w * h;

		SokobanGenerator.Options opts = new SokobanGenerator.Options();
		opts.crates = area >= 42 ? 4 : area >= 20 ? 3 : 2;
		opts.attempts = 6;
		opts.maxStates = 1200;
		opts.moveMaxStates = 15000;
		opts.pullScale = 1.2f;
		opts.minPushes = Math.max(5, opts.crates + 2);
		opts.minMoves = Math.max(10, opts.crates * 3);
		opts.minTurns = 2;
		opts.minStates = 8;
		opts.minDetour = area >= 36 ? 1 : 0;
		opts.minPushDirs = area >= 36 ? 2 : 0;
		opts.shape = "rect";

		SokobanPuzzle puzzle = SokobanGenerator.generate(w, h, requiredStart, opts);
		if (puzzle != null) {
			return puzzle;
		}

		// relax the difficulty filters before giving up
		SokobanGenerator.Options relaxed = new SokobanGenerator.Options();
		relaxed.crates = opts.crates;
		relaxed.attempts = 10;
		relaxed.maxStates = 2000;
		relaxed.moveMaxStates = 5000;
		relaxed.minPushes = 2;
		relaxed.minMoves = 5;
		relaxed.minTurns = 0;
		relaxed.minStates = 0;
		relaxed.minDetour = 0;
		relaxed.minPushDirs = 0;
		relaxed.pullScale = 1.0f;
		relaxed.shape = "rect";
		puzzle = SokobanGenerator.generate(w, h, requiredStart, relaxed);
		if (puzzle != null) {
			return puzzle;
		}

		return SokobanGenerator.generateLegacy(w, h, requiredStart);
	}
}
