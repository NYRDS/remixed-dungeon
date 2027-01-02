#!/usr/bin/env python3
"""
Live test for the ported Sokoban generator + Lua facade (bd Sokoban).

Exercises the real headless game server:
  - scripts/lib/sokoban.lua -> SokobanFacade.generate across shapes, with
    result JSON + move replay verification
  - SokobanFacade.solve on the curated 8x7 seed486 sample (move-optimal 57,
    push-minimal 24, detour 14)
  - actual Sokoban room generation in a dungeon level (Room.SPECIALS=[SOKOBAN]),
    reconstructing the placed board and solving it through the facade

Usage:
    python3 test_sokoban_generator.py [--server ...] [--no-server]
"""

import argparse
import json
import os
import sys
import time
from typing import Dict, Any, Tuple

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from game_client import GameClient
from test_server import ServerManager

DX = [0, 1, 0, -1]
DY = [-1, 0, 1, 0]
DIRS = {"U": 0, "R": 1, "D": 2, "L": 3}

CURATED_WALLS = "00000000001010000001110010111100011000000000010000000001"
CURATED_GOALS = "10000000000000100000000000000000000000000000000010000010"
CURATED_CRATES = "00000000000000000100001000000000000000000101000000000000"


def parse_mask(s: str) -> int:
    m = 0
    for i, ch in enumerate(s):
        if ch == "1":
            m |= 1 << i
    return m


def mask_str(m: int, cells: int) -> str:
    return "".join("1" if (m >> i) & 1 else "0" for i in range(cells))


def replay(w: int, h: int, walls: str, goals: str, crates_mask: str,
           player: int, solution: str) -> Tuple[bool, str]:
    walls_m = parse_mask(walls)
    goals_m = parse_mask(goals)
    crates = parse_mask(crates_mask)
    pos = int(player)
    for i, ch in enumerate(solution):
        if ch not in DIRS:
            return False, f"bad move char {ch!r} at {i}"
        d = DIRS[ch]
        px, py = pos % w, pos // w
        nx, ny = px + DX[d], py + DY[d]
        if nx < 0 or ny < 0 or nx >= w or ny >= h:
            return False, f"move {i} walks off the board ({ch})"
        ncell = ny * w + nx
        if (walls_m >> ncell) & 1:
            return False, f"move {i} walks into a wall ({ch})"
        bit = 1 << ncell
        if crates & bit:
            bx, by = nx + DX[d], ny + DY[d]
            if bx < 0 or by < 0 or bx >= w or by >= h:
                return False, f"move {i} pushes a crate off the board ({ch})"
            bcell = by * w + bx
            if (walls_m >> bcell) & 1:
                return False, f"move {i} pushes a crate into a wall ({ch})"
            bbit = 1 << bcell
            if crates & bbit:
                return False, f"move {i} pushes a crate into a crate ({ch})"
            crates = (crates & ~bit) | bbit
        pos = ncell
    if crates != goals_m:
        return False, "solution does not put every crate on a goal"
    return True, "ok"


