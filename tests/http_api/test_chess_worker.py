#!/usr/bin/env python3
"""
Worker lua engine (bd 7i0q): RPD.runTask long-task API + the chess AI search
moved off the game thread (scripts/stuff/chess/ai_worker.lua, LuaTaskEngine).

Usage:
    python3 test_chess_worker.py [--port PORT] [--host HOST] [--no-server]

WebServer Endpoints used:
    - /debug/go_to_level?id=chess_level - the live chess level
    - /debug/run_lua - task submission / result polling / chessTestClick
    - /debug/handle_cell - the chess board clicks (same route autoTestAi uses)
"""

import os
import re
import sys
import time
import argparse
from typing import Dict, Any, Optional

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from game_client import GameClient
from test_server import ServerManager

# the callback parks the task result in the per-run game store so later
# run_lua calls can poll for it (globals do not survive endpoint re-entry
# as reliably as the storage module)
SUBMIT = (
    'local RPD = require "scripts/lib/commonClasses" '
    'local storage = require "scripts/lib/storage" '
    'local sunfish = require "scripts.stuff.chess.sunfish" '
    "storage.gamePut(\"chess_worker_result\", nil) "
    "{payload_expr}"
    "RPD.runTask({module_expr}, \"ai_move\", {args_expr}, function(res) "
    "  storage.gamePut(\"chess_worker_result\", res) "
    "end) "
    "return \"queued\""
)


class ChessWorkerTester:
    def __init__(self, host: str = "localhost", port: int = 8080):
        self.client = GameClient(host, port)

    def run_lua(self, code: str) -> str:
        result = self.client.run_lua(code)
        if "error" in result:
            raise RuntimeError(f"run_lua failed: {result['error']}")
        return result.get("result", "")

    def go_to(self, level_id: str):
        r = self.client.go_to_level(level_id)
        if "error" in r:
            raise RuntimeError(f"go_to_level({level_id}) failed: {r['error']}")
        time.sleep(3)

    def submit_ai_task(self, module: str = "scripts.stuff.chess.ai_worker",
                       args_expr: str = "{ pos = payload }",
                       payload_expr: str = (
                           "local payload = sunfish.store_data(sunfish.new():rotate()) ")):
        code = SUBMIT
        code = code.replace("{payload_expr}", payload_expr)
        code = code.replace("{module_expr}", f'"{module}"')
        code = code.replace("{args_expr}", args_expr)
        got = self.run_lua(code)
        if got != "queued":
            raise RuntimeError(f"runTask did not queue: {got}")

    def poll_result(self, timeout: float = 30.0) -> Optional[Dict[str, Any]]:
        """Wait for the parked result; returns the raw tostring summary."""
        deadline = time.time() + timeout
        while time.time() < deadline:
            state = self.run_lua(
                'local storage = require "scripts/lib/storage" '
                'local r = storage.gameGet("chess_worker_result") '
                "if not r then return \"pending\" end "
                'if type(r) ~= "table" then return "not-table:" .. type(r) end '
                "local ok = tostring(r.ok) "
                'local move, score, board = "", "", "noboard" '
                "if ok == \"true\" and type(r.result) == \"table\" then "
                "  move = tostring(r.result.move or \"\") "
                "  score = tostring(r.result.score or \"\") "
                "  if r.result.pos and type(r.result.pos) == \"table\" "
                "     and r.result.pos.board then "
                "    board = tostring(#r.result.pos.board) "
                "  end "
                "else "
                "  move = tostring(r.error or \"\") "
                "end "
                "return ok .. \"|\" .. move .. \"|\" .. score .. \"|\" .. board"
            )
            if state != "pending":
                return state.split("|")
            time.sleep(0.4)
        return None

    def piece_positions(self) -> Dict[str, int]:
        """Multiset of chess piece kind -> cell, from the live mob list."""
        mobs = self.client.get_mobs().get("mobs", [])
        kinds = {"Rat", "Eye", "Succubus", "Shaman", "Warlock", "King"}
        out: Dict[str, int] = {}
        for m in mobs:
            if m.get("type") in kinds:
                key = f"{m['type']}@{m.get('pos')}"
                out[key] = out.get(key, 0) + 1
        return out


# -- tests ---------------------------------------------------------------


def test_worker_ai_move(t: ChessWorkerTester) -> bool:
    """RPD.runTask delivers ai_worker's answer: ok=true, a UCI move, a score
    and the post-move position payload (plain data rebuilt engine-side)."""
    if not t.client.check_server():
        print("✗ Webserver is not accessible")
        return False
    r = t.client.start_game("WARRIOR")
    if not r.get("success"):
        print(f"✗ failed to start game: {r}")
        return False
    time.sleep(4)

    t.submit_ai_task()
    parts = t.poll_result()
    if not parts:
        print("✗ worker result never arrived")
        return False
    ok, move, score, board = parts
    if ok != "true":
        print(f"✗ task failed: ok={ok} move={move}")
        return False
    if not re.fullmatch(r"[a-h][1-8][a-h][1-8][qrbn]?", move):
        print(f"✗ move is not UCI: '{move}' (score={score} board={board})")
        return False
    try:
        int(score)
    except ValueError:
        print(f"✗ score is not numeric: '{score}'")
        return False
    # 120-char sunfish board frame (10 rows x 12 cols with padding)
    if board != "120":
        print(f"✗ position payload board length: {board}")
        return False
    print(f"✓ worker ai_move: {move} score={score} pos payload ok")
    return True


