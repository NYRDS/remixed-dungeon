package com.watabou.pixeldungeon.levels.sokoban;

import com.nyrds.LuaInterface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import lombok.SneakyThrows;

/**
 * Lua-callable facade for the heavy Sokoban generator/solver. Lua scripts call
 * these static methods via RPD.Sokoban / scripts/lib/sokoban.lua; the search
 * itself stays in Java (SokobanGenerator).
 */
@LuaInterface
public class SokobanFacade {

	private SokobanFacade() {
	}

	@SneakyThrows
	@LuaInterface
	public static String generate(int width, int height, int requiredStart) {
		return generate(width, height, requiredStart, null);
	}

	@SneakyThrows
	@LuaInterface
	public static String generate(int width, int height, int requiredStart, String optionsJson) {
		SokobanGenerator.Options opts = new SokobanGenerator.Options();
		int area = width * height;
		opts.crates = area >= 42 ? 4 : area >= 20 ? 3 : 2;
		opts.attempts = 8;
		opts.maxStates = 1500;
		opts.moveMaxStates = 20000;
		opts.pullScale = 1.2f;
		opts.minPushes = Math.max(5, opts.crates + 2);
		opts.minMoves = Math.max(10, opts.crates * 3);
		opts.minTurns = 2;
		opts.minStates = 8;
		opts.minDetour = 0;
		opts.minPushDirs = 0;
		opts.shape = "rect";

		if (optionsJson != null && !optionsJson.isEmpty()) {
			try {
				JSONObject json = new JSONObject(optionsJson);
				if (json.has("crates")) opts.crates = json.optInt("crates", opts.crates);
				if (json.has("attempts")) opts.attempts = json.optInt("attempts", opts.attempts);
				if (json.has("maxStates") || json.has("max_states")) {
					opts.maxStates = json.optInt("maxStates", json.optInt("max_states", opts.maxStates));
				}
				if (json.has("minPushes") || json.has("min_pushes")) {
					opts.minPushes = json.optInt("minPushes", json.optInt("min_pushes", opts.minPushes));
				}
				if (json.has("minMoves") || json.has("min_moves")) {
					opts.minMoves = json.optInt("minMoves", json.optInt("min_moves", opts.minMoves));
				}
				if (json.has("maxMoves") || json.has("max_moves")) {
					opts.maxMoves = json.optInt("maxMoves", json.optInt("max_moves", opts.maxMoves));
				}
				if (json.has("minTurns") || json.has("min_turns")) {
					opts.minTurns = json.optInt("minTurns", json.optInt("min_turns", opts.minTurns));
				}
				if (json.has("minStates") || json.has("min_states")) {
					opts.minStates = json.optInt("minStates", json.optInt("min_states", opts.minStates));
				}
				if (json.has("minPushDirs") || json.has("min_push_dirs")) {
					opts.minPushDirs = json.optInt("minPushDirs", json.optInt("min_push_dirs", opts.minPushDirs));
				}
				if (json.has("minDetour") || json.has("min_detour")) {
					opts.minDetour = json.optInt("minDetour", json.optInt("min_detour", opts.minDetour));
				}
				if (json.has("pullScale") || json.has("pull_scale")) {
					opts.pullScale = (float) json.optDouble("pullScale",
							json.optDouble("pull_scale", opts.pullScale));
				}
				if (json.has("moveMaxStates") || json.has("move_max_states")) {
					opts.moveMaxStates = json.optInt("moveMaxStates",
							json.optInt("move_max_states", opts.moveMaxStates));
				}
				if (json.has("requirePushMinimal") || json.has("require_push_minimal")) {
					opts.requirePushMinimal = json.optBoolean("requirePushMinimal",
							json.optBoolean("require_push_minimal", opts.requirePushMinimal));
				}
				if (json.has("requireOptimal") || json.has("require_optimal")) {
					opts.requireOptimal = json.optBoolean("requireOptimal",
							json.optBoolean("require_optimal", opts.requireOptimal));
				}
				if (json.has("obstacleRatio") || json.has("obstacle_ratio")) {
					opts.obstacleRatio = (float) json.optDouble("obstacleRatio",
							json.optDouble("obstacle_ratio", opts.obstacleRatio));
				}
				if (json.has("shape")) {
					opts.shape = json.optString("shape", opts.shape);
				}
				if (json.has("objective")) {
					opts.objectiveMoves = !"pushes".equals(json.optString("objective", "moves"));
				}
			} catch (Exception e) {
				JSONObject err = new JSONObject();
				err.put("ok", false);
				err.put("error", "bad options: " + e.getMessage());
				return err.toString();
			}
		}

		SokobanPuzzle puzzle = SokobanGenerator.generate(width, height, requiredStart, opts);
		if (puzzle == null) {
			JSONObject err = new JSONObject();
			err.put("ok", false);
			err.put("error", "no puzzle generated");
			return err.toString();
		}
		return toJson(puzzle, opts).toString();
	}