class SokobanTester:
    def __init__(self, host: str = "localhost", port: int = 8080):
        self.client = GameClient(host, port)

    def run_lua(self, code: str) -> str:
        result = self.client.run_lua(code)
        if "error" in result:
            raise RuntimeError(f"run_lua failed: {result['error']}")
        if result.get("success") is False:
            raise RuntimeError(f"run_lua error: {result.get('result')}")
        return result.get("result", "")

    def lua_generate(self, w: int, h: int, start: int, opts: Dict[str, Any]) -> Dict[str, Any]:
        opts_json = json.dumps(opts)
        code = (
            'local RPD = require "scripts/lib/commonClasses" '
            'local json = require "scripts/lib/json" '
            'local sokoban = require "scripts/lib/sokoban" '
            f'local res, err = sokoban.generate({w}, {h}, {start}, json.decode({json.dumps(opts_json)})) '
            'if not res then return "ERR:" .. tostring(err) end '
            'return json.encode(res)'
        )
        raw = self.run_lua(code)
        if raw.startswith("ERR:"):
            raise RuntimeError(raw)
        return json.loads(raw)

    def lua_solve(self, w: int, h: int, walls: str, goals: str, crates: str,
                  player: int, max_states: int = 200000) -> Dict[str, Any]:
        code = (
            'local RPD = require "scripts/lib/commonClasses" '
            'local json = require "scripts/lib/json" '
            'local sokoban = require "scripts/lib/sokoban" '
            f'local res, err = sokoban.solve({w}, {h}, "{walls}", "{goals}", "{crates}", {player}, {max_states}) '
            'if not res then return "ERR:" .. tostring(err) end '
            'return json.encode(res)'
        )
        raw = self.run_lua(code)
        if raw.startswith("ERR:"):
            raise RuntimeError(raw)
        return json.loads(raw)


def test_lua_generate(t: SokobanTester) -> bool:
    opts = {
        "shape": "rect",
        "crates": 4,
        "attempts": 6,
        "minMoves": 12,
        "minPushes": 6,
        "minTurns": 2,
        "minDetour": 0,
        "minStates": 0,
        "pullScale": 1.2,
        "moveMaxStates": 30000,
        "requireOptimal": False,
        "requirePushMinimal": False,
    }
    res = t.lua_generate(8, 7, 0, opts)
    if not res.get("ok"):
        print(f"✗ lua generate failed: {res}")
        return False
    if res.get("shape") != "rect" or res.get("width") != 8 or res.get("height") != 7:
        print(f"✗ unexpected metadata: {res}")
        return False
    solution = res.get("solution", "")
    if len(solution) != res.get("solution_moves"):
        print(f"✗ solution_moves {res.get('solution_moves')} != len({len(solution)})")
        return False
    if res.get("solution_moves", 0) < opts["minMoves"]:
        print(f"✗ solution shorter than filter: {res.get('solution_moves')}")
        return False
    if res.get("pushes", 0) < opts["minPushes"]:
        print(f"✗ pushes below filter: {res.get('pushes')}")
        return False
    if "moves_optimal" not in res:
        print(f"✗ missing moves_optimal metadata: {res}")
        return False
    ok, why = replay(8, 7, res["walls"], res["goals"], res["crates_mask"],
                     res["player"], solution)
    if not ok:
        print(f"✗ generated solution invalid: {why}")
        return False
    print(f"✓ lua generate rect 8x7: moves={res['solution_moves']} pushes={res['pushes']} "
          f"optimal={res.get('moves_optimal')} detour={res.get('detour')} "
          f"states={res.get('states_expanded')}")
    return True


def test_lua_generate_shapes(t: SokobanTester) -> bool:
    cases = [
        ("rect", 0),
        ("l", 0),
        ("t", 48),
        ("plus", 52),
        ("octagon", 52),
    ]
    for shape, start in cases:
        tight = shape != "octagon"
        opts = {
            "shape": shape,
            "crates": 3 if tight else 2,
            "attempts": 8 if tight else 12,
            "minMoves": 8 if tight else 5,
            "minPushes": 4 if tight else 2,
            "minTurns": 1 if tight else 0,
            "minDetour": 0,
            "minStates": 0,
            "pullScale": 1.2,
            "moveMaxStates": 30000,
            "requireOptimal": False,
        }
        try:
            res = t.lua_generate(8, 7, start, opts)
        except Exception as exc:
            print(f"✗ shape {shape}: {exc}")
            return False
        if not res.get("ok") or res.get("shape") != shape:
            print(f"✗ shape {shape}: bad result {res}")
            return False
        ok, why = replay(8, 7, res["walls"], res["goals"], res["crates_mask"],
                         res["player"], res["solution"])
        if not ok:
            print(f"✗ shape {shape}: solution invalid: {why}")
            return False
        print(f"✓ lua generate shape={shape}: moves={res['solution_moves']} pushes={res['pushes']} "
              f"optimal={res.get('moves_optimal')}")
    return True


