package com.watabou.pixeldungeon.levels.sokoban;

import com.watabou.utils.Random;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

/**
 * Port of the standalone Sokoban generator (tools/sokoban_generator/generator.py):
 * irregular board shapes, reverse-play scramble with goal-distance weighting,
 * push-minimal A* and move-optimal A* solvers with push-distance lower bounds,
 * and the interest filters of the standalone tool.
 *
 * Boards are limited to the in-game single-long mask model: w, h <= 8 and
 * w * h <= 62. Out-of-bounds cells are blocked by the neighbor table rather
 * than a border in the mask, so the masks map 1:1 to SokobanCrate.walls/goals.
 */
final class SokobanGenerator {

	static final int INF = 1_000_000_000;
	static final int[] DX = {0, 1, 0, -1};
	static final int[] DY = {-1, 0, 1, 0};
	static final int[] OPPOSITE = {2, 3, 0, 1};
	static final String[] SHAPES = {"rect", "l", "t", "plus", "octagon"};

	private SokobanGenerator() {
	}

	static final class Options {
		int crates = 0; // 0 = auto
		int attempts = 8;
		int maxStates = 1500;
		int minPushes = 0; // 0 = auto
		int minMoves = 0; // 0 = auto
		int maxMoves = -1; // -1 = unlimited
		int minTurns = 2;
		int minStates = 20;
		int minPushDirs = 0;
		int minDetour = 0;
		float pullScale = 1.0f;
		boolean objectiveMoves = true;
		int moveMaxStates = 20000;
		boolean requirePushMinimal = false;
		boolean requireOptimal = false;
		float obstacleRatio = -1f;
		String shape = "rect";
	}

	static final class Solution {
		final int[] moves;
		final int pushes;
		final int[] pushDirs;
		final int statesExpanded;
		final int initialGoalDistance;
		final int turns;
		final boolean optimalSearchCompleted;
		final boolean movesOptimal;

		Solution(int[] moves, int pushes, int[] pushDirs, int statesExpanded,
				int initialGoalDistance, int turns, boolean optimalSearchCompleted,
				boolean movesOptimal) {
			this.moves = moves;
			this.pushes = pushes;
			this.pushDirs = pushDirs;
			this.statesExpanded = statesExpanded;
			this.initialGoalDistance = initialGoalDistance;
			this.turns = turns;
			this.optimalSearchCompleted = optimalSearchCompleted;
			this.movesOptimal = movesOptimal;
		}
	}

	static final class PuzzleBoard {
		final int w;
		final int h;
		final int size;
		final long allMask;
		final long wallsMask;
		final long goalsMask;
		final long cratesMask;
		final int player;
		final long floorMask;
		final int[] neighbors;
		final int[] goalPositions;
		final int[][] pushGoalDistances;
		final int[] pushDist;
		final int[] goalDist;
		final long deadCornerMask;
		final long pushDeadMask;
		final long rightSrcMask;
		final long leftSrcMask;
		private final HashMap<Long, Integer> hCache = new HashMap<>();

		PuzzleBoard(int w, int h, long wallsMask, long goalsMask, long cratesMask, int player) {
			this.w = w;
			this.h = h;
			this.size = w * h;
			this.allMask = (1L << size) - 1L;
			this.wallsMask = wallsMask;
			this.goalsMask = goalsMask;
			this.cratesMask = cratesMask;
			this.player = player;
			this.floorMask = allMask & ~wallsMask;

			neighbors = new int[size * 4];
			Arrays.fill(neighbors, -1);
			long leftSrc = 0;
			long rightSrc = 0;
			for (int y = 0; y < h; y++) {
				for (int x = 0; x < w; x++) {
					int p = y * w + x;
					if (x < w - 1) {
						rightSrc |= 1L << p;
					}
					if (x > 0) {
						leftSrc |= 1L << p;
					}
					for (int d = 0; d < 4; d++) {
						int nx = x + DX[d];
						int ny = y + DY[d];
						if (nx < 0 || ny < 0 || nx >= w || ny >= h) {
							continue;
						}
						int np = ny * w + nx;
						if (((wallsMask >>> np) & 1L) == 0) {
							neighbors[p * 4 + d] = np;
						}
					}
				}
			}
			this.rightSrcMask = rightSrc;
			this.leftSrcMask = leftSrc;

			goalPositions = maskCells(goalsMask);

			// reverse push BFS from each goal: minimum pushes a lone crate needs
			pushGoalDistances = new int[goalPositions.length][size];
			for (int gi = 0; gi < goalPositions.length; gi++) {
				int[] dist = pushGoalDistances[gi];
				Arrays.fill(dist, INF);
				int goal = goalPositions[gi];
				dist[goal] = 0;
				int[] q = new int[size];
				int head = 0;
				int tail = 0;
				q[tail++] = goal;
				while (head < tail) {
					int cur = q[head++];
					int nd = dist[cur] + 1;
					int cx = cur % w;
					int cy = cur / w;
					for (int d = 0; d < 4; d++) {
						int px = cx - DX[d];
						int py = cy - DY[d];
						if (px < 0 || py < 0 || px >= w || py >= h) {
							continue;
						}
						int p = py * w + px;
						if (((floorMask >>> p) & 1L) == 0) {
							continue;
						}
						int bx = px - DX[d];
						int by = py - DY[d];
						if (bx < 0 || by < 0 || bx >= w || by >= h) {
							continue;
						}
						int behind = by * w + bx;
						if (((floorMask >>> behind) & 1L) == 0) {
							continue;
						}
						if (dist[p] == INF) {
							dist[p] = nd;
							q[tail++] = p;
						}
					}
				}
			}

			pushDist = new int[size];
			Arrays.fill(pushDist, INF);
			for (int p = 0; p < size; p++) {
				int best = INF;
				for (int[] dist : pushGoalDistances) {
					if (dist[p] < best) {
						best = dist[p];
					}
				}
				pushDist[p] = best;
			}

			// walking distance to the nearest goal (multi-source BFS)
			goalDist = new int[size];
			Arrays.fill(goalDist, INF);
			int[] q = new int[size];
			int head = 0;
			int tail = 0;
			for (int goal : goalPositions) {
				if (goalDist[goal] != 0) {
					goalDist[goal] = 0;
					q[tail++] = goal;
				}
			}
			while (head < tail) {
				int p = q[head++];
				int nd = goalDist[p] + 1;
				for (int d = 0; d < 4; d++) {
					int nb = neighbors[p * 4 + d];
					if (nb >= 0 && goalDist[nb] == INF) {
						goalDist[nb] = nd;
						q[tail++] = nb;
					}
				}
			}

			deadCornerMask = buildDeadCornerMask();
			pushDeadMask = buildPushDeadMask();
		}

