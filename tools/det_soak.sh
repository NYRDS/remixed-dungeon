#!/bin/bash
# det_soak.sh — multi-level deterministic play soak, twin runs of the built-in
# detTest bot (scripts/userServices/detTestAi.lua, bd vlzi step 3 / S3).
#
# For every seed: two fresh headless boots run the same seed through the
# detTest scene mode. The bot self-plays town -> dungeon depths through the
# player tap flow (hero:handle) on the myMove barrier - combat-first, heap
# pickup on the hero's cell, visible-trap confirms pre-answered, chasm jumps
# refused - and emits the canonical java-side state hash (StateHash: engine
# state, no presentation caches) at level entry and every HASH_EVERY ready
# ticks. PASS = the twin traces are byte-identical, both runs reached
# TARGET_DEPTH, and no game-stream draw ever happened outside a
# deterministic scope.
#
# This complements determinism_check.sh: that one scripts phases over HTTP on
# one transition (town->sewer); this one exercises many level transitions,
# real level generation at every depth and bot-driven combat, with no HTTP
# traffic between activation and completion.
#
# Usage: bash tools/det_soak.sh [seed ...]   (default: 777 31337 999)
#   TARGET_DEPTH (default 5), HASH_EVERY (10), LEVEL_BUDGET (400),
#   MAX_TICKS (4000), DET_TIMEOUT_S (900), BASE_PORT (8097),
#   WORK (default /tmp/rpd_det_soak) override env.
# NOTE: run alone - concurrent JVM load can perturb frame pacing on the
# pacing-sensitive paths (bd c996 history).
set -u
# run-alone guard: concurrent RPD JVMs perturb frame pacing and wedge the
# boot/settle probes (12-30 QA round: every 'failure' seen was contention)
others=$(pgrep -cf "RemixedDungeon.*--webserver=|DesktopLauncher.*--webserver=" 2>/dev/null) || others=0
if [ "${others:-0}" -gt 0 ]; then
  echo "REFUSING to run: $others RPD JVM(s) already running - this soak must run alone (pacing-sensitive)"
  exit 1
