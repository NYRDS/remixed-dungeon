#!/usr/bin/env python3
"""Run the whole tests/http_api suite sequentially against the headless jar.

Each test_*.py manages its own server lifecycle (start, probe, stop) and
signals via exit code - this runner only sequences them, gives every run a
fresh throwaway game dir + its own port (TIME_WAIT collisions killed shared
8080 reruns), captures per-test output and prints a verdict table.

Usage:
  python3 tests/http_api/run_all.py                 # DEFAULT set (below)
  python3 tests/http_api/run_all.py --set ci        # exactly the CI 6
  python3 tests/http_api/run_all.py --set all       # every runnable test
  python3 tests/http_api/run_all.py test_alchemy test_chess_worker
  RPD_HEADLESS_JAR=... python3 tests/http_api/run_all.py   # env override

Env: RPD_HEADLESS_JAR (default build/libs/RemixedDungeon-Headless.jar),
RPD_GAME_DIR (default: a throwaway dir built like CI does), TIMEOUT per test
(default 600s), PORT_BASE (default 18081).

Exit 1 when any test fails; failure logs stay in /tmp/rpd_test_all/<n>.log.
"""
import argparse
import os
import shutil
import subprocess
import sys
import tempfile
import time

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))
LOGDIR = "/tmp/rpd_test_all"

CI_SET = [
    "test_blood_transfusion",
    "test_level_navigation",
    "test_doctor_spells",
    "test_all_spells",
    "test_alchemy",
    "test_mod_editor",
]

# self-contained headless tests outside the CI six; keep sorted, add after a
# live run proves them stable locally AND in CI
EXTRA_SET = [
    "test_chess_worker",
    "test_glyphs_enchants",
    "test_hunger_buff",
    "test_item_buffs",
    "test_items_seeds",
    "test_path_traversal",
    "test_turn_economy",
    "test_server",
]

# tests that only boot a server under --start-server (opt-in convention)
EXTRA_ARGS = {
    "test_path_traversal": ["--start-server"],
    "test_turn_economy": ["--start-server"],
    "test_carcass_upgrade": ["--start-server"],
    "test_llm_control": ["--start-server"],
    "test_pet_transition": ["--start-server"],
    "test_remote_chars": ["--start-server"],
    # desktop-only (GL) but self-booting: geometry-only by default so the
    # verdict never depends on the vision model being up (bd hpa1)
    "ui_audit": ["--boot", "--no-vision"],
}

# excluded from --set all: GL/window-bound or interactive harnesses that can
# never pass against the no-GL headless build
GUI_BOUND = {
    "test_screenshot",
    "depth_screenshots",
    "warehouse_clean_screenshots",
    "warehouse_descend_screenshots",
    "warehouse_dungeon_screenshots",
    "warehouse_reveal_screenshots",
    "warehouse_screenshots",
    "generate_warehouse_screenshots",
    "single_game_screenshots",
    "window_all_langs",
    "window_compare",
    "ui_audit",
    "benchmark_ai_states",
    # needs a running desktop game that already owns a humanoid pet (manual
    # fixture); drives windows and saves screenshots, boots nothing itself
    "test_pet_windows",
}


def discover_runnable():
    out = []
    for f in sorted(os.listdir(HERE)):
        if f.startswith("test_") and f.endswith(".py"):
            name = f[:-3]
            if name not in GUI_BOUND:
                out.append(name)
    return out


def prepare_game_dir():
    game_dir = tempfile.mkdtemp(prefix="rpd_test_all_")
    parent = os.path.dirname(game_dir)
    # the headless process needs a rundir-style cwd whose parent exposes
    # assets/, d_assets/ and l10ns/ (same layout the CI workflow builds)
    for link, target in [
        ("assets", os.path.join(REPO, "RemixedDungeon/src/main/assets")),
        ("d_assets", os.path.join(REPO, "RemixedDungeonDesktop/src/desktop/d_assets")),
        ("l10ns", os.path.join(REPO, "RemixedDungeonDesktop/src/desktop/l10ns")),
    ]:
        dst = os.path.join(parent, link)
        if not os.path.exists(dst):
            os.symlink(target, dst)
    return game_dir


