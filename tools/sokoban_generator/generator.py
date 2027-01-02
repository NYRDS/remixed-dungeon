#!/usr/bin/env python3
"""Standalone Sokoban puzzle generator and verifier.

This tool lives outside the Remixed Dungeon game code so the search and
quality checks can be iterated without coupling to the Android/Desktop build.
It deliberately supports larger boards than the current in-game prototype
(which uses a single 64-bit mask and caps boards at 62 cells): every board is
represented with Python arbitrary-size integer bitmasks.

Board conventions
-----------------
* ``--width`` / ``--height`` are the inner playable cells.  The serialized
  board adds a one-cell wall border, so a 12x12 playfield becomes a 14x14
  XSB map.
* ``#`` wall, ``x`` pit/hole (blocked for both hero and crates, custom display
  symbol), ``.`` goal, ``$`` crate, ``@`` player, ``*`` crate on goal and
  ``+`` player on goal.  Floor cells are spaces.
* A pit is an obstacle for board logic just like a wall, but is serialized
  separately so a Remixed Dungeon integration can map it to a guarded
  ``Terrain.CHASM`` later instead of losing the visual distinction.

Generator outline
-----------------
1. Build a connected floor layout with random wall/pit shapes.
2. Pick well-spread goal cells.
3. Start from the solved state (one crate on every goal) and randomly pull
   crates backwards using valid reverse-push actions.  The reverse walk is
   biased to clear every goal and to spread crates away from their targets.
4. Verify the resulting puzzle with a push-based A* solver.  Only puzzles
   with all goals empty at the start and enough push/move/search effort are
   accepted; the best candidate among ``--attempts`` is returned.
"""

from __future__ import annotations

import argparse
import heapq
import json
import random
import sys
import time
from collections import deque
from dataclasses import dataclass, field
from typing import Dict, Iterable, List, Optional, Sequence, Tuple

DX = (0, 1, 0, -1)
DY = (-1, 0, 1, 0)
MOVE_CHARS = "URDL"
OPPOSITE = (2, 3, 0, 1)
INF = 10**9


@dataclass
class SolveResult:
    moves: str
    pushes: int
    push_dirs: List[int]
    states_expanded: int
    initial_goal_distance: int
    turns: int
    optimal_search_completed: bool = True

    @property
    def moves_count(self) -> int:
        return len(self.moves)


@dataclass
class Puzzle:
    width: int
    height: int
    walls_mask: int
    pits_mask: int
    goals_mask: int
    crates_mask: int
    player: int
    ascii: str
    solution: SolveResult
    crates_count: int
    obstacles_count: int
    walls_count: int
    pits_count: int
    seed: int
    score: float
    shape: str = "rect"
    moves_optimal: bool = False
    min_pushes: Optional[int] = None
    detour: int = 0

    def to_dict(self) -> dict:
        if self.min_pushes is not None:
            push_minimal = self.solution.pushes == self.min_pushes
        else:
            push_minimal = self.solution.optimal_search_completed
        return {
            "width": self.width,
            "height": self.height,
            "shape": self.shape,
            "grid_width": self.width + 2,
            "grid_height": self.height + 2,
            "crates": self.crates_count,
            "obstacles": {
                "total": self.obstacles_count,
                "walls": self.walls_count,
                "pits": self.pits_count,
            },
            "solution": self.solution.moves,
            "solution_moves": self.solution.moves_count,
            "pushes": self.solution.pushes,
            "moves_optimal": self.moves_optimal,
            "min_pushes": self.min_pushes,
            "push_minimal": push_minimal,
            "push_turns": self.solution.turns,
            "states_expanded": self.solution.states_expanded,
            "initial_goal_distance": self.solution.initial_goal_distance,
            "detour": self.detour,
            "score": round(self.score, 2),
            "seed": self.seed,
            "ascii": self.ascii.splitlines(),
        }


