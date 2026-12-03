#!/usr/bin/env python3
"""
AI state benchmark (bd xc7y gate): java AiState act vs lua scripts/ai act,
per Mike's decision rule - migrate the AI family by scripts/ai only if the
lua state act cost stays within ~1.2x of java on this harness.

Configurations (same 60 staged rats, same 400-turn turn flow):
  java_hunting      - rats in the stock java Hunting state
  lua_kite          - rats in scripts/ai/Kite.lua (lua act wrapper that
                      delegates to java Hunting + re-asserts itself: isolates
                      lua dispatch + policy overhead on top of java)
  lua_thief_fleeing - rats in scripts/ai/ThiefFleeing.lua (pure lua act:
                      fov check, target set, doStepFrom, no java delegation)

Metric: wall time of 8 x wait_ticks(50) batches (identical protocol per
config), plus jstat young-GC count/time deltas for the alloc side.

Usage:
    RPD_HEADLESS_JAR=.../RemixedDungeon-Headless.jar python3 benchmark_ai_states.py [--port 8096]
"""

import argparse
import io
import json
import os
import contextlib
import signal
import subprocess
import sys
import tempfile
import time
from typing import Optional

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from game_client import GameClient
from log_monitor import LogMonitor
from headless_server import server_command, emit_ci_error

HEAD = 'local RPD = require "scripts/lib/commonClasses" local json = require "scripts/lib/json" '

N_MOBS = 120
BATCHES = 8
BATCH_TICKS = 50

CONFIGS = {
    "java_hunting": 'mob:setState("HUNTING")',
    "lua_kite": 'RPD.setAi(mob, "Kite")',
    "lua_thief_fleeing": 'RPD.setAi(mob, "ThiefFleeing")',
}


class Battery:
    def __init__(self, host: str, port: int):
        self.host = host
        self.port = port
        self.client = GameClient(host, port)
        self.server_process: Optional[subprocess.Popen] = None
        self.log_file: Optional[str] = None
        self.log_monitor: Optional[LogMonitor] = None

    def start_server(self) -> bool:
        print("STARTING GAME SERVER")
        self.log_file = tempfile.mktemp(prefix="aibench_", suffix=".log")
        cmd, workdir = server_command(str(self.port))
        log_handle = open(self.log_file, "w")
        self.server_process = subprocess.Popen(
            cmd, cwd=workdir, stdout=log_handle, stderr=subprocess.STDOUT,
            preexec_fn=os.setsid)
        self.log_monitor = LogMonitor(self.log_file)
        self.log_monitor.start()

        print("Waiting for server...", end="", flush=True)
        deadline = time.time() + 240
        while time.time() < deadline:
            if self.client.check_server():
                print(" READY!")
                return True
            print(".", end="", flush=True)
            time.sleep(2)
        print(" TIMEOUT!")
        emit_ci_error(self.log_file)
        return False

    def stop_server(self):
        if self.log_monitor:
            self.log_monitor.stop()
        if self.server_process:
            try:
                os.killpg(os.getpgid(self.server_process.pid), signal.SIGTERM)
                self.server_process.wait(timeout=5)
            except (subprocess.TimeoutExpired, ProcessLookupError):
                try:
                    os.killpg(os.getpgid(self.server_process.pid), signal.SIGKILL)
                except (subprocess.TimeoutExpired, ProcessLookupError):
                    pass
            time.sleep(1)

    def lua(self, code: str) -> str:
        if "scripts/lib/commonClasses" not in code:
            code = HEAD + code
        res = self.client.run_lua(code)
        if "error" in res:
            raise RuntimeError("lua_eval %s: %s" % (code[:160], res["error"]))
        return res.get("result")

    def lua_json(self, code: str):
        res = self.lua(HEAD + code)
        return json.loads(res)

    def jstat_gc(self) -> tuple:
        """(young GC count, young GC seconds) or (-1, -1)."""
        try:
            out = subprocess.run(
                ["jstat", "-gcutil", str(self.server_process.pid)],
                capture_output=True, text=True, timeout=10).stdout
            cols = out.splitlines()
            if len(cols) >= 2:
                header = cols[0].split()
                values = cols[1].split()
                idx_ygc = header.index("YGC")
                idx_ygct = header.index("YGCT")
                return float(values[idx_ygc]), float(values[idx_ygct])
        except Exception as e:
            print("   jstat failed: %s" % e)
        return (-1.0, -1.0)


