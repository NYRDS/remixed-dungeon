#!/usr/bin/env python3
"""
Hunger buff migration battery (was the last framework-registered buff java
class, now scripts/buffs/Hunger.lua via CustomBuff): model functions,
tick accumulation on an unsafe floor, starving damage.

Usage:
    RPD_HEADLESS_JAR=.../RemixedDungeon-Headless.jar python3 test_hunger_buff.py [--port 8098]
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

HUNGRY = 280
STARVING = 400


class Battery:
    def __init__(self, host: str, port: int):
        self.host = host
        self.port = port
        self.client = GameClient(host, port)
        self.server_process: Optional[subprocess.Popen] = None
        self.log_file: Optional[str] = None
        self.log_monitor: Optional[LogMonitor] = None
        self.passed = 0
        self.failed = 0

    def start_server(self) -> bool:
        print("STARTING GAME SERVER")
        self.log_file = tempfile.mktemp(prefix="hungerbuff_", suffix=".log")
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

    def run_test(self, name: str, func) -> bool:
        if self.log_monitor:
            self.log_monitor.set_test(name)
        try:
            buf = io.StringIO()
            with contextlib.redirect_stdout(buf):
                ok = func()
            if ok:
                self.passed += 1
                print(f"  PASS: {name}")
                return True
            self.failed += 1
            print(f"  FAIL: {name}")
            print(buf.getvalue())
            print("::error::FAIL %s" % name)
            return False
        except Exception as e:
            self.failed += 1
            print(f"  FAIL: {name} - Exception: {e}")
            print("::error::FAIL %s - Exception: %s" % (name, str(e)[:200]))
            return False
        finally:
            if self.log_monitor:
                self.log_monitor.set_test(None)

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


def test_model_functions(b: Battery) -> bool:
    """satisfy/isHungry/isStarving thresholds, dynamic icon/name/info."""
    ok = True
    r = b.lua_json("""
        local h = RPD.Dungeon.hero
        local hunger = h:hunger()
        hunger:satisfy(RPD.BuffFactory.HUNGER_STARVING)  -- fully fed
        local fed = { lvl = hunger:getHungerLevel(),
                      hungry = hunger:isHungry(), starving = hunger:isStarving(),
                      icon = hunger:icon(), name = hunger:name() }
        hunger:satisfy(-RPD.BuffFactory.HUNGER_HUNGRY - 10)
        local mid = { lvl = hunger:getHungerLevel(), hungry = hunger:isHungry(),
                      starving = hunger:isStarving(), icon = hunger:icon(),
                      name = hunger:name(), info = hunger:desc() }
        hunger:satisfy(-RPD.BuffFactory.HUNGER_STARVING)
        local starved = { lvl = hunger:getHungerLevel(), hungry = hunger:isHungry(),
                          starving = hunger:isStarving(), icon = hunger:icon(),
                          name = hunger:name() }
        return json.encode({ fed = fed, mid = mid, starved = starved })
    """)
    print("   model:", r)
    fed, mid, starved = r["fed"], r["mid"], r["starved"]
    ok &= fed["lvl"] == 0 and not fed["hungry"] and not fed["starving"]
    ok &= fed["icon"] == -1  # BuffIndicator.NONE
    ok &= mid["lvl"] == HUNGRY + 10 and mid["hungry"] and not mid["starving"]
    ok &= mid["icon"] == 5  # BuffIndicator.HUNGER
    ok &= mid["name"] == "Hungry" and "hungry" in mid["info"].lower()
    ok &= starved["lvl"] == STARVING and starved["hungry"] and starved["starving"]
    ok &= starved["icon"] == 6  # BuffIndicator.STARVATION
    ok &= starved["name"] == "Starving"
    return ok


def test_accumulation(b: Battery) -> bool:
    """Passive hunger growth per act on an unsafe floor (tick flow)."""
    ok = True
    b.client.change_level(2)
    time.sleep(3)
    r = b.lua_json("""
        local h = RPD.Dungeon.hero
        if h:level():isSafe() then return json.encode({ safe = true }) end
        h:hunger():satisfy(RPD.BuffFactory.HUNGER_STARVING)  -- park at 0
        return json.encode({ safe = false, lvl0 = h:hunger():getHungerLevel() })
    """)
    print("   accumulation setup:", r)
    if r.get("safe"):
        print("   SKIP: staged level is safe")
        return True
    b.client.wait_ticks(60)
    r2 = b.lua_json("""
        local h = RPD.Dungeon.hero
        return json.encode({ lvl1 = h:hunger():getHungerLevel(),
                             starving = h:hunger():isStarving() })
    """)
    print("   accumulation after 60 ticks:", r2)
    lvl1 = int(r2.get("lvl1", 0))
    ok &= lvl1 > int(r.get("lvl0", 0))
    ok &= not r2.get("starving", True)
    return ok


def test_starving_damage(b: Battery) -> bool:
    """Starving on an unsafe floor damages the hero (30% per act)."""
    ok = True
    r = b.lua_json("""
        local h = RPD.Dungeon.hero
        if h:level():isSafe() then return json.encode({ safe = true }) end
        if h:ht() < 300 then h:ht(300) end
        h:hp(h:ht())
        h:hunger():satisfy(-RPD.BuffFactory.HUNGER_STARVING)
        return json.encode({ safe = false, hp0 = h:hp(), ht = h:ht() })
    """)
    print("   starving setup:", r)
    if r.get("safe"):
        print("   SKIP: staged level is safe")
        return True
    # ~12 starving acts: all-damage-miss probability is 0.7^12 < 2%
    b.client.wait_ticks(120)
    r2 = b.lua_json("""
        local h = RPD.Dungeon.hero
        return json.encode({ hp1 = h:hp(), still = h:buff("Hunger") ~= nil })
    """)
    print("   starving after 120 ticks:", r2)
    ok &= int(r2.get("hp1", 0)) < int(r.get("hp0", 0))
    ok &= r2.get("still") is True
    return ok


def test_food_eat(b: Battery) -> bool:
    """Hero.eat routes through the buff's satisfy (java bridge)."""
    ok = True
    r = b.lua_json("""
        local h = RPD.Dungeon.hero
        h:hunger():satisfy(-RPD.BuffFactory.HUNGER_HUNGRY)  -- get hungry
        local before = h:hunger():getHungerLevel()
        local food = RPD.item("Ration")
        h:eat(food, 300, "test bite")
        return json.encode({ before = before, after = h:hunger():getHungerLevel() })
    """)
    print("   eat:", r)
    ok &= int(r["after"]) == int(r["before"]) - 300
    return ok


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", default="8098")
    args = parser.parse_args()
    port = int(args.port)

    b = Battery("localhost", port)
    if not b.start_server():
        return 1

    try:
        b.client.start_game("WARRIOR")
        time.sleep(2)
        b.run_test("model_functions", lambda: test_model_functions(b))
        b.run_test("food_eat", lambda: test_food_eat(b))
        b.run_test("accumulation", lambda: test_accumulation(b))
        b.run_test("starving_damage", lambda: test_starving_damage(b))
    finally:
        b.stop_server()

    print(f"\nPASS: {b.passed}  FAIL: {b.failed}")
    return 1 if b.failed else 0


if __name__ == "__main__":
    sys.exit(main())