class Board:
    """Bitmask Sokoban board used by both the solver and the generator."""

    def __init__(
        self,
        width: int,
        height: int,
        walls_mask: int,
        pits_mask: int,
        goals_mask: int,
        crates_mask: int,
        player: int,
    ) -> None:
        self.width = width
        self.height = height
        self.grid_width = width + 2
        self.grid_height = height + 2
        self.size = self.grid_width * self.grid_height
        self.full_mask = (1 << self.size) - 1
        self.walls_mask = walls_mask
        self.pits_mask = pits_mask
        self.blocked_mask = walls_mask | pits_mask
        self.goals_mask = goals_mask
        self.crates_mask = crates_mask
        self.player = player
        self.floor_mask = self.full_mask & ~self.blocked_mask

        self.neighbors: List[Tuple[int, int, int, int]] = [(-1, -1, -1, -1)] * self.size
        self._build_neighbors()
        self.goal_positions: List[int] = _mask_cells(self.goals_mask)
        self.goal_distances: List[List[int]] = self._build_goal_distances()
        self.goal_dist: List[int] = [
            min((d[p] for d in self.goal_distances), default=INF)
            for p in range(self.size)
        ]
        self.dead_corner_mask = self._build_dead_corner_mask()
        self.push_goal_distances: List[List[int]] = self._build_push_goal_distances()
        self.push_dist: List[int] = [
            min((d[p] for d in self.push_goal_distances), default=INF)
            for p in range(self.size)
        ]
        # cells from which a lone crate can never be pushed to any goal
        self.push_dead_mask = 0
        bits = self.floor_mask & ~self.goals_mask
        while bits:
            lsb = bits & -bits
            p = lsb.bit_length() - 1
            bits ^= lsb
            if self.push_dist[p] >= INF:
                self.push_dead_mask |= lsb
        self._h_cache: Dict[int, int] = {}

    def idx(self, x: int, y: int) -> int:
        return y * self.grid_width + x

    def coords(self, pos: int) -> Tuple[int, int]:
        return pos % self.grid_width, pos // self.grid_width

    def _build_neighbors(self) -> None:
        w = self.grid_width
        floor = self.floor_mask
        neigh = [(-1, -1, -1, -1)] * self.size
        bits = floor
        while bits:
            lsb = bits & -bits
            pos = lsb.bit_length() - 1
            bits ^= lsb
            nb = []
            for d in range(4):
                np = pos + DY[d] * w + DX[d]
                if 0 <= np < self.size and ((floor >> np) & 1):
                    nb.append(np)
                else:
                    nb.append(-1)
            neigh[pos] = tuple(nb)  # type: ignore[assignment]
        self.neighbors = neigh

    def _build_goal_distances(self) -> List[List[int]]:
        """Distances from every cell to each goal (one BFS per goal)."""
        all_dists: List[List[int]] = []
        for goal in self.goal_positions:
            dist = [INF] * self.size
            dist[goal] = 0
            q = deque([goal])
            while q:
                p = q.popleft()
                nd = dist[p] + 1
                for nb in self.neighbors[p]:
                    if nb >= 0 and dist[nb] == INF:
                        dist[nb] = nd
                        q.append(nb)
            all_dists.append(dist)
        return all_dists

    def _build_push_goal_distances(self) -> List[List[int]]:
        """Min pushes a lone crate needs to reach each goal (reverse push BFS).

        Ignores other crates and the player's ability to walk around; therefore
        it is an admissible lower bound on pushes in the real puzzle.
        """
        all_dists: List[List[int]] = []
        floor = self.floor_mask
        w = self.grid_width
        h = self.grid_height
        for goal in self.goal_positions:
            dist = [INF] * self.size
            dist[goal] = 0
            q = deque([goal])
            while q:
                cur = q.popleft()
                nd = dist[cur] + 1
                cx, cy = cur % w, cur // w
                for d in range(4):
                    # predecessor crate cell such that pushing from it in
                    # direction d lands the crate on cur
                    px, py = cx - DX[d], cy - DY[d]
                    if px < 0 or py < 0 or px >= w or py >= h:
                        continue
                    p = py * w + px
                    if not ((floor >> p) & 1):
                        continue
                    bx, by = px - DX[d], py - DY[d]
                    if bx < 0 or by < 0 or bx >= w or by >= h:
                        continue
                    behind = by * w + bx
                    if not ((floor >> behind) & 1):
                        continue
                    if dist[p] == INF:
                        dist[p] = nd
                        q.append(p)
            all_dists.append(dist)
        return all_dists

    def _build_dead_corner_mask(self) -> int:
        dead = 0
        bits = self.floor_mask & ~self.goals_mask
        while bits:
            lsb = bits & -bits
            p = lsb.bit_length() - 1
            bits ^= lsb
            u, r, d, l = self.neighbors[p]
            vertical_blocked = (u < 0) or (d < 0)
            horizontal_blocked = (l < 0) or (r < 0)
            if vertical_blocked and horizontal_blocked:
                dead |= lsb
        return dead

    def reachable(self, player: int, crates_mask: int) -> int:
        """Bitmask of cells reachable by the player without crossing crates."""
        free = self.floor_mask & ~crates_mask
        if not ((free >> player) & 1):
            return 0
        seen = 1 << player
        frontier = seen
        w = self.grid_width
        while frontier:
            nb = ((frontier << 1) | (frontier >> 1) | (frontier << w) | (frontier >> w))
            nb &= free & ~seen
            if not nb:
                break
            seen |= nb
            frontier = nb
        return seen

    def heuristic(self, crates_mask: int) -> int:
        """Admissible lower bound: minimum assignment of crates to goals."""
        cached = self._h_cache.get(crates_mask)
        if cached is not None:
            return cached
        crate_cells = _mask_cells(crates_mask)
        goals = self.goal_positions
        if not crate_cells:
            self._h_cache[crates_mask] = 0
            return 0
        big = 10 ** 6
        if len(crate_cells) != len(goals):
            total = sum(min(self.push_dist[p], big) for p in crate_cells)
            self._h_cache[crates_mask] = total
            return total
        k = len(goals)
        if k == 1:
            total = min(self.push_goal_distances[0][crate_cells[0]], big)
            self._h_cache[crates_mask] = total
            return total
        # Hungarian algorithm on the k x k crate-to-goal push-distance matrix.
        gd = self.push_goal_distances
        cost = [
            [min(gd[j][crate_cells[i]], big) for j in range(k)]
            for i in range(k)
        ]
        u = [0] * (k + 1)
        v = [0] * (k + 1)
        p = [0] * (k + 1)
        way = [0] * (k + 1)
        for i in range(1, k + 1):
            p[0] = i
            j0 = 0
            minv = [INF] * (k + 1)
            used = [False] * (k + 1)
            while True:
                used[j0] = True
                i0 = p[j0]
                delta = INF
                j1 = 0
                row = cost[i0 - 1]
                for j in range(1, k + 1):
                    if not used[j]:
                        cur = row[j - 1] - u[i0] - v[j]
                        if cur < minv[j]:
                            minv[j] = cur
                            way[j] = j0
                        if minv[j] < delta:
                            delta = minv[j]
                            j1 = j
                for j in range(k + 1):
                    if used[j]:
                        u[p[j]] += delta
                        v[j] -= delta
                    else:
                        minv[j] -= delta
                j0 = j1
                if p[j0] == 0:
                    break
            while True:
                j1 = way[j0]
                p[j0] = p[j1]
                j0 = j1
                if j0 == 0:
                    break
        total = -v[0]
        self._h_cache[crates_mask] = total
        return total

    def to_ascii(
        self,
        crates_mask: Optional[int] = None,
        player: Optional[int] = None,
    ) -> str:
        crates = self.crates_mask if crates_mask is None else crates_mask
        hero = self.player if player is None else player
        rows: List[str] = []
        for y in range(self.grid_height):
            row = []
            for x in range(self.grid_width):
                p = self.idx(x, y)
                bit = 1 << p
                if self.walls_mask & bit:
                    row.append("#")
                elif self.pits_mask & bit:
                    row.append("x")
                elif crates & bit:
                    row.append("*" if self.goals_mask & bit else "$")
                elif p == hero:
                    row.append("+" if self.goals_mask & bit else "@")
                elif self.goals_mask & bit:
                    row.append(".")
                else:
                    row.append(" ")
            rows.append("".join(row))
        return "\n".join(rows)

    def walk_distances(self, start: int, crates_mask: int) -> List[int]:
        free = self.floor_mask & ~crates_mask
        dist = [INF] * self.size
        if not ((free >> start) & 1):
            return dist
        dist[start] = 0
        q = deque([start])
        while q:
            p = q.popleft()
            nd = dist[p] + 1
            for nb in self.neighbors[p]:
                if nb >= 0 and ((free >> nb) & 1) and dist[nb] == INF:
                    dist[nb] = nd
                    q.append(nb)
        return dist

    def walk_distances_to(
        self,
        start: int,
        crates_mask: int,
        targets_mask: int,
    ) -> Dict[int, int]:
        """Distances from ``start`` to the requested cells (bitboard BFS)."""
        free = self.floor_mask & ~crates_mask
        out: Dict[int, int] = {}
        if not ((free >> start) & 1):
            return out
        remaining = targets_mask & free
        if not remaining:
            return out
        seen = 1 << start
        frontier = seen
        dist = 0
        w = self.grid_width
        while frontier and remaining:
            hit = frontier & remaining
            while hit:
                lsb = hit & -hit
                out[lsb.bit_length() - 1] = dist
                hit ^= lsb
            remaining &= ~frontier
            if not remaining:
                break
            nb = ((frontier << 1) | (frontier >> 1) | (frontier << w) | (frontier >> w))
            nb &= free & ~seen
            seen |= nb
            frontier = nb
            dist += 1
        return out

    def shortest_walk(
        self,
        start: int,
        target: int,
        crates_mask: int,
    ) -> List[int]:
        if start == target:
            return []
        free = self.floor_mask & ~crates_mask
        if not ((free >> target) & 1):
            raise ValueError("walk target is blocked or occupied")
        prev: Dict[int, Tuple[int, int]] = {start: (-1, -1)}
        q = deque([start])
        while q:
            p = q.popleft()
            if p == target:
                break
            for d, nb in enumerate(self.neighbors[p]):
                if nb < 0 or not ((free >> nb) & 1) or nb in prev:
                    continue
                prev[nb] = (p, d)
                if nb == target:
                    q.clear()
                    break
                q.append(nb)
        if target not in prev:
            raise ValueError("walk target is not reachable")
        dirs: List[int] = []
        cur = target
        while cur != start:
            par, d = prev[cur]
            dirs.append(d)
            cur = par
        dirs.reverse()
        return dirs

    def reconstruct_moves(
        self,
        start_player: int,
        start_crates: int,
        pushes: Sequence[Tuple[int, int]],
    ) -> str:
        """Turn a push-only solution into a full U/R/D/L move string."""
        player = start_player
        crates = start_crates
        out: List[str] = []
        for crate_pos, d in pushes:
            behind = self.neighbors[crate_pos][OPPOSITE[d]]
            dest = self.neighbors[crate_pos][d]
            if behind < 0 or dest < 0:
                raise ValueError("invalid push in solution")
            if crates & (1 << dest):
                raise ValueError("push destination occupied")
            walk = self.shortest_walk(player, behind, crates)
            out.extend(MOVE_CHARS[x] for x in walk)
            out.append(MOVE_CHARS[d])
            crates = (crates & ~(1 << crate_pos)) | (1 << dest)
            player = crate_pos
        if crates != self.goals_mask:
            raise ValueError("push sequence does not solve the board")
        return "".join(out)

    def verify_moves(self, moves: str) -> bool:
        """Replay a full U/R/D/L solution; True iff all crates end on goals."""
        crates = self.crates_mask
        player = self.player
        for ch in moves:
            d = MOVE_CHARS.find(ch)
            if d < 0:
                return False
            nxt = self.neighbors[player][d]
            if nxt < 0:
                return False
            if crates & (1 << nxt):
                dest = self.neighbors[nxt][d]
                if dest < 0 or (crates & (1 << dest)):
                    return False
                crates = (crates & ~(1 << nxt)) | (1 << dest)
            player = nxt
        return crates == self.goals_mask