		long bit(int p) {
			return 1L << p;
		}

		long expandMask(long frontier) {
			return (((frontier & rightSrcMask) << 1)
					| ((frontier & leftSrcMask) >> 1)
					| ((frontier << w) & allMask)
					| (frontier >> w)) & allMask;
		}

		long reachable(int start, long crates) {
			long free = floorMask & ~crates;
			if (((free >>> start) & 1L) == 0) {
				return 0;
			}
			long seen = 1L << start;
			long frontier = seen;
			while (frontier != 0) {
				long nb = expandMask(frontier) & free & ~seen;
				if (nb == 0) {
					break;
				}
				seen |= nb;
				frontier = nb;
			}
			return seen;
		}

		int[] walkDistances(int start, long crates) {
			int[] dist = new int[size];
			Arrays.fill(dist, INF);
			long free = floorMask & ~crates;
			if (((free >>> start) & 1L) == 0) {
				return dist;
			}
			dist[start] = 0;
			int[] q = new int[size];
			int head = 0;
			int tail = 0;
			q[tail++] = start;
			while (head < tail) {
				int p = q[head++];
				int nd = dist[p] + 1;
				for (int d = 0; d < 4; d++) {
					int nb = neighbors[p * 4 + d];
					if (nb >= 0 && ((free >>> nb) & 1L) != 0 && dist[nb] == INF) {
						dist[nb] = nd;
						q[tail++] = nb;
					}
				}
			}
			return dist;
		}

		/**
		 * Bitboard BFS from start to the requested cells; found targets get their
		 * distance in out, unreached target cells are set to -1.
		 */
		void walkDistancesTo(int start, long crates, long targetsMask, int[] out) {
			long free = floorMask & ~crates;
			// reset every requested cell, including targets blocked by a crate:
			// a stale distance from an earlier expansion would admit an illegal push
			long tb = targetsMask;
			while (tb != 0) {
				int p = Long.numberOfTrailingZeros(tb);
				out[p] = -1;
				tb &= tb - 1;
			}
			long remaining = targetsMask & free;
			if (((free >>> start) & 1L) == 0 || remaining == 0) {
				return;
			}
			long seen = 1L << start;
			long frontier = seen;
			int dist = 0;
			while (frontier != 0 && remaining != 0) {
				long hit = frontier & remaining;
				while (hit != 0) {
					int p = Long.numberOfTrailingZeros(hit);
					out[p] = dist;
					hit &= hit - 1;
				}
				remaining &= ~frontier;
				if (remaining == 0) {
					break;
				}
				long nb = expandMask(frontier) & free & ~seen;
				seen |= nb;
				frontier = nb;
				dist++;
			}
		}

		int[] shortestWalk(int start, int target, long crates) {
			if (start == target) {
				return new int[0];
			}
			long free = floorMask & ~crates;
			if (((free >>> target) & 1L) == 0) {
				return null;
			}
			int[] prev = new int[size];
			int[] prevDir = new int[size];
			Arrays.fill(prev, -1);
			int[] q = new int[size];
			int head = 0;
			int tail = 0;
			q[tail++] = start;
			prev[start] = start;
			boolean found = false;
			while (head < tail && !found) {
				int p = q[head++];
				for (int d = 0; d < 4; d++) {
					int nb = neighbors[p * 4 + d];
					if (nb < 0 || ((free >>> nb) & 1L) == 0 || prev[nb] != -1) {
						continue;
					}
					prev[nb] = p;
					prevDir[nb] = d;
					if (nb == target) {
						found = true;
						break;
					}
					q[tail++] = nb;
				}
			}
			if (!found) {
				return null;
			}
			int len = 0;
			int cur = target;
			while (cur != start) {
				cur = prev[cur];
				len++;
			}
			int[] res = new int[len];
			cur = target;
			for (int i = len - 1; i >= 0; i--) {
				res[i] = prevDir[cur];
				cur = prev[cur];
			}
			return res;
		}

		int heuristic(long cratesMask) {
			Integer cached = hCache.get(cratesMask);
			if (cached != null) {
				return cached;
			}
			int[] crateCells = maskCells(cratesMask);
			if (crateCells.length == 0) {
				hCache.put(cratesMask, 0);
				return 0;
			}
			final int big = 1_000_000;
			int k = goalPositions.length;
			if (crateCells.length != k || k == 0) {
				int total = 0;
				for (int p : crateCells) {
					total += Math.min(pushDist[p], big);
				}
				hCache.put(cratesMask, total);
				return total;
			}
			if (k == 1) {
				int total = Math.min(pushGoalDistances[0][crateCells[0]], big);
				hCache.put(cratesMask, total);
				return total;
			}
			int[][] cost = new int[k][k];
			for (int i = 0; i < k; i++) {
				for (int j = 0; j < k; j++) {
					cost[i][j] = Math.min(pushGoalDistances[j][crateCells[i]], big);
				}
			}
			int[] u = new int[k + 1];
			int[] v = new int[k + 1];
			int[] p = new int[k + 1];
			int[] way = new int[k + 1];
			for (int i = 1; i <= k; i++) {
				p[0] = i;
				int j0 = 0;
				int[] minv = new int[k + 1];
				Arrays.fill(minv, INF);
				boolean[] used = new boolean[k + 1];
				while (true) {
					used[j0] = true;
					int i0 = p[j0];
					int delta = INF;
					int j1 = 0;
					int[] row = cost[i0 - 1];
					for (int j = 1; j <= k; j++) {
						if (!used[j]) {
							int cur = row[j - 1] - u[i0] - v[j];
							if (cur < minv[j]) {
								minv[j] = cur;
								way[j] = j0;
							}
							if (minv[j] < delta) {
								delta = minv[j];
								j1 = j;
							}
						}
					}
					for (int j = 0; j <= k; j++) {
						if (used[j]) {
							u[p[j]] += delta;
							v[j] -= delta;
						} else {
							minv[j] -= delta;
						}
					}
					j0 = j1;
					if (p[j0] == 0) {
						break;
					}
				}
				while (true) {
					int j1 = way[j0];
					p[j0] = p[j1];
					j0 = j1;
					if (j0 == 0) {
						break;
					}
				}
			}
			int total = -v[0];
			hCache.put(cratesMask, total);
			return total;
		}