fi
REPO=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
JAR=$REPO/RemixedDungeonHeadless/build/libs/RemixedDungeon-Headless.jar
SEEDS=("$@")
[ ${#SEEDS[@]} -eq 0 ] && SEEDS=(777 31337 999)
TARGET_DEPTH=${TARGET_DEPTH:-5}
HASH_EVERY=${HASH_EVERY:-10}
LEVEL_BUDGET=${LEVEL_BUDGET:-400}
MAX_TICKS=${MAX_TICKS:-4000}
DET_TIMEOUT_S=${DET_TIMEOUT_S:-900}
BASE_PORT=${BASE_PORT:-8097}
WORK=${WORK:-/tmp/rpd_det_soak}
[ -f "$JAR" ] || { echo "NO JAR: $JAR (build :RemixedDungeonHeadless:headlessShadowJar first)"; exit 1; }
mkdir -p "$WORK"

NOPROXY=(env -u http_proxy -u https_proxy -u ALL_PROXY -u all_proxy)

curl_get() {
  if [ $# -ge 3 ]; then
    "${NOPROXY[@]}" curl -s -m 15 -G "http://127.0.0.1:$1$2" --data-urlencode "$3"
  else
    "${NOPROXY[@]}" curl -s -m 15 "http://127.0.0.1:$1$2"
  fi
}

json_field() { # file key -> value of "key":<json scalar>
  python3 -I -c '
import json,sys
d=json.load(open(sys.argv[1]))
sys.stdout.write(str(d.get(sys.argv[2],"")))' "$1" "$2"
}

lua_result() { # file -> result field as text
  python3 -I -c '
import json,sys
d=json.load(open(sys.argv[1]))
sys.stdout.write(str(d.get("result",d.get("error","<no result>"))))' "$1"
}

start_run() { # port tag seed -> 0 when the game is up and ready
  local port=$1 tag=$2 seed=$3
  # a stale server on the port would silently answer our probes (TRAP: talking
  # to an old game poisons every determinism check)
  if ss -tln 2>/dev/null | grep -q ":$port "; then
    echo "RUN $tag: port $port already in use - kill the stale server first"
    return 1
  fi
  local log="$WORK/$tag.out"
  ( cd "$REPO/rundir" && exec java --add-opens java.base/java.util=ALL-UNNAMED \
      -jar "$JAR" --webserver=$port --mod=Remixed --fps=60 ) > "$log" 2>&1 &
  echo $! > "$WORK/$tag.pid"

  local up=0
  for i in $(seq 1 25); do
    sleep 2
    curl_get "$port" "/debug/get_recent_logs" > /dev/null && { up=1; break; }
  done
  [ $up -eq 1 ] || { echo "RUN $tag: server never came up (see $log)"; return 1; }

  # fresh deterministic game; bones.dat is shared file state level gen
  # injects as entities - clear it so every run starts with the same inputs
  rm -f "$REPO/rundir/saves/bones.dat"
  local ok=0
  for try in 1 2 3; do
    "${NOPROXY[@]}" curl -s -m 90 "http://127.0.0.1:$port/debug/start_game?class=WARRIOR&difficulty=0&seed=$seed" > "$WORK/$tag.start.json"
    grep -q '"success":true' "$WORK/$tag.start.json" && { ok=1; break; }
    echo "RUN $tag: start_game attempt $try failed: $(head -c 200 "$WORK/$tag.start.json")"
    sleep 5
  done
  [ $ok -eq 1 ] || { echo "RUN $tag: start_game never succeeded"; return 1; }

  for i in $(seq 1 30); do
    sleep 2
    curl_get "$port" "/debug/run_lua" "code=local RPD = require 'scripts/lib/commonClasses' return RPD.Dungeon.level ~= nil and RPD.Dungeon.hero:valid()" \
      > "$WORK/$tag.ready"
    grep -q '"result":"true"' "$WORK/$tag.ready" && return 0
  done
  echo "RUN $tag: level never loaded, last probe: $(head -c 300 "$WORK/$tag.ready")"
  return 1
}

stop_run() {
  local tag=$1
  if [ -f "$WORK/$tag.pid" ]; then
    kill "$(cat "$WORK/$tag.pid")" 2>/dev/null
    sleep 2
    kill -9 "$(cat "$WORK/$tag.pid")" 2>/dev/null
    rm -f "$WORK/$tag.pid"
  fi
}

server_alive() { # port
  curl_get "$1" "/debug/get_recent_logs" > /dev/null 2>&1
}

activate_bot() { # port tag
  local port=$1 tag=$2
  # config + reset in ONE chunk: the bot module loads at boot (scene.lua
  # requires it) and its load-time reset() runs before DETCFG exists - only
  # an explicit reset after setting the global merges the overrides
  curl_get "$port" "/debug/run_lua" \
    "code=DETCFG = {targetDepth=$TARGET_DEPTH, hashEvery=$HASH_EVERY, perLevelBudget=$LEVEL_BUDGET, maxTicks=$MAX_TICKS} local dt = require 'scripts.userServices.detTestAi' dt.reset() return 'cfg'" \
    > "$WORK/$tag.cfg.json"
  grep -q '"result":"cfg"' "$WORK/$tag.cfg.json" || { echo "RUN $tag: DETCFG setup failed: $(head -c 200 "$WORK/$tag.cfg.json")"; return 1; }
  curl_get "$port" "/debug/run_lua" \
    "code=luajava.bindClass('com.watabou.noosa.Scene'):setMode('detTest') return 'on'" \
    > "$WORK/$tag.mode.json"
  grep -q '"result":"on"' "$WORK/$tag.mode.json" || { echo "RUN $tag: detTest activation failed: $(head -c 300 "$WORK/$tag.mode.json")"; return 1; }
  return 0
}

wait_done() { # port tag -> 0 when the bot reports completion
  # polled through run_lua (state read), NOT the get_recent_logs stream: the
  # queue holds only 100 messages and combat log spam would evict the marker
  # between polls
  local port=$1 tag=$2
  local waited=0
  while [ $waited -lt $DET_TIMEOUT_S ]; do
    sleep 5
    waited=$((waited + 5))
    curl_get "$port" "/debug/run_lua" \
      "code=local dt = require 'scripts.userServices.detTestAi' return tostring(dt.isDone())" \
      > "$WORK/$tag.done.json"
    grep -q '"result":"true"' "$WORK/$tag.done.json" && return 0
    if ! server_alive "$port"; then
      echo "RUN $tag: server died mid-soak (see $WORK/$tag.out)"
      return 1
    fi
  done
  echo "RUN $tag: bot never finished within ${DET_TIMEOUT_S}s"
  return 1
}

read_trace() { # port tag outfile
  local port=$1 tag=$2 out=$3
  curl_get "$port" "/debug/run_lua" \
    "code=local dt = require 'scripts.userServices.detTestAi' return dt.dumpTrace()" \
    > "$WORK/$tag.trace.json"
  python3 -I -c '
import json,sys
d=json.load(open(sys.argv[1]))
r=d.get("result",d.get("error","<no result>"))
open(sys.argv[2],"w").write(str(r))' "$WORK/$tag.trace.json" "$out"
}

max_depth() { # tracefile -> highest d= seen in the rows (0 when empty)
  local d
  d=$(grep -oE '\|d=[0-9]+' "$1" | cut -d= -f2 | sort -n | tail -1)
  echo "${d:-0}"
}

leaks() { # port -> outOfScopeDraws (absolute)
  local port=$1
  curl_get "$port" "/debug/get_dungeon_seed" > "$WORK/leaks.json"
  json_field "$WORK/leaks.json" outOfScopeDraws
}

FAIL_ALL=0

for SEED in "${SEEDS[@]}"; do
  echo "================ seed $SEED (target depth $TARGET_DEPTH)"
  SEED_FAIL=0
  local_port=$BASE_PORT
  for tag in r1 r2; do
    port=$((local_port++))
    echo "== run $tag (port $port)"
    start_run "$port" "$tag" "$SEED" || { stop_run "$tag"; SEED_FAIL=1; break; }
    LEAKS_BASE=$(leaks "$port")
    activate_bot "$port" "$tag" || { stop_run "$tag"; SEED_FAIL=1; break; }
    wait_done "$port" "$tag" || SEED_FAIL=1
    read_trace "$port" "$tag" "$WORK/$SEED.$tag.trace.txt"
    LEAKS_END=$(leaks "$port")
    # the bot itself draws nothing; any in-scope play that escapes the
    # deterministic scopes would show here (same guard as determinism_check)
    if [ $((LEAKS_END - LEAKS_BASE)) -ne 0 ]; then
      echo "leak:   $((LEAKS_END - LEAKS_BASE)) game-stream draws outside a deterministic scope during the soak"
      SEED_FAIL=1
    fi
    stop_run "$tag"
    echo "   rows=$(grep -c '|' "$WORK/$SEED.$tag.trace.txt") maxDepth=$(max_depth "$WORK/$SEED.$tag.trace.txt")"
    [ "$(max_depth "$WORK/$SEED.$tag.trace.txt")" -ge "$TARGET_DEPTH" ] || {
      echo "vacuous: run $tag never reached depth $TARGET_DEPTH (multi-level soak did not happen)"
      SEED_FAIL=1
    }
  done

  if [ $SEED_FAIL -eq 0 ]; then
    H1=$(sha256sum "$WORK/$SEED.r1.trace.txt" | cut -d' ' -f1)
    H2=$(sha256sum "$WORK/$SEED.r2.trace.txt" | cut -d' ' -f1)
    echo "twin:   r1=$H1"
    echo "        r2=$H2"
    if [ "$H1" != "$H2" ]; then
      echo "twin: MISMATCH"
      diff "$WORK/$SEED.r1.trace.txt" "$WORK/$SEED.r2.trace.txt" | head -10
      SEED_FAIL=1
    fi
  fi

  [ $SEED_FAIL -eq 0 ] && echo "SEED $SEED: PASS" || { echo "SEED $SEED: FAIL"; FAIL_ALL=1; }
done

if [ $FAIL_ALL -eq 0 ]; then
  echo "DET_SOAK: PASS"
  exit 0
else
  echo "DET_SOAK: FAIL"
  exit 1
fi