def solve(board: Board, max_states: int = 50000) -> Optional[SolveResult]:
    """Find a push-minimal solution with push-space A* and reconstruct moves."""
    goals = board.goals_mask
    start_crates = board.crates_mask
    if start_crates == goals:
        return SolveResult("", 0, [], 0, 0, 0, True)
    if start_crates & (board.dead_corner_mask | board.push_dead_mask):
        return None

    start_reach = board.reachable(board.player, start_crates)
    if not start_reach:
        return None
    start_canon = (start_reach & -start_reach).bit_length() - 1
    start_key = (start_crates, start_canon)

    h0 = board.heuristic(start_crates)
    heap: List[Tuple[int, int, int, Tuple[int, int]]] = [(h0, 0, 0, start_key)]
    counter = 1
    best_g: Dict[Tuple[int, int], int] = {start_key: 0}
    parent: Dict[Tuple[int, int], Tuple[Tuple[int, int], int, int]] = {}
    expanded = 0
    neighbors = board.neighbors
    dead_mask = board.dead_corner_mask | board.push_dead_mask

    while heap:
        f, g, _, key = heapq.heappop(heap)
        if best_g.get(key) != g:
            continue
        crates, canon = key
        if crates == goals:
            pushes: List[Tuple[int, int]] = []
            cur_key = key
            while cur_key in parent:
                prev_key, crate_pos, d = parent[cur_key]
                pushes.append((crate_pos, d))
                cur_key = prev_key
            pushes.reverse()
            try:
                moves = board.reconstruct_moves(board.player, start_crates, pushes)
            except ValueError:
                return None
            push_dirs = [d for _, d in pushes]
            turns = sum(1 for a, b in zip(push_dirs, push_dirs[1:]) if a != b)
            return SolveResult(
                moves=moves,
                pushes=len(pushes),
                push_dirs=push_dirs,
                states_expanded=expanded,
                initial_goal_distance=h0,
                turns=turns,
                optimal_search_completed=True,
            )
        expanded += 1
        if expanded > max_states:
            return None
        reach = board.reachable(canon, crates)
        bits = crates
        while bits:
            lsb = bits & -bits
            crate_pos = lsb.bit_length() - 1
            bits ^= lsb
            nb = neighbors[crate_pos]
            for d in range(4):
                dest = nb[d]
                if dest < 0:
                    continue
                dest_bit = 1 << dest
                if crates & dest_bit:
                    continue
                if dead_mask & dest_bit:
                    continue
                behind = nb[OPPOSITE[d]]
                if behind < 0 or not ((reach >> behind) & 1):
                    continue
                new_crates = (crates ^ lsb) | dest_bit
                new_reach = board.reachable(crate_pos, new_crates)
                if not new_reach:
                    continue
                new_canon = (new_reach & -new_reach).bit_length() - 1
                new_key = (new_crates, new_canon)
                ng = g + 1
                if ng >= best_g.get(new_key, INF):
                    continue
                best_g[new_key] = ng
                parent[new_key] = (key, crate_pos, d)
                heapq.heappush(
                    heap,
                    (ng + board.heuristic(new_crates), ng, counter, new_key),
                )
                counter += 1
    return None