def test_lua_solve_curated(t: SokobanTester) -> bool:
    res = t.lua_solve(8, 7, CURATED_WALLS, CURATED_GOALS, CURATED_CRATES, 25, 200000)
    if not res.get("ok"):
        print(f"✗ curated solve failed: {res}")
        return False
    checks = [
        ("solution_moves", 57),
        ("pushes", 24),
        ("min_pushes", 24),
        ("detour", 14),
        ("turns", 7),
    ]
    for key, expected in checks:
        if res.get(key) != expected:
            print(f"✗ curated {key}: expected {expected}, got {res.get(key)} -> {res}")
            return False
    if res.get("states_expanded", 0) <= 1000:
        print(f"✗ curated search expanded too few states: {res}")
        return False
    if not res.get("moves_optimal") or not res.get("push_minimal"):
        print(f"✗ curated optimal flags wrong: {res}")
        return False
    ok, why = replay(8, 7, CURATED_WALLS, CURATED_GOALS, CURATED_CRATES, 25,
                     res["solution"])
    if not ok:
        print(f"✗ curated solution invalid: {why}")
        return False
    print(f"✓ lua solve curated 8x7 seed486: moves=57 pushes=24 detour=14 "
          f"states={int(res['states_expanded'])}")
    return True


def test_live_room_generation(t: SokobanTester) -> bool:
    print("  starting a seeded game for live room generation...", flush=True)
    t.client._get("/debug/start_game?class=WARRIOR&difficulty=0&seed=12345")
    deadline = time.time() + 45
    state = {}
    while time.time() < deadline:
        time.sleep(0.4)
        state = t.client.get_game_state()
        if state.get("hero") is not None or state.get("hero"):
            break
    # force the level-1 generator to make the special room a Sokoban board
    t.run_lua(
        'local Room = luajava.bindClass("com.watabou.pixeldungeon.levels.Room") '
        'Room.SPECIALS:clear() '
        'Room.SPECIALS:add(Room.Type.SOKOBAN) '
        'return "ok"'
    )
    resp = t.client.go_to_level("1")
    if isinstance(resp, dict) and resp.get("error"):
        print(f"✗ go_to_level 1 failed: {resp}")
        return False
    board = None
    deadline = time.time() + 30
    while time.time() < deadline:
        time.sleep(0.5)
        raw = t.run_lua(
            'local RPD = require "scripts/lib/commonClasses" '
            'local json = require "scripts/lib/json" '
            'local Dungeon = RPD.Dungeon '
            'local L = Dungeon.level '
            'if L == nil then return "NO_LEVEL" end '
            'local objs = L:getAllLevelObjects() '
            'local walls, goals, bl, bt, bw, bh, entry, reward = nil, nil, 0, 0, 0, 0, -1, -1 '
            'local crates = {} '
            'for i = 0, objs:size() - 1 do '
            '  local o = objs:get(i) '
            '  if o.walls ~= nil and o.goals ~= nil then '
            '    walls = o.walls; goals = o.goals '
            '    bl = o.boardLeft; bt = o.boardTop; bw = o.boardWidth; bh = o.boardHeight '
            '    entry = o.entryPos; reward = o.rewardPos '
            '    crates[#crates + 1] = o:getPos() '
            '  end '
            'end '
            'if walls == nil then return "NO_SOKOBAN" end '
            'return json.encode({walls=walls, goals=goals, boardLeft=bl, boardTop=bt, '
            '  boardWidth=bw, boardHeight=bh, entry=entry, reward=reward, '
            '  levelWidth=L:getWidth(), levelHeight=L:getHeight(), crates=crates})'
        )
        if raw and not raw.startswith("NO_"):
            board = json.loads(raw)
            break
    if board is None:
        print("✗ no Sokoban board appeared on level 1")
        return False

    w, h = int(board["boardWidth"]), int(board["boardHeight"])
    level_w = int(board["levelWidth"])
    bl, bt = int(board["boardLeft"]), int(board["boardTop"])
    entry = int(board["entry"])
    reward = int(board["reward"])
    if len(board["walls"]) != w * h or len(board["goals"]) != w * h:
        print(f"✗ board mask size mismatch: {len(board['walls'])} vs {w}x{h}")
        return False
    crate_mask = 0
    for pos in board["crates"]:
        pos = int(pos)
        lx = pos % level_w - bl
        ly = pos // level_w - bt
        if not (0 <= lx < w and 0 <= ly < h):
            print(f"✗ crate outside board: pos={pos} local=({lx},{ly})")
            return False
        crate_mask |= 1 << (ly * w + lx)
    entry_local = ((entry // level_w - bt) * w
                   + (entry % level_w - bl))
    if not (0 <= entry_local < w * h):
        print(f"✗ bad entry local {entry_local}")
        return False
    crates_str = mask_str(crate_mask, w * h)
    res = t.lua_solve(w, h, board["walls"], board["goals"], crates_str,
                      entry_local, 200000)
    if not res.get("ok"):
        print(f"✗ generated room board unsolvable: {res}")
        return False
    ok, why = replay(w, h, board["walls"], board["goals"], crates_str,
                     entry_local, res["solution"])
    if not ok:
        print(f"✗ generated room solution invalid: {why}")
        return False
    if res.get("solution_moves", 0) < 5:
        print(f"✗ generated room puzzle too trivial: {res.get('solution_moves')}")
        return False
    print(f"✓ live room board {w}x{h} crates={len(board['crates'])} "
          f"moves={int(res['solution_moves'])} pushes={int(res['pushes'])} "
          f"optimal={res.get('moves_optimal')} reward={reward}")
    return True


def run_all_tests(t: SokobanTester) -> Dict[str, bool]:
    results: Dict[str, bool] = {}
    if not t.client.check_server():
        print("✗ Webserver is not accessible")
        return {"server_connection": False}
    print("✓ Webserver is running")
    results["server_connection"] = True

    r = t.client.start_game("WARRIOR")
    if not r.get("success"):
        print(f"✗ failed to start game: {r}")
        return results
    time.sleep(2)

    results["lua_generate_rect"] = test_lua_generate(t)
    results["lua_generate_shapes"] = test_lua_generate_shapes(t)
    results["lua_solve_curated"] = test_lua_solve_curated(t)
    results["live_room_generation"] = test_live_room_generation(t)
    return results


def main():
    parser = argparse.ArgumentParser(description="Live test for the Sokoban generator/lua facade")
    parser.add_argument("--host", default="localhost")
    parser.add_argument("--port", type=int, default=8080)
    parser.add_argument("--no-server", action="store_true")
    args = parser.parse_args()

    print("=" * 60)
    print("SOKOBAN GENERATOR LIVE TEST SUITE")
    print(f"Target: http://{args.host}:{args.port}")
    print("=" * 60)

    tester = SokobanTester(args.host, args.port)
    server = None
    if not args.no_server:
        server = ServerManager(args.host, args.port, "sokoban_generator")
        try:
            if not server.start():
                return 1
            results = run_all_tests(tester)
        finally:
            server.stop()
    else:
        results = run_all_tests(tester)

    print("\n" + "=" * 60)
    print("TEST SUMMARY")
    print("=" * 60)
    passed = sum(1 for v in results.values() if v)
    total = len(results)
    for name, ok in results.items():
        print(f"  {name}: {'✓ PASS' if ok else '✗ FAIL'}")
    if server:
        server.print_log_summary()
    print(f"\nTotal: {passed}/{total} tests passed")
    return 0 if passed == total else 1


if __name__ == "__main__":
    sys.exit(main())