def test_worker_error_path(t: ChessWorkerTester) -> bool:
    """A missing task module surfaces as ok=false with an error message."""
    t.submit_ai_task(module="scripts.stuff.chess.nonexistent_module_xyz")
    parts = t.poll_result(timeout=15)
    if not parts:
        print("✗ error-path result never arrived")
        return False
    ok, err = parts[0], parts[1]
    if ok != "false":
        print(f"✗ missing module did not fail the task: ok={ok}")
        return False
    if not err or err == "noboard":
        print("✗ empty error message")
        return False
    print("✓ missing task module -> ok=false with error text")
    return True


def test_plain_data_guard(t: ChessWorkerTester) -> bool:
    """A function inside args is rejected loudly, before any task runs."""
    state = t.run_lua(
        'local RPD = require "scripts/lib/commonClasses" '
        "local ok, err = pcall(function() "
        '  RPD.runTask("scripts.stuff.chess.ai_worker", "ai_move", '
        "    { fn = function() end }, function() end) "
        "end) "
        'return tostring(ok) .. "|" .. tostring(err):gsub("%%", "")'
    )
    if state.startswith("true"):
        print("✗ function args accepted")
        return False
    if "plain data" not in state:
        print(f"✗ guard did not explain itself: {state}")
        return False
    print("✓ function in args rejected at the boundary")
    return True


def test_chess_level_exchange(t: ChessWorkerTester) -> bool:
    """Live chess level: a player move launches the worker search, the AI
    replies through it (chessTestClick goes nil during the search, then a
    piece moves)."""
    t.go_to("chess_level")

    # wait for the level script: chessTestClick answers a cell once the
    # fresh game is up
    deadline = time.time() + 20
    click = None
    while time.time() < deadline:
        raw = t.run_lua(
            "if chessTestClick then "
            '  local c = chessTestClick() if c then return tostring(c) end '
            "end return \"nil\""
        )
        if raw != "nil":
            click = int(raw)
            break
        time.sleep(0.5)
    if click is None:
        print("✗ chess level never became playable (no chessTestClick)")
        return False
    print(f"✓ chess level up, first clickable piece at {click}")

    click_lua = 'local RPD = require "scripts/lib/commonClasses" '
    if "error" in t.run_lua(click_lua + f"RPD.GameScene:handleCell({click}) return 'ok'"):
        print(f"✗ handleCell rejected the selection click at {click}")
        return False
    time.sleep(0.5)

    raw = t.run_lua("return tostring(chessTestClick())")
    if raw == "nil":
        print("✗ no legal destination offered after selection")
        return False
    dest = int(raw)
    if "error" in t.run_lua(click_lua + f"RPD.GameScene:handleCell({dest}) return 'ok'"):
        print(f"✗ handleCell rejected the move click at {dest}")
        return False

    # the player move landed instantly; snapshot AFTER it
    time.sleep(0.6)
    after_player = t.piece_positions()

    # the AI search runs on the worker thread; its callback + the onStep
    # drain bring chessTestClick back
    deadline = time.time() + 30
    replied = False
    while time.time() < deadline:
        raw = t.run_lua("return tostring(chessTestClick())")
        if raw != "nil":
            replied = True
            break
        time.sleep(0.5)
    if not replied:
        print("✗ AI never replied through the worker engine")
        return False

    # the 800ms animation delay moves the AI piece after the reply lands
    deadline = time.time() + 10
    after_ai = after_player
    while time.time() < deadline:
        time.sleep(0.7)
        after_ai = t.piece_positions()
        if after_ai != after_player:
            break
    if after_ai == after_player:
        print("✗ AI reply never materialized on the board")
        return False

    moved = sum(1 for k in set(after_player) | set(after_ai)
                if after_player.get(k, 0) != after_ai.get(k, 0))
    print(f"✓ AI replied via the worker engine, {moved} board entries changed")
    return True


def run_all_tests(t: ChessWorkerTester) -> Dict[str, bool]:
    results = {}

    results["worker_ai_move"] = test_worker_ai_move(t)
    if results.get("worker_ai_move"):
        results["worker_error_path"] = test_worker_error_path(t)
        results["plain_data_guard"] = test_plain_data_guard(t)
        results["chess_level_exchange"] = test_chess_level_exchange(t)

    return results


def main():
    parser = argparse.ArgumentParser(
        description="Test the worker lua engine (RPD.runTask + chess AI off-thread)")
    parser.add_argument("--host", default="localhost")
    parser.add_argument("--port", type=int, default=8080)
    parser.add_argument("--no-server", action="store_true",
                        help="use an already running server")
    args = parser.parse_args()

    if not args.no_server:
        server = ServerManager(host=args.host, port=args.port,
                               test_prefix="chess_worker")
        if not server.start():
            print("✗ Failed to start the game server")
            sys.exit(1)

    t = ChessWorkerTester(host=args.host, port=args.port)
    results = run_all_tests(t)

    print("\n" + "=" * 60)
    print("CHESS WORKER TEST RESULTS")
    print("=" * 60)
    passed = 0
    for name, ok in results.items():
        status = "PASS" if ok else "FAIL"
        print(f"  [{status}] {name}")
        passed += int(bool(ok))
    total = len(results)
    print(f"  {passed}/{total} passed")

    if not args.no_server:
        server.stop()
    sys.exit(0 if passed == total and total > 0 else 1)


if __name__ == "__main__":
    main()