def solve_moves(board: Board, max_states: int = 200000) -> Optional[SolveResult]:
    """Find a move-minimal solution (minimum total player moves).

    A state remembers the crate mask and the player's exact cell right after
    the previous push.  Each transition walks the shortest path to a pushing
    position and makes one push, so the edge cost is ``walk + 1``.  The A*
    heuristic is the push-only lower bound from ``board.heuristic`` (each push
    is at least one move, so it stays admissible for total moves).
    """
    goals = board.goals_mask
    start_crates = board.crates_mask
    if start_crates == goals:
        return SolveResult("", 0, [], 0, 0, 0, True)
    if start_crates & (board.push_dead_mask | board.dead_corner_mask):
        return None

    start_key = (start_crates, board.player)
    h0 = board.heuristic(start_crates)
    heap: List[Tuple[int, int, int, Tuple[int, int]]] = [(h0, 0, 0, start_key)]
    counter = 1
    best_g: Dict[Tuple[int, int], int] = {start_key: 0}
    parent: Dict[Tuple[int, int], Tuple[Tuple[int, int], int, int]] = {}
    expanded = 0
    neighbors = board.neighbors
    dead_mask = board.dead_corner_mask | board.push_dead_mask

    while heap:
        f, g, _, key = heapq.heappop(heap)
        if best_g.get(key) != g:
            continue
        crates, player = key
        if crates == goals:
            pushes: List[Tuple[int, int]] = []
            cur_key = key
            while cur_key in parent:
                prev_key, crate_pos, d = parent[cur_key]
                pushes.append((crate_pos, d))
                cur_key = prev_key
            pushes.reverse()
            try:
                moves = board.reconstruct_moves(board.player, start_crates, pushes)
            except ValueError:
                return None
            push_dirs = [d for _, d in pushes]
            turns = sum(1 for a, b in zip(push_dirs, push_dirs[1:]) if a != b)
            return SolveResult(
                moves=moves,
                pushes=len(pushes),
                push_dirs=push_dirs,
                states_expanded=expanded,
                initial_goal_distance=h0,
                turns=turns,
                optimal_search_completed=True,
            )
        expanded += 1
        if expanded > max_states:
            return None
        # collect all legal pushes and only measure walking distances to the
        # cells the player must stand on (bitboard BFS is much cheaper than a
        # full per-cell distance table)
        moves: List[Tuple[int, int, int, int, int]] = []
        targets = 0
        bits = crates
        while bits:
            lsb = bits & -bits
            crate_pos = lsb.bit_length() - 1
            bits ^= lsb
            nb = neighbors[crate_pos]
            for d in range(4):
                dest = nb[d]
                if dest < 0:
                    continue
                dest_bit = 1 << dest
                if crates & dest_bit:
                    continue
                if dead_mask & dest_bit:
                    continue
                behind = nb[OPPOSITE[d]]
                if behind < 0:
                    continue
                moves.append((lsb, crate_pos, d, dest_bit, behind))
                targets |= 1 << behind
        if not moves:
            continue
        dist = board.walk_distances_to(player, crates, targets)
        for lsb, crate_pos, d, dest_bit, behind in moves:
            wd = dist.get(behind)
            if wd is None:
                continue
            new_crates = (crates ^ lsb) | dest_bit
            # after the push the player stands where the crate was
            new_key = (new_crates, crate_pos)
            ng = g + wd + 1
            if ng >= best_g.get(new_key, INF):
                continue
            best_g[new_key] = ng
            parent[new_key] = (key, crate_pos, d)
            heapq.heappush(
                heap,
                (ng + board.heuristic(new_crates), ng, counter, new_key),
            )
            counter += 1
    return None


# ---------------------------------------------------------------------------
# Layout and goal helpers


def _mask_cells(mask: int) -> List[int]:
    cells = []
    while mask:
        lsb = mask & -mask
        cells.append(lsb.bit_length() - 1)
        mask ^= lsb
    return cells


def _connected_floor(floor_mask: int, grid_width: int, grid_height: int) -> bool:
    if floor_mask == 0:
        return False
    first = (floor_mask & -floor_mask).bit_length() - 1
    seen = 1 << first
    frontier = seen
    while frontier:
        nb = (
            (frontier << 1)
            | (frontier >> 1)
            | (frontier << grid_width)
            | (frontier >> grid_width)
        )
        nb &= floor_mask & ~seen
        if not nb:
            break
        seen |= nb
        frontier = nb
    return seen == floor_mask


SHAPES = ("rect", "l", "t", "plus", "octagon")