	@SneakyThrows
	@LuaInterface
	public static String solve(int width, int height, String walls, String goals,
			String crates, int player, int maxStates) {
		long wallsMask = parseMask(walls, width * height);
		long goalsMask = parseMask(goals, width * height);
		long cratesMask = parseMask(crates, width * height);
		int moveCap = maxStates > 0 ? maxStates : 60000;
		SokobanGenerator.Solution moveResult = SokobanGenerator.solveMoves(
				width, height, wallsMask, goalsMask, cratesMask, player, moveCap);
		SokobanGenerator.Solution pushResult = SokobanGenerator.solvePush(
				width, height, wallsMask, goalsMask, cratesMask, player, Math.min(moveCap, 30000));
		SokobanGenerator.Solution result = moveResult != null ? moveResult : pushResult;
		JSONObject json = new JSONObject();
		if (result == null) {
			json.put("ok", false);
			json.put("error", "unsolvable or cap hit");
			return json.toString();
		}
		json.put("ok", true);
		json.put("solution", SokobanGenerator.dirsToString(result.moves));
		json.put("solution_moves", result.moves.length);
		json.put("pushes", result.pushes);
		json.put("moves_optimal", moveResult != null);
		json.put("min_pushes", pushResult != null ? pushResult.pushes : -1);
		json.put("push_minimal", pushResult != null && result.pushes == pushResult.pushes);
		json.put("detour", pushResult != null
				? result.pushes - result.initialGoalDistance
				: result.pushes - result.initialGoalDistance);
		json.put("turns", result.turns);
		json.put("states_expanded", result.statesExpanded);
		json.put("initial_goal_distance", result.initialGoalDistance);
		return json.toString();
	}

	@LuaInterface
	public static String solve(int width, int height, String walls, String goals,
			String crates, int player) {
		return solve(width, height, walls, goals, crates, player, 60000);
	}

	private static long parseMask(String mask, int cells) {
		if (mask == null) {
			return 0;
		}
		long res = 0;
		int n = Math.min(mask.length(), cells);
		for (int i = 0; i < n; i++) {
			if (mask.charAt(i) == '1') {
				res |= 1L << i;
			}
		}
		return res;
	}

	@SneakyThrows
	private static JSONObject toJson(SokobanPuzzle p, SokobanGenerator.Options opts) {
		JSONObject json = new JSONObject();
		json.put("ok", true);
		json.put("width", p.w);
		json.put("height", p.h);
		json.put("shape", p.shape != null ? p.shape : opts.shape);
		json.put("crates", Long.bitCount(p.crates));
		json.put("walls", maskToString(p.walls, p.w * p.h));
		json.put("goals", maskToString(p.goals, p.w * p.h));
		json.put("crates_mask", maskToString(p.crates, p.w * p.h));
		JSONArray crateCells = new JSONArray();
		for (int cell : SokobanGenerator.maskCells(p.crates)) {
			crateCells.put(cell);
		}
		json.put("crate_cells", crateCells);
		json.put("player", p.player);
		json.put("ascii", ascii(p));
		if (p.solution != null) {
			json.put("solution", SokobanGenerator.dirsToString(p.solution));
			json.put("solution_moves", p.solution.length);
			json.put("pushes", p.pushes);
			json.put("moves_optimal", p.movesOptimal);
			json.put("min_pushes", p.minPushes);
			json.put("push_minimal", p.minPushes >= 0 && p.pushes == p.minPushes);
			json.put("detour", p.detour);
			json.put("turns", p.turns);
			json.put("states_expanded", p.statesExpanded);
			json.put("push_dirs", SokobanGenerator.dirsToString(p.pushDirs));
			json.put("score", p.score);
		}
		return json;
	}

	private static String maskToString(long mask, int cells) {
		StringBuilder sb = new StringBuilder(cells);
		for (int i = 0; i < cells; i++) {
			sb.append(((mask >>> i) & 1L) != 0 ? '1' : '0');
		}
		return sb.toString();
	}

	private static String ascii(SokobanPuzzle p) {
		StringBuilder sb = new StringBuilder();
		int width = p.w + 2;
		for (int x = 0; x < width; x++) sb.append('#');
		sb.append('\n');
		for (int y = 0; y < p.h; y++) {
			sb.append('#');
			for (int x = 0; x < p.w; x++) {
				int cell = y * p.w + x;
				long bit = 1L << cell;
				if ((p.walls & bit) != 0) sb.append('#');
				else if ((p.crates & bit) != 0) sb.append((p.goals & bit) != 0 ? '*' : '$');
				else if (cell == p.player) sb.append((p.goals & bit) != 0 ? '+' : '@');
				else if ((p.goals & bit) != 0) sb.append('.');
				else sb.append(' ');
			}
			sb.append("#\n");
		}
		for (int x = 0; x < width; x++) sb.append('#');
		return sb.toString();
	}
}