		private long buildDeadCornerMask() {
			long dead = 0;
			long bits = floorMask & ~goalsMask;
			while (bits != 0) {
				int p = Long.numberOfTrailingZeros(bits);
				bits &= bits - 1;
				int base = p * 4;
				boolean verticalBlocked = neighbors[base] < 0 || neighbors[base + 2] < 0;
				boolean horizontalBlocked = neighbors[base + 3] < 0 || neighbors[base + 1] < 0;
				if (verticalBlocked && horizontalBlocked) {
					dead |= 1L << p;
				}
			}
			return dead;
		}

		private long buildPushDeadMask() {
			long dead = 0;
			long bits = floorMask & ~goalsMask;
			while (bits != 0) {
				int p = Long.numberOfTrailingZeros(bits);
				bits &= bits - 1;
				if (pushDist[p] >= INF) {
					dead |= 1L << p;
				}
			}
			return dead;
		}

		Solution solvePush(int maxStates) {
			if (cratesMask == goalsMask) {
				return emptySolution();
			}
			if ((cratesMask & (deadCornerMask | pushDeadMask)) != 0) {
				return null;
			}
			long startReach = reachable(player, cratesMask);
			if (startReach == 0) {
				return null;
			}
			int startCanon = Long.numberOfTrailingZeros(startReach);
			StateKey startKey = new StateKey(cratesMask, startCanon);
			int h0 = heuristic(cratesMask);
			java.util.PriorityQueue<Node> heap = new java.util.PriorityQueue<>();
			long counter = 1;
			heap.add(new Node(h0, 0, counter++, startKey));
			HashMap<StateKey, Integer> bestG = new HashMap<>();
			HashMap<StateKey, ParentInfo> parent = new HashMap<>();
			bestG.put(startKey, 0);
			int expanded = 0;
			long deadMask = deadCornerMask | pushDeadMask;

			while (!heap.isEmpty()) {
				Node cur = heap.poll();
				Integer best = bestG.get(cur.key);
				if (best == null || best.intValue() != cur.g) {
					continue;
				}
				long crates = cur.key.crates;
				if (crates == goalsMask) {
					List<int[]> pushes = collectPushes(parent, cur.key);
					int[] moves = reconstructMoves(player, cratesMask, pushes);
					if (moves == null) {
						return null;
					}
					int[] pushDirs = new int[pushes.size()];
					for (int i = 0; i < pushes.size(); i++) {
						pushDirs[i] = pushes.get(i)[1];
					}
					return new Solution(moves, pushes.size(), pushDirs, expanded, h0,
							countTurns(pushDirs), true, false);
				}
				expanded++;
				if (expanded > maxStates) {
					return null;
				}
				long reach = reachable(cur.key.pos, crates);
				long bits = crates;
				while (bits != 0) {
					int cratePos = Long.numberOfTrailingZeros(bits);
					long lsb = 1L << cratePos;
					bits &= bits - 1;
					int nbBase = cratePos * 4;
					for (int d = 0; d < 4; d++) {
						int dest = neighbors[nbBase + d];
						if (dest < 0) {
							continue;
						}
						long destBit = 1L << dest;
						if ((crates & destBit) != 0) {
							continue;
						}
						if ((deadMask & destBit) != 0) {
							continue;
						}
						int behind = neighbors[nbBase + OPPOSITE[d]];
						if (behind < 0 || ((reach >>> behind) & 1L) == 0) {
							continue;
						}
						long newCrates = (crates ^ lsb) | destBit;
						long newReach = reachable(cratePos, newCrates);
						if (newReach == 0) {
							continue;
						}
						int newCanon = Long.numberOfTrailingZeros(newReach);
						StateKey newKey = new StateKey(newCrates, newCanon);
						int ng = cur.g + 1;
						Integer known = bestG.get(newKey);
						if (known != null && ng >= known) {
							continue;
						}
						bestG.put(newKey, ng);
						parent.put(newKey, new ParentInfo(cur.key, cratePos, d));
						heap.add(new Node(ng + heuristic(newCrates), ng, counter++, newKey));
					}
				}
			}
			return null;
		}

		Solution solveMoves(int maxStates) {
			if (cratesMask == goalsMask) {
				return emptySolution();
			}
			if ((cratesMask & (pushDeadMask | deadCornerMask)) != 0) {
				return null;
			}
			StateKey startKey = new StateKey(cratesMask, player);
			int h0 = heuristic(cratesMask);
			java.util.PriorityQueue<Node> heap = new java.util.PriorityQueue<>();
			long counter = 1;
			heap.add(new Node(h0, 0, counter++, startKey));
			HashMap<StateKey, Integer> bestG = new HashMap<>();
			HashMap<StateKey, ParentInfo> parent = new HashMap<>();
			bestG.put(startKey, 0);
			int expanded = 0;
			long deadMask = deadCornerMask | pushDeadMask;

			int[] pushCratePos = new int[size * 4];
			int[] pushDir = new int[size * 4];
			int[] pushBehind = new int[size * 4];
			long[] pushDestBit = new long[size * 4];
			int[] walkScratch = new int[size];

			while (!heap.isEmpty()) {
				Node cur = heap.poll();
				Integer best = bestG.get(cur.key);
				if (best == null || best.intValue() != cur.g) {
					continue;
				}
				long crates = cur.key.crates;
				int curPlayer = cur.key.pos;
				if (crates == goalsMask) {
					List<int[]> pushes = collectPushes(parent, cur.key);
					int[] moves = reconstructMoves(player, cratesMask, pushes);
					if (moves == null) {
						return null;
					}
					int[] pushDirs = new int[pushes.size()];
					for (int i = 0; i < pushes.size(); i++) {
						pushDirs[i] = pushes.get(i)[1];
					}
					return new Solution(moves, pushes.size(), pushDirs, expanded, h0,
							countTurns(pushDirs), true, true);
				}
				expanded++;
				if (expanded > maxStates) {
					return null;
				}

				int moveCount = 0;
				long targets = 0;
				long bits = crates;
				while (bits != 0) {
					int cratePos = Long.numberOfTrailingZeros(bits);
					bits &= bits - 1;
					int nbBase = cratePos * 4;
					for (int d = 0; d < 4; d++) {
						int dest = neighbors[nbBase + d];
						if (dest < 0) {
							continue;
						}
						long destBit = 1L << dest;
						if ((crates & destBit) != 0) {
							continue;
						}
						if ((deadMask & destBit) != 0) {
							continue;
						}
						int behind = neighbors[nbBase + OPPOSITE[d]];
						if (behind < 0) {
							continue;
						}
						pushCratePos[moveCount] = cratePos;
						pushDir[moveCount] = d;
						pushBehind[moveCount] = behind;
						pushDestBit[moveCount] = destBit;
						moveCount++;
						targets |= 1L << behind;
					}
				}
				if (moveCount == 0) {
					continue;
				}
				walkDistancesTo(curPlayer, crates, targets, walkScratch);
				for (int i = 0; i < moveCount; i++) {
					int wd = walkScratch[pushBehind[i]];
					if (wd < 0) {
						continue;
					}
					int cratePos = pushCratePos[i];
					long newCrates = (crates & ~(1L << cratePos)) | pushDestBit[i];
					StateKey newKey = new StateKey(newCrates, cratePos);
					int ng = cur.g + wd + 1;
					Integer known = bestG.get(newKey);
					if (known != null && ng >= known) {
						continue;
					}
					bestG.put(newKey, ng);
					parent.put(newKey, new ParentInfo(cur.key, cratePos, pushDir[i]));
					heap.add(new Node(ng + heuristic(newCrates), ng, counter++, newKey));
				}
			}
			return null;
		}