def _shape_removed(shape: str, width: int, height: int) -> set:
    """Interior cells (x, y in 1..width / 1..height) walled off by an irregular room shape."""
    if shape in (None, "rect"):
        return set()
    removed = set()
    if shape == "l":
        cw = max(1, round(width * 0.45))
        ch = max(1, round(height * 0.45))
        for y in range(1, ch + 1):
            for x in range(width - cw + 1, width + 1):
                removed.add((x, y))
    elif shape == "t":
        cw = max(1, round(width * 0.28))
        ch = max(1, round(height * 0.35))
        for y in range(1, ch + 1):
            for x in list(range(1, cw + 1)) + list(range(width - cw + 1, width + 1)):
                removed.add((x, y))
    elif shape == "plus":
        cw = max(1, round(width * 0.3))
        ch = max(1, round(height * 0.3))
        for y in range(1, height + 1):
            for x in range(1, width + 1):
                if (x <= cw or x > width - cw) and (y <= ch or y > height - ch):
                    removed.add((x, y))
    elif shape == "octagon":
        cut = max(2, round(min(width, height) * 0.4))
        for y in range(1, height + 1):
            for x in range(1, width + 1):
                ax = min(x - 1, width - x)
                ay = min(y - 1, height - y)
                if ax + ay < cut:
                    removed.add((x, y))
    else:
        raise ValueError(f"unknown shape {shape!r}; expected one of {SHAPES}")
    return removed


