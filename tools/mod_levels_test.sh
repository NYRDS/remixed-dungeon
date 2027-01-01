#!/bin/bash
# mod_levels_test.sh — run the built-in lua levelsTest bot (scene.lua
# levelsTest mode + autoTestAi.lua) against the base game AND every known
# mod, then grade the logs. Complements mod_compat_sweep.sh: that one proves
# each mod BOOTS and constructs its kinds; this one proves the in-game test
# bot can PLAY each mod — level hops progress, the window/object/plant/
# alchemy/NPC probes fire, and the run produces zero lua errors.
#
# PASS per target:
#   - the game initializes after setMode("levelsTest") (the TitleScene
#     branch auto-starts a run)
#   - at least MIN_COVERAGE_LINES "[autoTestCoverage]" dumps (one per level
#     leave - the progress signal; "trying level:" only reaches the GLog
#     ring buffer, not the files this script grades)
#   - zero lines matching the fatal patterns (lua errors, ModError, bot
#     step failures)
#
# Usage: bash tools/mod_levels_test.sh [path/to/RemixedDungeon-Headless.jar]
#   DURATION (default 240), MIN_COVERAGE_LINES (3), TARGETS (space-
#   separated subset by slug, default all), BASE_PORT (11611),
#   WORK (default /tmp/rpd_levels_test), REPO (default this repo; point it
#   at e.g. ~/StudioProjects/rpd-beta8-gold to battery another branch),
#   MIRROR (default the mods mirror) override env.
# NOTE: run alone - concurrent JVM load can perturb frame pacing.
set -u
# run-alone guard: concurrent RPD JVMs wedge the fresh boots ("game loop not
# draining uiTasks" on 6/7 targets in the 12-30 round - all content-clean
# when re-run alone); the sweep's own children start after this check
others=$(pgrep -cf "RemixedDungeon.*--webserver=|DesktopLauncher.*--webserver=" 2>/dev/null) || others=0
if [ "${others:-0}" -gt 0 ]; then
  echo "REFUSING to run: $others RPD JVM(s) already running - this sweep must run alone (pacing-sensitive)"
  exit 1
fi
REPO=${REPO:-/home/mike/StudioProjects/remixed-dungeon}
MIRROR=${MIRROR:-/home/mike/StudioProjects/remixed-dungeon-mods}
MIRROR=/home/mike/StudioProjects/remixed-dungeon-mods
PORT=${BASE_PORT:-11611}
JAR=${1:-$REPO/RemixedDungeonHeadless/build/libs/RemixedDungeon-Headless.jar}
DURATION=${DURATION:-240}
MIN_COVERAGE_LINES=${MIN_COVERAGE_LINES:-3}
WORK=${WORK:-/tmp/rpd_levels_test}

# mod name (engine --mod value) -> content root; the pseudo-name "base" is
# the vanilla game (no --mod flag; root = the repo rundir with its Remixed
# asset overlay). Empty bash keys are illegal, hence the placeholder.
declare -A ROOTS=(
  ["base"]="$REPO/rundir"
  ["Remixed Additions"]="$MIRROR/repos/Remixed-Additions"
  ["Remixed RPG"]="$MIRROR/repos/RemixedRPG"
  ["The epic dungeon"]="$MIRROR/repos/The-epic-dungeon"
  # repos/Conundrum is the flattened SOURCE clone (no generated atlases -
  # boots die on 11k "Missing file: Yspinner.png"); the packed zip is the
  # complete mod, extracted once next to it
  ["Conundrum"]="$MIRROR/repos/Conundrum-packed/Conundrum"
  ["D.U.N.G.E.O.N"]="$MIRROR/repos/D.U.N.G.E.O.N-RPD-Mod/D.U.N.G.E.O.N"
  ["Maze"]="$MIRROR/repos/Maze-RPD-MOD"
  ["Faith"]="$MIRROR/repos/RPD-Faith-Mod"
)

ALL_NAMES=("base" "Remixed Additions" "Remixed RPG" "The epic dungeon" "Conundrum" "D.U.N.G.E.O.N" "Maze" "Faith")

slug_of() { printf '%s' "$1" | tr -c 'a-zA-Z0-9' '_'; }