		private int[] reconstructMoves(int startPlayer, long startCrates, List<int[]> pushes) {
			int p = startPlayer;
			long crates = startCrates;
			List<Integer> moves = new ArrayList<>();
			for (int[] push : pushes) {
				int cratePos = push[0];
				int d = push[1];
				int behind = neighbors[cratePos * 4 + OPPOSITE[d]];
				int dest = neighbors[cratePos * 4 + d];
				if (behind < 0 || dest < 0) {
					return null;
				}
				if ((crates & (1L << dest)) != 0) {
					return null;
				}
				int[] walk = shortestWalk(p, behind, crates);
				if (walk == null) {
					return null;
				}
				for (int dir : walk) {
					moves.add(dir);
				}
				moves.add(d);
				crates = (crates & ~(1L << cratePos)) | (1L << dest);
				p = cratePos;
			}
			if (crates != goalsMask) {
				return null;
			}
			int[] res = new int[moves.size()];
			for (int i = 0; i < res.length; i++) {
				res[i] = moves.get(i);
			}
			return res;
		}
	}

	private static final class StateKey {
		final long crates;
		final int pos;

		StateKey(long crates, int pos) {
			this.crates = crates;
			this.pos = pos;
		}

		@Override
		public boolean equals(Object o) {
			if (this == o) {
				return true;
			}
			if (!(o instanceof StateKey)) {
				return false;
			}
			StateKey other = (StateKey) o;
			return crates == other.crates && pos == other.pos;
		}

		@Override
		public int hashCode() {
			return Long.hashCode(crates) * 31 + pos;
		}
	}

	private static final class ParentInfo {
		final StateKey prev;
		final int cratePos;
		final int dir;

		ParentInfo(StateKey prev, int cratePos, int dir) {
			this.prev = prev;
			this.cratePos = cratePos;
			this.dir = dir;
		}
	}

	private static final class Node implements Comparable<Node> {
		final int f;
		final int g;
		final long seq;
		final StateKey key;

		Node(int f, int g, long seq, StateKey key) {
			this.f = f;
			this.g = g;
			this.seq = seq;
			this.key = key;
		}

		@Override
		public int compareTo(Node other) {
			if (f != other.f) {
				return Integer.compare(f, other.f);
			}
			return Long.compare(seq, other.seq);
		}
	}

	private static final class Layout {
		final long walls;
		final long floor;

		Layout(long walls, long floor) {
			this.walls = walls;
			this.floor = floor;
		}
	}

	private static final class ReverseOp {
		final int cratePos;
		final int dir;
		final int playerPos;
		final int playerAfter;
		final int[] walk;

		ReverseOp(int cratePos, int dir, int playerPos, int playerAfter, int[] walk) {
			this.cratePos = cratePos;
			this.dir = dir;
			this.playerPos = playerPos;
			this.playerAfter = playerAfter;
			this.walk = walk;
		}
	}

	private static final class ReverseScramble {
		final long crates;
		final int player;
		final List<ReverseOp> ops;

		ReverseScramble(long crates, int player, List<ReverseOp> ops) {
			this.crates = crates;
			this.player = player;
			this.ops = ops;
		}
	}

	private static Solution emptySolution() {
		return new Solution(new int[0], 0, new int[0], 0, 0, 0, true, true);
	}

	private static List<int[]> collectPushes(HashMap<StateKey, ParentInfo> parent, StateKey goalKey) {
		List<int[]> pushes = new ArrayList<>();
		StateKey cur = goalKey;
		ParentInfo info;
		while ((info = parent.get(cur)) != null) {
			pushes.add(new int[]{info.cratePos, info.dir});
			cur = info.prev;
		}
		int i = 0;
		int j = pushes.size() - 1;
		while (i < j) {
			int[] tmp = pushes.get(i);
			pushes.set(i, pushes.get(j));
			pushes.set(j, tmp);
			i++;
			j--;
		}
		return pushes;
	}

	private static int countTurns(int[] pushDirs) {
		int turns = 0;
		for (int i = 1; i < pushDirs.length; i++) {
			if (pushDirs[i] != pushDirs[i - 1]) {
				turns++;
			}
		}
		return turns;
	}

	static int[] maskCells(long mask) {
		int[] out = new int[Long.bitCount(mask)];
		int i = 0;
		while (mask != 0) {
			long lsb = mask & -mask;
			out[i++] = Long.numberOfTrailingZeros(lsb);
			mask ^= lsb;
		}
		return out;
	}