def run_one(name, port, timeout, game_dir, jar):
    log_path = os.path.join(LOGDIR, name + ".log")
    env = dict(os.environ)
    env["RPD_HEADLESS_JAR"] = jar
    env["RPD_GAME_DIR"] = game_dir
    # the game's uiLanguage defaults to the SYSTEM locale and the headless
    # build persists prefs to ~/.local/share/remixed-dungeon/preferences.hjson
    # (shared across ALL runs on this box) - point user.home at the throwaway
    # dir so prefs start empty and pin en like the en_US CI runners
    env["JAVA_TOOL_OPTIONS"] = (f"-Duser.home={game_dir}"
                                " -Duser.language=en -Duser.country=US")
    env.setdefault("NO_PROXY", "*")
    env.setdefault("no_proxy", "*")
    env.pop("ALL_PROXY", None)
    env.pop("all_proxy", None)
    env.pop("HTTP_PROXY", None)
    env.pop("http_proxy", None)
    env.pop("HTTPS_PROXY", None)
    env.pop("https_proxy", None)
    cmd = [sys.executable, os.path.join(HERE, name + ".py"), "--port", str(port)] + EXTRA_ARGS.get(name, [])
    start = time.time()
    with open(log_path, "w") as log:
        try:
            proc = subprocess.run(cmd, cwd=REPO, env=env, stdout=log,
                                  stderr=subprocess.STDOUT, timeout=timeout)
            code = proc.returncode
        except subprocess.TimeoutExpired:
            code = -99  # runner-side timeout; the test's own server dies with it
    elapsed = time.time() - start
    return code, elapsed, log_path


def tail(path, n=15):
    try:
        lines = open(path, errors="replace").read().splitlines()
    except OSError:
        return "<unreadable>"
    return "\n".join(lines[-n:])


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--set", dest="set_name", choices=["ci", "all", "extra"], default="default")
    ap.add_argument("--timeout", type=int, default=int(os.environ.get("TIMEOUT", 600)))
    ap.add_argument("--port-base", type=int, default=int(os.environ.get("PORT_BASE", 18081)))
    ap.add_argument("tests", nargs="*", help="explicit test names (no leading test_) required to exist")
    args = ap.parse_args()

    if args.tests:
        names = [t if t.startswith("test_") else "test_" + t for t in args.tests]
    elif args.set_name == "ci":
        names = list(CI_SET)
    elif args.set_name == "extra":
        names = list(EXTRA_SET)
    elif args.set_name == "all":
        names = discover_runnable()
    else:
        names = list(CI_SET) + list(EXTRA_SET)

    missing = [n for n in names if not os.path.exists(os.path.join(HERE, n + ".py"))]
    if missing:
        print("no such tests: " + ", ".join(missing))
        return 2

    jar = os.environ.get("RPD_HEADLESS_JAR",
                         os.path.join(REPO, "RemixedDungeonHeadless/build/libs/RemixedDungeon-Headless.jar"))
    if not os.path.exists(jar):
        print("NO JAR: " + jar + " (build :RemixedDungeonHeadless:headlessShadowJar first)")
        return 2

    os.makedirs(LOGDIR, exist_ok=True)
    game_dir = prepare_game_dir()
    print(f"{len(names)} tests, jar={jar}\ngame_dir={game_dir}\n")
    failures = []
    for i, name in enumerate(names):
        port = args.port_base + i
        print(f"[{i + 1}/{len(names)}] {name} (port {port}) ... ", flush=True)
        code, elapsed, log_path = run_one(name, port, args.timeout, game_dir, jar)
        verdict = "PASS" if code == 0 else ("TIMEOUT" if code == -99 else f"FAIL({code})")
        print(f"    {verdict} in {elapsed:.0f}s  log={log_path}", flush=True)
        if code != 0:
            failures.append((name, verdict, log_path))

    print("\n==== summary ====")
    for name, verdict, log_path in failures:
        print(f"FAIL {name}: {verdict}")
        print(tail(log_path))
        print("-" * 40)
    print(f"{len(names) - len(failures)}/{len(names)} passed")
    if not failures:
        shutil.rmtree(game_dir, ignore_errors=True)
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