if [ -n "${TARGETS:-}" ]; then
  NAMES=()
  for want in $TARGETS; do
    # match case-insensitively: slug_of keeps case (Conundrum -> Conundrum,
    # D.U.N.G.E.O.N -> D_U_N_G_E_O_N) and a lowercase TARGETS=conundrum used
    # to match NOTHING while remaining targets still ran - silent subset trap
    lower() { printf '%s' "$1" | tr '[:upper:]' '[:lower:]'; }
    for name in "${ALL_NAMES[@]}"; do
      [ "$(lower "$(slug_of "$name")")" = "$(lower "$want")" ] && NAMES+=("$name")
    done
  done
  if [ ${#NAMES[@]} -eq 0 ]; then
    echo "no TARGETS match: $TARGETS (valid slugs, case-insensitive: base $(for n in "${ALL_NAMES[@]:1}"; do slug_of "$n"; done))" >&2
    exit 1
  fi
else
  NAMES=("${ALL_NAMES[@]}")
fi

[ -f "$JAR" ] || { echo "NO JAR: $JAR (build :RemixedDungeonHeadless:headlessShadowJar first)"; exit 1; }

NOPROXY=(env -u http_proxy -u https_proxy -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY -u all_proxy)
export NO_PROXY='*' no_proxy='*'

curl_get() {
  "${NOPROXY[@]}" curl -s -m 15 "http://127.0.0.1:$1$2"
}

lua_eval() { # port code
  "${NOPROXY[@]}" curl -s -m 30 -G "http://127.0.0.1:$1/debug/lua_eval" --data-urlencode "code=$2"
}

overall=0
declare -a verdicts

run_target() {
  local name="$1" root="$2" slug mod_args rundir
  slug=$(slug_of "$name")
  rundir="$WORK/$slug"
  mod_args=""
  if [ "$name" != "base" ]; then
    mod_args="--mod=$name"
    [ -d "$root" ] || { verdicts+=("FAIL $name: mod root missing ($root)"); overall=1; return 1; }
  fi

  # private rundir per target: FULL copy of the repo rundir (the Remixed
  # asset overlay in mods/ and the strings_*.json are load-bearing - an
  # empty mods/ dir flips the strings-merge path and boots die on
  # "Missing file: items/potions.png"), then fresh saves (the bot restarts
  # runs constantly and saves are throwaway) + the mod symlink under test
  rm -rf "$rundir"
  mkdir -p "$rundir"
  cp -rf "$REPO/rundir/." "$rundir/" 2>/dev/null
  rm -rf "$rundir/saves" "$rundir/mods/RePdLogFile.log"
  mkdir -p "$rundir/saves"
  [ "$name" != "base" ] && ln -sfn "$root" "$rundir/mods/$name"

  # the copied strings_*.json are hand-dropped and go stale: a repo rundir
  # held 12-05 %s templates while the scripts already passed entities to
  # RPD.format (bd poi7, 64 false 'string expected, got userdata'). Overlay
  # the l10ns the headless build generates from the live strings_all.xml.
  if [ -d "$REPO/RemixedDungeonDesktop/src/desktop/l10ns" ]; then
    cp -f "$REPO/RemixedDungeonDesktop/src/desktop/l10ns/"strings_*.json "$rundir/"
  else
    echo "WARN: no RemixedDungeonDesktop/src/desktop/l10ns - testing the stale rundir strings" >&2
  fi

  local port=$((PORT + RANDOM % 500))
  ( cd "$rundir" && exec java --add-opens java.base/java.util=ALL-UNNAMED \
      -jar "$JAR" --webserver=$port $mod_args --fps=60 ) > "$WORK/$slug.out" 2>&1 &
  local pid=$! up=0

  for i in $(seq 1 25); do
    sleep 3
    curl_get "$port" "/debug/get_recent_logs" >/dev/null 2>&1 && { up=1; break; }
  done
  if [ $up -eq 0 ]; then
    verdicts+=("FAIL $name: server never came up (see $WORK/$slug.out)")
    kill $pid 2>/dev/null; sleep 2; overall=1; return 1
  fi

  # the levelsTest loop auto-starts from the title screen
  lua_eval "$port" 'local Scene=luajava.bindClass("com.watabou.noosa.Scene"); Scene:setMode("levelsTest"); return "ok"' \
    > "$WORK/$slug.mode"
  if ! grep -q '"ok"' "$WORK/$slug.mode"; then
    verdicts+=("FAIL $name: setMode(levelsTest) rejected: $(head -c 200 "$WORK/$slug.mode")")
    kill $pid 2>/dev/null; sleep 2; overall=1; return 1
  fi

  # wait for the first auto-started run to reach a game (lua_eval probe:
  # get_game_state can 500 on levels without a compass target)
  local state_up=0
  for i in $(seq 1 20); do
    sleep 3
    if lua_eval "$port" 'local RPD=require "scripts.lib.commonClasses" return RPD.Dungeon.hero ~= nil and RPD.Dungeon.hero:valid()' \
        | grep -q '"result":"true"'; then state_up=1; break; fi
  done
  if [ $state_up -eq 0 ]; then
    verdicts+=("FAIL $name: game state never initialized (see $WORK/$slug.out)")
    kill $pid 2>/dev/null; sleep 2; overall=1; return 1
  fi

  sleep "$DURATION"

  # graceful finish: back to title so the last onLeaveLevel dump lands
  lua_eval "$port" 'local GC=luajava.bindClass("com.nyrds.pixeldungeon.utils.GameControl"); GC:titleScene(); return "ok"' >/dev/null
  sleep 5
  kill $pid 2>/dev/null; sleep 3
  kill -9 $pid 2>/dev/null

  # ---- grade ----
  # RePdLogFile.log = the RPD.debug channel (bot probes/errors/coverage);
  # GLog lines ("trying level:") never reach these files, so level progress
  # is measured by the coverage dumps - one per level leave
  local log="$rundir/mods/RePdLogFile.log"
  local cov err_n
  # two tag shapes: master's bot writes "autoTestCoverage", beta.8's older bot writes
  # "[autoTestAi] === coverage (<level>) ===" (bd 52d0 - counting only the first
  # one failed healthy release-line runs with "0 levels completed")
  cov=$(grep -cE "autoTestCoverage|\[autoTestAi\] === coverage \(" "$log" 2>/dev/null); cov=${cov:-0}
  # fatal: lua-level errors the bot logged about its own decisions (the
  # " error: " shape - a bare "error" would false-positive on the Terror
  # buff/ScrollOfTerror item names in coverage dumps), engine mod-load
  # failures, and any raw lua error text escaping to the log.
  # EXCLUDED: "0: 0x0 - too small for regular level" - the bot's own
  # Chasm/Fall traps hop through InterlevelScene.fall, which (unlike the
  # direct changeLevel path) is not filtered by the PredesignedLevel
  # skip; on graph-rooted mod levels it hits the 0x0 placeholder and the
  # run self-recovers on the next line - known noise, counted separately
  local fatal_re="\[autoTestAi\] .* error: |\[scene\] autoTestAi.step error: |ModError|attempt to call a nil value|attempt to index a nil value"
  # every fatal-shaped line, then split: the 0x0 placeholder fall noise is
  # recoverable, anything else is a failure
  local hits recoverable
  hits=$(grep -E "$fatal_re" "$log" 2>/dev/null | grep -v "too small for regular level")
  recoverable=$(grep -cE "too small for regular level" "$log" 2>/dev/null); recoverable=${recoverable:-0}
  err_n=$(printf '%s' "$hits" | grep -c . )

  if [ "$cov" -lt "$MIN_COVERAGE_LINES" ]; then
    verdicts+=("FAIL $name: only $cov levels completed in ${DURATION}s (wedge or boot-gated?)")
    overall=1; return 1
  fi
  if [ "$err_n" -gt 0 ]; then
    verdicts+=("FAIL $name: $err_n lua errors in log (grep -E above for triage)")
    overall=1; return 1
  fi
  verdicts+=("PASS $name: $cov levels completed, 0 errors${recoverable:+, $recoverable recoverable level-placeholder hops}")
  return 0
}

mkdir -p "$WORK"
ran=0
for name in "${NAMES[@]}"; do
  echo "=== $name ==="
  # every run_target path appends a verdict; ran counts real attempts so a
  # plumbing bug can never look like a green sweep
  run_target "$name" "${ROOTS[$name]}"
  ran=$((ran + 1))
done

echo
echo "==== levelsTest sweep verdict ===="
if [ "$ran" -eq 0 ] || [ ${#verdicts[@]} -eq 0 ]; then
  echo "OVERALL: FAIL (no target actually ran)"
  exit 1
fi
for v in "${verdicts[@]}"; do echo "$v"; done
if [ "$overall" -ne 0 ]; then
  echo "OVERALL: FAIL"
else
  echo "OVERALL: PASS"
fi
exit $overall