	private static boolean connectedFloor(long floorMask, int w, int h) {
		if (floorMask == 0) {
			return false;
		}
		int size = w * h;
		long all = (1L << size) - 1L;
		long rightSrc = 0;
		long leftSrc = 0;
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				int p = y * w + x;
				if (x < w - 1) {
					rightSrc |= 1L << p;
				}
				if (x > 0) {
					leftSrc |= 1L << p;
				}
			}
		}
		int first = Long.numberOfTrailingZeros(floorMask);
		long seen = 1L << first;
		long frontier = seen;
		while (frontier != 0) {
			long nb = (((frontier & rightSrc) << 1)
					| ((frontier & leftSrc) >> 1)
					| ((frontier << w) & all)
					| (frontier >> w)) & floorMask & ~seen;
			if (nb == 0) {
				break;
			}
			seen |= nb;
			frontier = nb;
		}
		return seen == floorMask;
	}

	// -----------------------------------------------------------------------
	// Layout and goal helpers

	private static boolean[] shapeRemoved(String shape, int width, int height) {
		boolean[] removed = new boolean[width * height];
		if (shape == null || "rect".equals(shape)) {
			return removed;
		}
		if ("l".equals(shape)) {
			int cw = Math.max(1, (int) Math.round(width * 0.45));
			int ch = Math.max(1, (int) Math.round(height * 0.45));
			for (int y = 1; y <= ch; y++) {
				for (int x = width - cw + 1; x <= width; x++) {
					removed[(y - 1) * width + (x - 1)] = true;
				}
			}
		} else if ("t".equals(shape)) {
			int cw = Math.max(1, (int) Math.round(width * 0.28));
			int ch = Math.max(1, (int) Math.round(height * 0.35));
			for (int y = 1; y <= ch; y++) {
				for (int x = 1; x <= cw; x++) {
					removed[(y - 1) * width + (x - 1)] = true;
				}
				for (int x = width - cw + 1; x <= width; x++) {
					removed[(y - 1) * width + (x - 1)] = true;
				}
			}
		} else if ("plus".equals(shape)) {
			int cw = Math.max(1, (int) Math.round(width * 0.3));
			int ch = Math.max(1, (int) Math.round(height * 0.3));
			for (int y = 1; y <= height; y++) {
				for (int x = 1; x <= width; x++) {
					if ((x <= cw || x > width - cw) && (y <= ch || y > height - ch)) {
						removed[(y - 1) * width + (x - 1)] = true;
					}
				}
			}
		} else if ("octagon".equals(shape)) {
			int cut = Math.max(2, (int) Math.round(Math.min(width, height) * 0.4));
			for (int y = 1; y <= height; y++) {
				for (int x = 1; x <= width; x++) {
					int ax = Math.min(x - 1, width - x);
					int ay = Math.min(y - 1, height - y);
					if (ax + ay < cut) {
						removed[(y - 1) * width + (x - 1)] = true;
					}
				}
			}
		} else {
			throw new IllegalArgumentException("unknown shape " + shape);
		}
		return removed;
	}

	private static Layout makeLayout(int width, int height, float obstacleRatio,
			int minFloorCells, String shape, int requiredStart) {
		int size = width * height;
		long all = (1L << size) - 1L;
		boolean[] removed = shapeRemoved(shape, width, height);
		if (requiredStart >= 0 && removed[requiredStart]) {
			return null;
		}
		int usable = 0;
		for (boolean r : removed) {
			if (!r) {
				usable++;
			}
		}
		if (usable < minFloorCells) {
			return null;
		}
		long shapeWalls = 0;
		for (int i = 0; i < size; i++) {
			if (removed[i]) {
				shapeWalls |= 1L << i;
			}
		}
		float ratio = obstacleRatio > 0f ? obstacleRatio : Random.Float(0.10f, 0.16f);
		int targetObstacles = Math.max(usable >= 20 ? 1 : 0, (int) Math.round(usable * ratio));
		targetObstacles = Math.min(targetObstacles, Math.max(0, usable - minFloorCells));
		if (targetObstacles <= 0) {
			long walls = shapeWalls;
			return new Layout(walls, all & ~walls);
		}

		List<String> shapeNames = new ArrayList<>();
		for (int i = 0; i < 3; i++) shapeNames.add("single");
		for (int i = 0; i < 3; i++) shapeNames.add("domino");
		for (int i = 0; i < (usable >= 60 ? 2 : 1); i++) shapeNames.add("triomino");
		for (int i = 0; i < (usable >= 100 ? 1 : 0); i++) shapeNames.add("square");

		for (int layoutTry = 0; layoutTry < 80; layoutTry++) {
			boolean[] obstacle = new boolean[size];
			int obCount = 0;
			int tries = 0;
			int maxTries = targetObstacles * 12 + 30;
			while (obCount < targetObstacles && tries < maxTries) {
				tries++;
				String os = shapeNames.get(Random.Int(shapeNames.size()));
				int[] cells;
				if ("single".equals(os)) {
					int x = Random.IntRange(1, width);
					int y = Random.IntRange(1, height);
					cells = new int[]{(y - 1) * width + (x - 1)};
				} else if ("domino".equals(os)) {
					int x = Random.IntRange(1, width);
					int y = Random.IntRange(1, height);
					if (Random.Float() < 0.5f) {
						cells = new int[]{(y - 1) * width + (x - 1), (y - 1) * width + x};
					} else {
						cells = new int[]{(y - 1) * width + (x - 1), y * width + (x - 1)};
					}
				} else if ("triomino".equals(os)) {
					int x = Random.IntRange(1, width);
					int y = Random.IntRange(1, height);
					if (Random.Float() < 0.5f) {
						cells = new int[]{(y - 1) * width + (x - 1),
								(y - 1) * width + x, (y - 1) * width + (x + 1)};
					} else {
						cells = new int[]{(y - 1) * width + (x - 1),
								y * width + (x - 1), (y + 1) * width + (x - 1)};
					}
				} else {
					int x = Random.IntRange(1, Math.max(1, width - 1));
					int y = Random.IntRange(1, Math.max(1, height - 1));
					cells = new int[]{(y - 1) * width + (x - 1), (y - 1) * width + x,
							y * width + (x - 1), y * width + x};
				}
				boolean ok = true;
				for (int cell : cells) {
					if (cell < 0 || cell >= size) {
						ok = false;
						break;
					}
					if (removed[cell]) {
						ok = false;
						break;
					}
					if (cell == requiredStart) {
						ok = false;
						break;
					}
					if (obstacle[cell]) {
						ok = false;
						break;
					}
				}
				if (!ok || obCount + cells.length > targetObstacles + 2) {
					continue;
				}
				for (int cell : cells) {
					if (!obstacle[cell]) {
						obstacle[cell] = true;
						obCount++;
					}
				}
			}
			if (obCount < Math.max(1, targetObstacles / 2)) {
				continue;
			}
			long walls = shapeWalls;
			for (int i = 0; i < size; i++) {
				if (obstacle[i]) {
					walls |= 1L << i;
				}
			}
			long floor = all & ~walls;
			if (Long.bitCount(floor) < minFloorCells) {
				continue;
			}
			if (!connectedFloor(floor, width, height)) {
				continue;
			}
			return new Layout(walls, floor);
		}
		return null;
	}

	private static long chooseGoals(int width, int height, long floorMask, int count, int requiredStart) {
		int[] allCells = maskCells(floorMask);
		int[] cells;
		if (requiredStart >= 0) {
			int n = 0;
			for (int p : allCells) {
				if (p != requiredStart) {
					n++;
				}
			}
			cells = new int[n];
			int i = 0;
			for (int p : allCells) {
				if (p != requiredStart) {
					cells[i++] = p;
				}
			}
		} else {
			cells = allCells;
		}
		if (count <= 0 || cells.length < count) {
			return -1L;
		}
		boolean[] chosenSet = new boolean[width * height];
		int[] chosen = new int[count];
		chosen[0] = cells[Random.Int(cells.length)];
		chosenSet[chosen[0]] = true;
		int chosenCount = 1;
		while (chosenCount < count) {
			double bestScore = -1;
			int[] bestCells = new int[cells.length];
			int bestCount = 0;
			for (int p : cells) {
				if (chosenSet[p]) {
					continue;
				}
				int x = p % width;
				int y = p / width;
				int md = INF;
				for (int i = 0; i < chosenCount; i++) {
					int g = chosen[i];
					int gx = g % width;
					int gy = g / width;
					int d = (x - gx) * (x - gx) + (y - gy) * (y - gy);
					if (d < md) {
						md = d;
					}
				}
				double tie = Random.Float() * 0.001;
				double score = md + tie;
				if (score > bestScore) {
					bestScore = score;
					bestCells[0] = p;
					bestCount = 1;
				} else if (score == bestScore) {
					bestCells[bestCount++] = p;
				}
			}
			int pick = bestCells[Random.Int(bestCount)];
			chosen[chosenCount++] = pick;
			chosenSet[pick] = true;
		}
		long mask = 0;
		for (int i = 0; i < chosenCount; i++) {
			mask |= 1L << chosen[i];
		}
		return mask;
	}

	private static ReverseScramble reverseScramble(PuzzleBoard board, int targetPulls) {
		long crates = board.goalsMask;
		long floor = board.floorMask & ~crates;
		if (floor == 0) {
			return null;
		}
		int[] floorCells = maskCells(floor);
		int player = floorCells[Random.Int(floorCells.length)];
		int firstPull = -1;
		int firstPullP = -1;
		List<ReverseOp> ops = new ArrayList<>();

		for (int step = 0; step < targetPulls; step++) {
			long reach = board.reachable(player, crates);
			int[] distances = board.walkDistances(player, crates);
			List<double[]> options = new ArrayList<>();
			List<int[]> optionData = new ArrayList<>();
			long cratesOnGoals = crates & board.goalsMask;
			long bits = crates;
			while (bits != 0) {
				int cpos = Long.numberOfTrailingZeros(bits);
				long lsb = 1L << cpos;
				bits &= bits - 1;
				boolean onGoal = (board.goalsMask & lsb) != 0;
				int nbBase = cpos * 4;
				for (int d = 0; d < 4; d++) {
					int p = board.neighbors[nbBase + d];
					if (p < 0) {
						continue;
					}
					int n = board.neighbors[p * 4 + d];
					if (n < 0) {
						continue;
					}
					if ((crates & ((1L << p) | (1L << n))) != 0) {
						continue;
					}
					if (((reach >>> p) & 1L) == 0) {
						continue;
					}
					if (firstPull >= 0 && cpos == firstPullP && p == firstPull) {
						continue;
					}
					double wgt = 1.0;
					if (cratesOnGoals != 0 && !onGoal) {
						wgt *= 0.18;
					}
					if (onGoal && (board.goalsMask & (1L << p)) == 0) {
						wgt *= 6.0;
					}
					if ((board.goalsMask & (1L << p)) != 0) {
						wgt *= 0.12;
					}
					int before = board.goalDist[cpos];
					int after = board.goalDist[p];
					wgt *= 1.0 + 0.35 * Math.max(0, after - before) + 0.15 * (after - before);
					wgt /= 1.0 + 0.16 * distances[p];
					wgt = Math.max(wgt, 0.01);
					options.add(new double[]{wgt});
					optionData.add(new int[]{cpos, d, p, n});
				}
			}
			if (options.isEmpty()) {
				break;
			}
			double total = 0;
			for (double[] o : options) {
				total += o[0];
			}
			double roll = Random.Float() * total;
			int chosen = options.size() - 1;
			double acc = 0;
			for (int i = 0; i < options.size(); i++) {
				acc += options.get(i)[0];
				if (roll <= acc) {
					chosen = i;
					break;
				}
			}
			int[] od = optionData.get(chosen);
			int cpos = od[0];
			int d = od[1];
			int p = od[2];
			int n = od[3];
			int[] walk = board.shortestWalk(player, p, crates);
			if (walk == null) {
				break;
			}
			ops.add(new ReverseOp(cpos, d, p, n, walk));
			crates = (crates & ~(1L << cpos)) | (1L << p);
			player = n;
			firstPull = cpos;
			firstPullP = p;
		}

		if ((crates & board.goalsMask) != 0) {
			return null;
		}
		if (crates == board.goalsMask) {
			return null;
		}
		if ((crates & (1L << player)) != 0) {
			return null;
		}
		return new ReverseScramble(crates, player, ops);
	}

	private static Solution reverseProof(PuzzleBoard board, ReverseScramble scramble, int searchCap) {
		if (scramble == null || scramble.ops.isEmpty()) {
			return null;
		}
		long crates = board.cratesMask;
		int player = board.player;
		List<Integer> moves = new ArrayList<>();
		if (player != scramble.player) {
			int[] prefix = board.shortestWalk(player, scramble.player, crates);
			if (prefix == null) {
				return null;
			}
			for (int dir : prefix) {
				moves.add(dir);
			}
			player = scramble.player;
		}
		List<Integer> pushDirs = new ArrayList<>();
		for (int idx = scramble.ops.size() - 1; idx >= 0; idx--) {
			ReverseOp op = scramble.ops.get(idx);
			if (player != op.playerAfter) {
				return null;
			}
			if ((crates & (1L << op.playerPos)) == 0 || (crates & (1L << op.cratePos)) != 0) {
				return null;
			}
			int pushDir = OPPOSITE[op.dir];
			if (board.neighbors[op.playerAfter * 4 + pushDir] != op.playerPos
					|| board.neighbors[op.playerPos * 4 + pushDir] != op.cratePos) {
				return null;
			}
			moves.add(pushDir);
			pushDirs.add(pushDir);
			crates = (crates & ~(1L << op.playerPos)) | (1L << op.cratePos);
			player = op.playerPos;
			for (int i = op.walk.length - 1; i >= 0; i--) {
				int step = OPPOSITE[op.walk[i]];
				int nxt = board.neighbors[player * 4 + step];
				if (nxt < 0 || (crates & (1L << nxt)) != 0) {
					return null;
				}
				player = nxt;
				moves.add(step);
			}
		}
		if (crates != board.goalsMask) {
			return null;
		}
		int[] moveArr = new int[moves.size()];
		for (int i = 0; i < moveArr.length; i++) {
			moveArr[i] = moves.get(i);
		}
		int[] pd = new int[pushDirs.size()];
		for (int i = 0; i < pd.length; i++) {
			pd[i] = pushDirs.get(i);
		}
		return new Solution(moveArr, pd.length, pd, searchCap,
				board.heuristic(board.cratesMask), countTurns(pd), false, false);
	}

	private static double interestScore(PuzzleBoard board, Solution result, int cratesCount) {
		int expanded = Math.min(result.statesExpanded, 20000);
		return 4.0 * result.pushes
				+ 2.0 * result.turns
				+ 0.15 * Math.min(result.moves.length, 150)
				+ 0.01 * expanded
				+ 3.0 * cratesCount
				+ 0.1 * Long.bitCount(board.goalsMask)
				+ 0.02 * Math.max(0, result.initialGoalDistance);
	}

	private static int distinctPushDirs(Solution solution) {
		int mask = 0;
		for (int d : solution.pushDirs) {
			mask |= 1 << d;
		}
		return Integer.bitCount(mask);
	}

	// -----------------------------------------------------------------------
	// Generator entry point

	static SokobanPuzzle generate(int width, int height, int requiredStart, Options opts) {
		if (width < 4 || height < 4 || width * height > 62
				|| requiredStart < 0 || requiredStart >= width * height) {
			return null;
		}
		if (opts == null) {
			opts = new Options();
		}
		if (!Arrays.asList(SHAPES).contains(opts.shape)) {
			opts.shape = "rect";
		}
		int area = width * height;
		int crates = opts.crates;
		if (crates <= 0) {
			crates = area >= 42 ? 4 : area >= 20 ? 3 : 2;
		}
		if (crates < 1 || crates > area / 2) {
			return null;
		}
		int minPushes = opts.minPushes > 0 ? opts.minPushes : Math.max(6, crates + 4);
		int minMoves = opts.minMoves > 0 ? opts.minMoves : Math.max(12, crates * 3);
		int moveCap = opts.moveMaxStates > 0 ? opts.moveMaxStates : Math.max(20000, opts.maxStates);
		int minFloorCells = Math.max(16, crates * 4 + 4);

		SokobanPuzzle best = null;
		double bestScore = -1;
		int accepted = 0;

		for (int attempt = 0; attempt < opts.attempts; attempt++) {
			Layout layout = makeLayout(width, height, opts.obstacleRatio, minFloorCells,
					opts.shape, requiredStart);
			if (layout == null) {
				continue;
			}
			long wallsMask = layout.walls;
			long floorMask = layout.floor;
			long goalsMask = chooseGoals(width, height, floorMask, crates, requiredStart);
			if (goalsMask < 0) {
				continue;
			}
			int dummyPlayer = Long.numberOfTrailingZeros(floorMask);
			PuzzleBoard base = new PuzzleBoard(width, height, wallsMask, goalsMask, goalsMask, dummyPlayer);
			int pullTarget = Math.max(1, (int) ((crates * Random.IntRange(3, 6)
					+ Random.IntRange(4, 12)) * opts.pullScale));
			ReverseScramble scramble = reverseScramble(base, pullTarget);
			if (scramble == null) {
				continue;
			}
			long cratesMask = scramble.crates;
			if ((cratesMask & goalsMask) != 0) {
				continue;
			}
			long startBit = 1L << requiredStart;
			if ((wallsMask & startBit) != 0 || (cratesMask & startBit) != 0) {
				continue;
			}
			PuzzleBoard board = new PuzzleBoard(width, height, wallsMask, goalsMask,
					cratesMask, requiredStart);
			long startReach = board.reachable(scramble.player, cratesMask);
			if (startReach == 0 || ((startReach >>> requiredStart) & 1L) == 0) {
				continue;
			}

			Solution pushResult = board.solvePush(opts.maxStates);
			int minPushCount = -1;
			if (pushResult != null) {
				minPushCount = pushResult.pushes;
			} else {
				Solution proof = reverseProof(board, scramble, opts.maxStates);
				if (proof == null) {
					continue;
				}
				pushResult = proof;
			}

			int detour = pushResult.pushes - pushResult.initialGoalDistance;
			if (pushResult.pushes < minPushes
					|| detour < opts.minDetour
					|| pushResult.moves.length < minMoves
					|| (!opts.objectiveMoves && opts.maxMoves >= 0 && pushResult.moves.length > opts.maxMoves)
					|| pushResult.turns < opts.minTurns
					|| pushResult.statesExpanded < opts.minStates
					|| distinctPushDirs(pushResult) < opts.minPushDirs
					|| (opts.requireOptimal && !opts.objectiveMoves && !pushResult.optimalSearchCompleted)) {
				continue;
			}

			Solution result;
			boolean movesOptimal;
			if (!opts.objectiveMoves) {
				result = pushResult;
				movesOptimal = pushResult.optimalSearchCompleted;
				if (opts.requireOptimal && !movesOptimal) {
					continue;
				}
			} else {
				Solution moveResult = board.solveMoves(moveCap);
				if (moveResult == null) {
					if (opts.requireOptimal) {
						continue;
					}
					result = pushResult;
					movesOptimal = false;
				} else {
					result = moveResult;
					movesOptimal = true;
				}
				if (result.moves.length < minMoves
						|| (opts.maxMoves >= 0 && result.moves.length > opts.maxMoves)
						|| (opts.requirePushMinimal && (minPushCount < 0 || result.pushes != minPushCount))) {
					continue;
				}
			}

			double score = interestScore(board, pushResult, crates);
			accepted++;
			if (best == null || score > bestScore) {
				bestScore = score;
				SokobanPuzzle puzzle = new SokobanPuzzle(width, height, wallsMask, goalsMask,
						cratesMask, requiredStart);
				puzzle.solution = result.moves;
				puzzle.pushDirs = result.pushDirs;
				puzzle.pushes = result.pushes;
				puzzle.minPushes = minPushCount;
				puzzle.detour = detour;
				puzzle.turns = result.turns;
				puzzle.statesExpanded = result.statesExpanded;
				puzzle.movesOptimal = movesOptimal;
				puzzle.shape = opts.shape;
				puzzle.score = score;
				best = puzzle;
			}
			if (best != null && accepted >= 4 && result.pushes >= minPushes + 3) {
				break;
			}
		}
		return best;
	}

	// -----------------------------------------------------------------------
	// Legacy scramble generator (small boards, and ultimate fallback)

	static SokobanPuzzle generateLegacy(int w, int h, int requiredStart) {
		if (w < 3 || h < 3 || w * h > 62 || requiredStart < 0 || requiredStart >= w * h) {
			return null;
		}
		int size = w * h;
		long all = (1L << size) - 1L;
		long startBit = 1L << requiredStart;

		for (int attempt = 0; attempt < 250; attempt++) {
			long walls = randomWallsLegacy(w, h, requiredStart);
			if ((walls & startBit) != 0) {
				continue;
			}
			long floor = all & ~walls;
			int floorCount = Long.bitCount(floor);
			if (floorCount < 8 || !connectedFloor(floor, w, h)) {
				continue;
			}
			int k = (floorCount >= 14 && floorCount <= 40) ? 3 : 2;
			if (k > floorCount - 3) {
				k = 1;
			}
			List<Integer> candidates = new ArrayList<>();
			for (int p : maskCells(floor)) {
				if (p != requiredStart) {
					candidates.add(p);
				}
			}
			Random.shuffle(candidates);
			long goals = 0;
			for (int i = 0; i < k && i < candidates.size(); i++) {
				goals |= 1L << candidates.get(i);
			}
			if (Long.bitCount(goals) != k) {
				continue;
			}
			List<Integer> freeSpots = new ArrayList<>();
			for (int p : candidates) {
				if (((goals >>> p) & 1L) == 0) {
					freeSpots.add(p);
				}
			}
			if (freeSpots.isEmpty()) {
				continue;
			}
			int player = freeSpots.get(Random.Int(freeSpots.size()));
			long crates = goals;
			int steps = Random.IntRange(25, 70);
			for (int s = 0; s < steps; s++) {
				List<int[]> options = new ArrayList<>();
				int px = player % w;
				int py = player / w;
				for (int d = 0; d < 4; d++) {
					int nx = px + DX[d];
					int ny = py + DY[d];
					if (!floorCellLegacy(w, h, walls, nx, ny)) {
						continue;
					}
					int ncell = ny * w + nx;
					long nbit = 1L << ncell;
					if ((crates & nbit) == 0) {
						options.add(new int[]{d, 0});
					}
					int bx = px - DX[d];
					int by = py - DY[d];
					if (floorCellLegacy(w, h, walls, bx, by)) {
						int bcell = by * w + bx;
						if (((crates >>> bcell) & 1L) != 0 && (crates & nbit) == 0) {
							options.add(new int[]{d, 1, bcell});
						}
					}
				}
				if (options.isEmpty()) {
					break;
				}
				int[] opt = options.get(Random.Int(options.size()));
				int d = opt[0];
				int px2 = px + DX[d];
				int py2 = py + DY[d];
				int ncell = py2 * w + px2;
				if (opt[1] == 1) {
					int bcell = opt[2];
					crates = (crates & ~(1L << bcell)) | (1L << player);
				}
				player = ncell;
			}
			if (crates == goals) {
				continue;
			}
			if ((crates & startBit) != 0) {
				continue;
			}
			if (!reachableLegacy(w, h, walls, crates, player, requiredStart)) {
				continue;
			}
			PuzzleBoard board = new PuzzleBoard(w, h, walls, goals, crates, requiredStart);
			Solution sol = board.solveMoves(10000);
			if (sol == null) {
				sol = board.solvePush(10000);
			}
			if (sol == null || sol.moves.length < 5) {
				continue;
			}
			SokobanPuzzle puzzle = new SokobanPuzzle(w, h, walls, goals, crates, requiredStart);
			puzzle.solution = sol.moves;
			puzzle.pushDirs = sol.pushDirs;
			puzzle.pushes = sol.pushes;
			puzzle.minPushes = sol.movesOptimal || sol.optimalSearchCompleted ? sol.pushes : -1;
			puzzle.detour = sol.pushes - sol.initialGoalDistance;
			puzzle.turns = sol.turns;
			puzzle.statesExpanded = sol.statesExpanded;
			puzzle.movesOptimal = sol.movesOptimal;
			puzzle.shape = "rect";
			return puzzle;
		}
		return null;
	}

	private static long randomWallsLegacy(int w, int h, int requiredStart) {
		long walls = 0;
		if (w >= 5 && h >= 5) {
			int pillars = Random.IntRange(1, 3);
			int attempts = 0;
			while (pillars > 0 && attempts++ < 40) {
				int x = Random.IntRange(1, w - 2);
				int y = Random.IntRange(1, h - 2);
				int cell = y * w + x;
				if (cell == requiredStart) {
					continue;
				}
				long bit = 1L << cell;
				if ((walls & bit) != 0) {
					continue;
				}
				long candidate = walls | bit;
				long floor = ((1L << (w * h)) - 1L) & ~candidate;
				if (!connectedFloor(floor, w, h)) {
					continue;
				}
				walls = candidate;
				pillars--;
			}
		}
		return walls;
	}

	private static boolean floorCellLegacy(int w, int h, long walls, int x, int y) {
		return x >= 0 && y >= 0 && x < w && y < h && ((walls >>> (y * w + x)) & 1L) == 0;
	}

	private static boolean reachableLegacy(int w, int h, long walls, long crates, int from, int to) {
		if (((crates >>> to) & 1L) != 0) {
			return false;
		}
		int size = w * h;
		boolean[] seen = new boolean[size];
		int[] queue = new int[size];
		int head = 0;
		int tail = 0;
		seen[from] = true;
		queue[tail++] = from;
		while (head < tail) {
			int cur = queue[head++];
			if (cur == to) {
				return true;
			}
			int x = cur % w;
			int y = cur / w;
			for (int d = 0; d < 4; d++) {
				int nx = x + DX[d];
				int ny = y + DY[d];
				if (!floorCellLegacy(w, h, walls, nx, ny)) {
					continue;
				}
				int ncell = ny * w + nx;
				if (((crates >>> ncell) & 1L) != 0 || seen[ncell]) {
					continue;
				}
				seen[ncell] = true;
				queue[tail++] = ncell;
			}
		}
		return false;
	}

	// -----------------------------------------------------------------------
	// Facade helpers

	static Solution solveMoves(int w, int h, long walls, long goals, long crates, int player, int maxStates) {
		PuzzleBoard board = new PuzzleBoard(w, h, walls, goals, crates, player);
		return board.solveMoves(maxStates);
	}

	static Solution solvePush(int w, int h, long walls, long goals, long crates, int player, int maxStates) {
		PuzzleBoard board = new PuzzleBoard(w, h, walls, goals, crates, player);
		return board.solvePush(maxStates);
	}

	static String dirsToString(int[] dirs) {
		if (dirs == null) {
			return "";
		}
		char[] chars = {'U', 'R', 'D', 'L'};
		StringBuilder sb = new StringBuilder(dirs.length);
		for (int d : dirs) {
			sb.append(chars[((d % 4) + 4) % 4]);
		}
		return sb.toString();
	}
}