def stage_and_time(b: Battery, name: str, state_lua: str) -> dict:
    b.lua("""
        local lvl = RPD.Dungeon.level
        local mobs = lvl:getCopyOfMobsArray()
        for i = 1, mobs.length do
            local m = mobs[i]
            if m:getEntityKind() ~= "Hero" and m:valid() then m:remove() end
        end
    """)
    r = b.lua_json("""
        local h = RPD.Dungeon.hero
        if h:ht() < 30000 then h:ht(30000) end
        h:hp(h:ht())
        local lvl = RPD.Dungeon.level
        local W = lvl:getWidth()
        local origin = h:getPos()
        local staged = 0
        local offsets = {}
        for d = 2, 20 do
            for dx = -d, d do
                offsets[#offsets + 1] = { dx, d }
                offsets[#offsets + 1] = { dx, -d }
                if math.abs(dx) < d then
                    offsets[#offsets + 1] = { d, dx }
                    offsets[#offsets + 1] = { -d, dx }
                end
            end
        end
        for _, off in ipairs(offsets) do
            if staged >= NMOBS then break end
            local try = origin + off[1] + off[2] * W
            if lvl:cellValid(try) and lvl.passable[try + 1] and not RPD.Actor:findChar(try) then
                local mob = RPD.MobFactory:mobByName("Rat")
                mob:setPos(try)
                lvl:spawnMob(mob, 0)
                STATE_LUA
                mob:setTarget(origin)  -- reachable goal: lua states must keep stepping, not rage out
                staged = staged + 1
            end
        end
        return json.encode({ staged = staged })
    """.replace("STATE_LUA", state_lua).replace("NMOBS", str(N_MOBS)))
    print("   %s staged: %s" % (name, r))

    # settle: one batch untimed, then the timed section
    b.client.wait_ticks(BATCH_TICKS)
    gc0 = b.jstat_gc()
    t0 = time.perf_counter()
    for _ in range(BATCHES):
        b.client.wait_ticks(BATCH_TICKS)
    elapsed = time.perf_counter() - t0
    gc1 = b.jstat_gc()
    # state persistence check: the staged states must still be the staged
    # states (not silently fallen back to java states) after the timed run
    chk = b.lua_json('''
        local lvl = RPD.Dungeon.level
        local mobs = lvl:getCopyOfMobsArray()
        local tags = {}
        for i = 1, mobs.length do
            local t = mobs[i]:getState():getTag()
            tags[t] = (tags[t] or 0) + 1
        end
        return json.encode(tags)
    ''')
    print("   %s states after run: %s" % (name, chk))
    ticks = BATCHES * BATCH_TICKS
    return {
        "config": name,
        "seconds": round(elapsed, 2),
        "turns": ticks,
        "turns_per_sec": round(ticks / elapsed, 1),
        "young_gc_delta": round(gc1[0] - gc0[0], 1),
        "young_gc_time_delta": round(gc1[1] - gc0[1], 2),
    }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", default="8096")
    args = parser.parse_args()
    port = int(args.port)

    b = Battery("localhost", port)
    if not b.start_server():
        return 1

    results = []
    try:
        b.client.start_game("WARRIOR")
        time.sleep(2)
        b.client.change_level(2)
        time.sleep(3)
        for name, state_lua in CONFIGS.items():
            print("BENCHMARK: %s" % name)
            results.append(stage_and_time(b, name, state_lua))

    finally:
        b.stop_server()

    print("\nRESULTS (N=%d mobs x %d turns, Prison depth 2):" % (N_MOBS, BATCHES * BATCH_TICKS))
    for r in results:
        print("  %-20s %6.2fs  %6.1f turns/sec  YGC %+.0f (%.2fs)" % (
            r["config"], r["seconds"], r["turns_per_sec"],
            r["young_gc_delta"], r["young_gc_time_delta"]))

    base = next((r for r in results if r["config"] == "java_hunting"), None)
    if base and base["turns_per_sec"] > 0:
        print("\nGATE (migrate the AI family only if lua cost <= 1.2x java):")
        for r in results:
            if r is base:
                continue
            ratio = base["turns_per_sec"] / r["turns_per_sec"] if r["turns_per_sec"] else float("inf")
            verdict = "MIGRATE" if ratio <= 1.2 else "KEEP JAVA"
            print("  %-20s %.2fx of java -> %s" % (r["config"], ratio, verdict))
    return 0


if __name__ == "__main__":
    sys.exit(main())