def _make_layout(
    rng: random.Random,
    width: int,
    height: int,
    obstacle_ratio: Optional[float],
    pits_enabled: bool,
    min_floor_cells: int,
    shape: str = "rect",
) -> Optional[Tuple[int, int, int]]:
    """Return (walls_mask, pits_mask, floor_mask) for a connected playfield."""
    W = width + 2
    H = height + 2
    border = 0
    for x in range(W):
        border |= 1 << (x)
        border |= 1 << ((H - 1) * W + x)
    for y in range(H):
        border |= 1 << (y * W)
        border |= 1 << (y * W + W - 1)

    removed = _shape_removed(shape, width, height)
    interior = [
        (x, y)
        for y in range(1, height + 1)
        for x in range(1, width + 1)
        if (x, y) not in removed
    ]
    allowed = set(interior)
    usable = len(interior)
    if usable < min_floor_cells:
        return None
    shape_walls = 0
    for x, y in removed:
        shape_walls |= 1 << (y * W + x)
    ratio = obstacle_ratio if obstacle_ratio is not None else rng.uniform(0.10, 0.16)
    target_obstacles = max(1 if usable >= 20 else 0, round(usable * ratio))
    target_obstacles = min(target_obstacles, max(0, usable - min_floor_cells))
    if target_obstacles <= 0:
        walls_mask = border | shape_walls
        floor_mask = ((1 << (W * H)) - 1) & ~walls_mask
        return walls_mask, 0, floor_mask

    for _ in range(80):
        obstacle_cells = set()
        shapes = [
            ("single", 3),
            ("domino", 3),
            ("triomino", 2 if usable >= 60 else 1),
            ("square", 1 if usable >= 100 else 0),
        ]
        shape_names = [s for s, w in shapes for _ in range(w)]
        tries = 0
        while len(obstacle_cells) < target_obstacles and tries < target_obstacles * 12 + 30:
            tries += 1
            shape = rng.choice(shape_names)
            if shape == "single":
                cells = [(rng.randint(1, width), rng.randint(1, height))]
            elif shape == "domino":
                x = rng.randint(1, width)
                y = rng.randint(1, height)
                if rng.random() < 0.5:
                    cells = [(x, y), (x + 1, y)]
                else:
                    cells = [(x, y), (x, y + 1)]
            elif shape == "triomino":
                x = rng.randint(1, width)
                y = rng.randint(1, height)
                if rng.random() < 0.5:
                    cells = [(x + i, y) for i in range(3)]
                else:
                    cells = [(x, y + i) for i in range(3)]
            else:  # 2x2 square
                x = rng.randint(1, max(1, width - 1))
                y = rng.randint(1, max(1, height - 1))
                cells = [(x, y), (x + 1, y), (x, y + 1), (x + 1, y + 1)]
            if any(not (1 <= cx <= width and 1 <= cy <= height) for cx, cy in cells):
                continue
            if any((cx, cy) not in allowed for cx, cy in cells):
                continue
            if any((cx, cy) in obstacle_cells for cx, cy in cells):
                continue
            if len(obstacle_cells) + len(cells) > target_obstacles + 2:
                continue
            obstacle_cells.update(cells)

        if len(obstacle_cells) < max(1, target_obstacles // 2):
            continue
        walls_mask = border | shape_walls
        pit_candidates: List[int] = []
        for x, y in sorted(obstacle_cells):
            p = y * W + x
            walls_mask |= 1 << p
            pit_candidates.append(p)

        pits_mask = 0
        if pits_enabled and len(pit_candidates) >= 2:
            pit_count = max(1, len(pit_candidates) // 4)
            pit_count = min(pit_count, len(pit_candidates) - 1)
            for p in rng.sample(pit_candidates, pit_count):
                pits_mask |= 1 << p
                walls_mask &= ~(1 << p)

        floor_mask = ((1 << (W * H)) - 1) & ~(walls_mask | pits_mask)
        if floor_mask.bit_count() < min_floor_cells:
            continue
        if not _connected_floor(floor_mask, W, H):
            continue
        return walls_mask, pits_mask, floor_mask
    return None


def _choose_goals(
    rng: random.Random,
    width: int,
    height: int,
    floor_mask: int,
    count: int,
) -> Optional[int]:
    cells = _mask_cells(floor_mask)
    if count <= 0 or len(cells) < count:
        return None
    W = width + 2
    coords = {p: (p % W, p // W) for p in cells}
    chosen = [rng.choice(cells)]
    chosen_set = set(chosen)
    while len(chosen) < count:
        best_score = -1
        best_cells: List[int] = []
        for p in cells:
            if p in chosen_set:
                continue
            x, y = coords[p]
            md = INF
            for g in chosen:
                gx, gy = coords[g]
                d = (x - gx) * (x - gx) + (y - gy) * (y - gy)
                if d < md:
                    md = d
            # tiny random tie-breaker to vary layouts between seeds
            tie = rng.random() * 0.001
            score = md + tie
            if score > best_score:
                best_score = score
                best_cells = [p]
            elif score == best_score:
                best_cells.append(p)
        pick = rng.choice(best_cells)
        chosen.append(pick)
        chosen_set.add(pick)
    mask = 0
    for p in chosen:
        mask |= 1 << p
    return mask


def _reverse_scramble(
    rng: random.Random,
    board: Board,
    target_pulls: int,
) -> Optional[Tuple[int, int, List[Tuple[int, int, int, int, List[int]]]]]:
    """Reverse-play from the solved state, pulling crates off their goals.

    Returns ``(crates_mask, player, ops)`` where each op records a reverse
    pull as ``(crate_before, direction, crate_after, player_after, walk)``;
    ``walk`` is the reverse walk from the previous player cell to the cell in
    front of the crate.  Reversing ``ops`` yields a complete forward solution.
    """
    crates = board.goals_mask
    floor = board.floor_mask & ~crates
    if not floor:
        return None
    player = rng.choice(_mask_cells(floor))
    last_pull: Optional[Tuple[int, int]] = None
    ops: List[Tuple[int, int, int, int, List[int]]] = []

    for _ in range(target_pulls):
        reach = board.reachable(player, crates)
        distances = board.walk_distances(player, crates)
        options: List[Tuple[float, int, int, int, int]] = []
        crates_on_goals = crates & board.goals_mask
        bits = crates
        while bits:
            lsb = bits & -bits
            cpos = lsb.bit_length() - 1
            bits ^= lsb
            on_goal = bool(board.goals_mask & lsb)
            nb = board.neighbors[cpos]
            for d in range(4):
                p = nb[d]  # player stands here before the reverse pull
                if p < 0:
                    continue
                n = board.neighbors[p][d]  # player moves here while pulling
                if n < 0:
                    continue
                if crates & ((1 << p) | (1 << n)):
                    continue
                if not ((reach >> p) & 1):
                    continue
                if last_pull is not None and cpos == last_pull[1] and p == last_pull[0]:
                    continue
                # Weight: clear crates currently on goals, avoid putting a
                # crate back onto a goal, gently push crates away from goals,
                # and prefer pulls that do not require a long detour by the
                # player (otherwise proof solutions become mostly walking).
                w = 1.0
                if crates_on_goals and not on_goal:
                    w *= 0.18
                if on_goal and not (board.goals_mask & (1 << p)):
                    w *= 6.0
                if board.goals_mask & (1 << p):
                    w *= 0.12
                before = board.goal_dist[cpos]
                after = board.goal_dist[p]
                w *= 1.0 + 0.35 * max(0, after - before) + 0.15 * (after - before)
                w /= 1.0 + 0.16 * distances[p]
                w = max(w, 0.01)
                options.append((w, cpos, d, p, n))
        if not options:
            break
        weights = [o[0] for o in options]
        _, cpos, d, p, n = rng.choices(options, weights=weights, k=1)[0]
        walk = board.shortest_walk(player, p, crates)
        ops.append((cpos, d, p, n, walk))
        crates = (crates & ~(1 << cpos)) | (1 << p)
        player = n
        last_pull = (cpos, p)

    if crates & board.goals_mask:
        return None
    if crates == board.goals_mask:
        return None
    if crates & (1 << player):
        return None
    return crates, player, ops


def _reverse_proof_solution(
    board: Board,
    ops: Sequence[Tuple[int, int, int, int, List[int]]],
    search_cap: int,
) -> Optional[SolveResult]:
    """Reverse reverse-play ops into a complete, verified forward solution."""
    if not ops:
        return None
    crates = board.crates_mask
    player = board.player
    neighbors = board.neighbors
    moves: List[str] = []
    push_dirs: List[int] = []

    for cpos, d, p, n, walk in reversed(ops):
        if player != n:
            return None
        if not (crates & (1 << p)) or (crates & (1 << cpos)):
            return None
        push_dir = OPPOSITE[d]
        if neighbors[n][push_dir] != p or neighbors[p][push_dir] != cpos:
            return None
        moves.append(MOVE_CHARS[push_dir])
        push_dirs.append(push_dir)
        crates = (crates & ~(1 << p)) | (1 << cpos)
        player = p
        for reverse_dir in reversed(walk):
            step = OPPOSITE[reverse_dir]
            nxt = neighbors[player][step]
            if nxt < 0 or (crates & (1 << nxt)):
                return None
            player = nxt
            moves.append(MOVE_CHARS[step])

    if crates != board.goals_mask:
        return None
    turns = sum(1 for a, b in zip(push_dirs, push_dirs[1:]) if a != b)
    return SolveResult(
        moves="".join(moves),
        pushes=len(ops),
        push_dirs=push_dirs,
        states_expanded=search_cap,
        initial_goal_distance=board.heuristic(board.crates_mask),
        turns=turns,
        optimal_search_completed=False,
    )


def _interest_score(board: Board, result: SolveResult, crates_count: int) -> float:
    turns = result.turns
    expanded = min(result.states_expanded, 20000)
    # Cap the move-count contribution: long proof walks should not make a
    # solution look better than a genuinely more pushed/turn-heavy puzzle.
    return (
        4.0 * result.pushes
        + 2.0 * turns
        + 0.15 * min(result.moves_count, 150)
        + 0.01 * expanded
        + 3.0 * crates_count
        + 0.1 * board.goals_mask.bit_count()
        + 0.02 * max(0, result.initial_goal_distance)
    )


@dataclass
class GenerationStats:
    attempts: int = 0
    layouts_built: int = 0
    scrambles_built: int = 0
    solved_verified: int = 0
    proof_fallbacks: int = 0
    rejected_thresholds: int = 0
    accepted: int = 0


def generate_puzzle(
    width: int = 12,
    height: int = 12,
    crates: Optional[int] = None,
    seed: int = 1,
    attempts: int = 24,
    obstacle_ratio: Optional[float] = None,
    pits: bool = True,
    max_states: int = 1500,
    min_pushes: Optional[int] = None,
    min_moves: Optional[int] = None,
    max_moves: Optional[int] = None,
    min_turns: int = 2,
    min_states: int = 20,
    shape: str = "rect",
    min_push_dirs: int = 0,
    min_detour: int = 0,
    pull_scale: float = 1.0,
    objective: str = "moves",
    move_max_states: Optional[int] = None,
    require_push_minimal: bool = False,
    require_optimal: bool = False,
    verbose: bool = False,
) -> Puzzle:
    """Generate one verified puzzle, selecting the best of ``attempts``.

    ``objective="moves"`` (default) solves the chosen puzzle with an exact
    move-optimal A* search (bounded by ``move_max_states``); a verified push-
    minimal solution is computed alongside so ``min_pushes`` is known.
    ``objective="pushes"`` keeps the old fast push-only solution.
    """
    if width < 4 or height < 4:
        raise ValueError("board playfield must be at least 4x4")
    if shape not in SHAPES:
        raise ValueError(f"unknown shape {shape!r}; expected one of {SHAPES}")
    if objective not in ("moves", "pushes"):
        raise ValueError(f"unknown objective {objective!r}; expected 'moves' or 'pushes'")
    move_cap = move_max_states if move_max_states is not None else max(20000, max_states)
    area = width * height
    if crates is None:
        crates = max(3, min(6, round(area / 28)))
    if crates < 1 or crates > (width * height) // 2:
        raise ValueError("invalid crate count for this board size")
    if min_pushes is None:
        min_pushes = max(6, crates + 4)
    if min_moves is None:
        min_moves = max(12, crates * 3)

    rng = random.Random(seed)
    stats = GenerationStats()
    best: Optional[Puzzle] = None
    total_start = time.time()

    for attempt in range(attempts):
        stats.attempts += 1
        layout = _make_layout(
            rng,
            width,
            height,
            obstacle_ratio,
            pits,
            min_floor_cells=max(16, crates * 4 + 4),
            shape=shape,
        )
        if layout is None:
            continue
        walls_mask, pits_mask, floor_mask = layout
        stats.layouts_built += 1

        goals_mask = _choose_goals(rng, width, height, floor_mask, crates)
        if goals_mask is None:
            continue
        # temporary board with solved state to build neighbor/goal-distance tables
        dummy_player = (floor_mask & -floor_mask).bit_length() - 1
        base = Board(
            width,
            height,
            walls_mask,
            pits_mask,
            goals_mask,
            goals_mask,
            dummy_player,
        )
        pull_target = max(
            1,
            int((crates * rng.randint(3, 6) + rng.randint(4, 12)) * pull_scale),
        )
        scrambled = _reverse_scramble(rng, base, pull_target)
        if scrambled is None:
            continue
        crates_mask, player, reverse_ops = scrambled
        stats.scrambles_built += 1
        if crates_mask & goals_mask:
            continue

        board = Board(
            width,
            height,
            walls_mask,
            pits_mask,
            goals_mask,
            crates_mask,
            player,
        )
        push_result = solve(board, max_states=max_states)
        min_push_count: Optional[int] = None
        if push_result is not None:
            min_push_count = push_result.pushes
            stats.solved_verified += 1
        else:
            # Large boards can exhaust the bounded optimal search.  Reverse
            # play still gives a constructive, replayable forward solution;
            # verify it and use its metrics instead of rejecting the board.
            proof = _reverse_proof_solution(board, reverse_ops, max_states)
            if proof is None:
                continue
            stats.proof_fallbacks += 1
            push_result = proof

        detour = push_result.pushes - push_result.initial_goal_distance
        if (
            push_result.pushes < min_pushes
            or detour < min_detour
            or push_result.moves_count < min_moves
            or (objective == "pushes" and max_moves is not None
                and push_result.moves_count > max_moves)
            or push_result.turns < min_turns
            or push_result.states_expanded < min_states
            or len(set(push_result.push_dirs)) < min_push_dirs
            or (require_optimal and objective == "pushes"
                and not push_result.optimal_search_completed)
        ):
            stats.rejected_thresholds += 1
            continue

        if objective == "pushes":
            result = push_result
            moves_optimal = push_result.optimal_search_completed
            if require_optimal and not moves_optimal:
                stats.rejected_thresholds += 1
                continue
        else:
            move_result = solve_moves(board, max_states=move_cap)
            if move_result is None:
                if require_optimal:
                    stats.rejected_thresholds += 1
                    continue
                result = push_result
                moves_optimal = False
            else:
                result = move_result
                moves_optimal = True
            if (
                result.moves_count < min_moves
                or (max_moves is not None and result.moves_count > max_moves)
                or (require_push_minimal and min_push_count is not None
                    and result.pushes != min_push_count)
                or (require_push_minimal and min_push_count is None)
            ):
                stats.rejected_thresholds += 1
                continue
        if min_push_count is None:
            stats.solved_verified += 1
        score = _interest_score(board, push_result, crates)
        stats.accepted += 1
        if best is None or score > best.score:
            best = Puzzle(
                width=width,
                height=height,
                walls_mask=walls_mask,
                pits_mask=pits_mask,
                goals_mask=goals_mask,
                crates_mask=crates_mask,
                player=player,
                ascii=board.to_ascii(),
                solution=result,
                crates_count=crates,
                obstacles_count=(walls_mask & ~border_mask(width, height)).bit_count()
                + pits_mask.bit_count(),
                walls_count=(walls_mask & ~border_mask(width, height)).bit_count(),
                pits_count=pits_mask.bit_count(),
                seed=seed,
                score=score,
                shape=shape,
                moves_optimal=moves_optimal,
                min_pushes=min_push_count,
                detour=detour,
            )
        if verbose and best is not None:
            print(
                f"attempt {attempt + 1}: pushes={result.pushes} moves={result.moves_count} "
                f"states={result.states_expanded} turns={result.turns} "
                f"optimal={result.optimal_search_completed} score={score:.2f}",
                file=sys.stderr,
            )
        # enough candidates mostly vary; stop early only after a clearly
        # interesting board has been found and many attempts are not needed
        if best is not None and stats.accepted >= 4 and result.pushes >= min_pushes + 3:
            break

    if best is None:
        raise RuntimeError(
            f"no puzzle passed filters after {stats.attempts} attempts "
            f"(layouts={stats.layouts_built}, scrambles={stats.scrambles_built}, "
            f"verified={stats.solved_verified}, proof={stats.proof_fallbacks}, "
            f"rejected={stats.rejected_thresholds})"
        )
    if verbose:
        print(
            f"accepted {stats.accepted} candidates in {stats.attempts} attempts "
            f"(proof fallbacks={stats.proof_fallbacks}); elapsed {time.time() - total_start:.2f}s",
            file=sys.stderr,
        )
    return best


def border_mask(width: int, height: int) -> int:
    W = width + 2
    H = height + 2
    mask = 0
    for x in range(W):
        mask |= 1 << x
        mask |= 1 << ((H - 1) * W + x)
    for y in range(H):
        mask |= 1 << (y * W)
        mask |= 1 << (y * W + W - 1)
    return mask


def parse_board(text: str) -> Board:
    """Parse a bordered XSB-style board (also accepts x/./#/$/@/*/+)."""
    rows = [line for line in text.splitlines() if line.strip("\r\n") != ""]
    if not rows:
        raise ValueError("empty board")
    grid_w = max(len(row) for row in rows)
    rows = [row.ljust(grid_w) for row in rows]
    if grid_w < 3 or len(rows) < 3:
        raise ValueError("board is too small")
    width = grid_w - 2
    height = len(rows) - 2
    W = grid_w
    walls = 0
    pits = 0
    goals = 0
    crates = 0
    player = -1
    for y, row in enumerate(rows):
        for x, ch in enumerate(row):
            p = y * W + x
            bit = 1 << p
            if ch == "#":
                walls |= bit
            elif ch in "xX":
                pits |= bit
            elif ch in ".+*":
                goals |= bit
            if ch in "$*":
                crates |= bit
            if ch in "@+":
                if player >= 0:
                    raise ValueError("multiple players")
                player = p
            if ch not in "# xX.$*@+":
                raise ValueError(f"unknown character {ch!r}")
    # close the board with a wall border if the input omitted one
    W = grid_w
    H = len(rows)
    working = Board(width, height, walls, pits, goals, crates, player if player >= 0 else 0)
    return working


def format_human(puzzle: Puzzle) -> str:
    lines = [
        f"Sokoban {puzzle.width}x{puzzle.height} (shape={puzzle.shape}, seed={puzzle.seed})",
        f"crates={puzzle.crates_count} walls={puzzle.walls_count} pits={puzzle.pits_count} "
        f"pushes={puzzle.solution.pushes}"
        + (f" (min {puzzle.min_pushes})" if puzzle.min_pushes is not None else "")
        + f" moves={puzzle.solution.moves_count} "
        f"moves_optimal={puzzle.moves_optimal} detour={puzzle.detour} "
        f"turns={puzzle.solution.turns} states={puzzle.solution.states_expanded} "
        f"score={puzzle.score:.2f}",
        puzzle.ascii,
        f"solution: {puzzle.solution.moves}",
    ]
    return "\n".join(lines)


def main(argv: Optional[Sequence[str]] = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--width", type=int, default=12, help="inner playfield width (default 12)")
    ap.add_argument("--height", type=int, default=12, help="inner playfield height (default 12)")
    ap.add_argument("--crates", type=int, default=None, help="number of crates (default scales with area)")
    ap.add_argument("--seed", type=int, default=1)
    ap.add_argument("--attempts", type=int, default=24)
    ap.add_argument("--obstacle-ratio", type=float, default=None, help="fraction of interior cells used as obstacles")
    ap.add_argument("--no-pits", action="store_true", help="use walls only")
    ap.add_argument("--max-states", type=int, default=1500)
    ap.add_argument("--min-pushes", type=int, default=None)
    ap.add_argument("--min-moves", type=int, default=None)
    ap.add_argument("--max-moves", type=int, default=None, help="reject solutions longer than this")
    ap.add_argument("--min-turns", type=int, default=2)
    ap.add_argument("--min-states", type=int, default=20)
    ap.add_argument("--shape", choices=SHAPES, default="rect", help="room shape (default rect)")
    ap.add_argument("--min-push-dirs", type=int, default=0, help="minimum distinct push directions")
    ap.add_argument("--min-detour", type=int, default=0, help="minimum pushes above the push-distance lower bound")
    ap.add_argument("--pull-scale", type=float, default=1.0, help="reverse-scramble length multiplier (default 1.0)")
    ap.add_argument("--objective", choices=("moves", "pushes"), default="moves",
                    help="optimize total moves (default) or pushes only")
    ap.add_argument("--move-max-states", type=int, default=None,
                    help="search budget for the move-optimal solver (default max(20000, --max-states))")
    ap.add_argument("--require-push-minimal", action="store_true",
                    help="reject solutions whose push count exceeds the push-minimal count")
    ap.add_argument("--require-optimal", action="store_true", help="reject non-minimal proof fallback solutions")
    ap.add_argument("--json", action="store_true", help="print JSON metadata instead of human description")
    ap.add_argument("--out", type=str, default=None, help="write puzzle ASCII to this file")
    ap.add_argument("--verbose", action="store_true")
    args = ap.parse_args(argv)

    try:
        puzzle = generate_puzzle(
            width=args.width,
            height=args.height,
            crates=args.crates,
            seed=args.seed,
            attempts=args.attempts,
            obstacle_ratio=args.obstacle_ratio,
            pits=not args.no_pits,
            max_states=args.max_states,
            min_pushes=args.min_pushes,
            min_moves=args.min_moves,
            max_moves=args.max_moves,
            min_turns=args.min_turns,
            min_states=args.min_states,
            shape=args.shape,
            min_push_dirs=args.min_push_dirs,
            min_detour=args.min_detour,
            pull_scale=args.pull_scale,
            objective=args.objective,
            move_max_states=args.move_max_states,
            require_push_minimal=args.require_push_minimal,
            require_optimal=args.require_optimal,
            verbose=args.verbose,
        )
    except Exception as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1

    if args.out:
        with open(args.out, "w", encoding="utf-8") as fh:
            fh.write(puzzle.ascii)
            fh.write("\n")
    if args.json:
        print(json.dumps(puzzle.to_dict(), indent=2))
    else:
        print(format_human(puzzle))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
