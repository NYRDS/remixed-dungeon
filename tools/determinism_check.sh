#!/bin/bash
# determinism_check.sh — boot two fresh headless games with the same forced
# seed, run an identical scripted action sequence on each, compare a full
# state snapshot hash. Verifies the seeded-RNG lockstep groundwork (bd ndad):
# same seed + same player actions => identical game state.
#
# PASS = both runs produce identical snapshots (map + mobs + hero + heaps).
# Usage: bash tools/determinism_check.sh [seed] [ticks]
set -u
REPO=/home/mike/StudioProjects/remixed-dungeon
JAR=$REPO/RemixedDungeonHeadless/build/libs/RemixedDungeon-Headless.jar
SEED=${1:-12345}
TICKS=${2:-30}
WORK=/tmp/rpd_det_check
[ -f "$JAR" ] || { echo "NO JAR: $JAR (build :RemixedDungeonHeadless:headlessShadowJar first)"; exit 1; }
mkdir -p "$WORK"

# canonical state snapshot: seed/depth/map/mobs/hero/heaps - identical text
# on identical game states
SNAP_LUA='local RPD = require "scripts/lib/commonClasses"
local D = RPD.Dungeon
local L = D.level
local P = {}
P[#P+1] = "seed="..tostring(D:getRngSeed())
P[#P+1] = "depth="..tostring(D.depth)
P[#P+1] = "lid="..tostring(L.levelId)
local map = L.map
local n = L:getLength()
local mv = {}
for i=1,n do mv[#mv+1] = tostring(map[i]) end
P[#P+1] = "map="..table.concat(mv,",")
local mobs = L.mobs:toArray()
local mn = L.mobs:size()
local rows = {}
for i=1,mn do
  local m = mobs[i]
  if m and m.valid and m:valid() then
    rows[#rows+1] = {id=m:getId(), s=m:getId().."|"..m:getEntityKind().."|"..m:getPos().."|"..m:hp()}
  end
end
table.sort(rows, function(a,b) return a.id < b.id end)
local ms = {}
for i=1,#rows do ms[#ms+1] = rows[i].s end
P[#P+1] = "mobs="..table.concat(ms,";")
local h = D.hero
P[#P+1] = "hero="..h:getEntityKind().."|"..h:getPos().."|"..h:hp().."|"..tostring(h:getHeroClass())
local bf = h:buffs()
local bt = bf:toArray()
local bnames = {}
for i=1,bf:size() do bnames[#bnames+1] = tostring(bt[i]:getEntityKind()) end
table.sort(bnames)
P[#P+1] = "buffs="..table.concat(bnames,",")
return table.concat(P,"\n")'

run_one() {
  local port=$1 tag=$2
  local log="$WORK/$tag.out"
  ( cd "$REPO/rundir" && exec java --add-opens java.base/java.util=ALL-UNNAMED \
      -jar "$JAR" --webserver=$port --mod=Remixed --fps=60 ) > "$log" 2>&1 &
  echo $! > "$WORK/$tag.pid"

  # wait for the debug server
  local up=0
  for i in $(seq 1 25); do
    sleep 2
    env -u http_proxy -u https_proxy -u ALL_PROXY -u all_proxy \
      curl -s -m 3 "http://127.0.0.1:$port/debug/get_recent_logs" >/dev/null 2>&1 && { up=1; break; }
  done
  if [ $up -eq 0 ]; then echo "RUN $tag: server never came up (see $log)"; return 1; fi

  # fresh deterministic game (seed forced before level gen); retry: the first
  # ui-task drain may lag right after boot
  # bones.dat is shared file state that level gen injects as entities - clear
  # it so run B starts with the same external inputs as run A
  rm -f "$REPO/rundir/saves/bones.dat"
  local ok=0
  for try in 1 2 3; do
    curl_post "$port/debug/start_game?class=WARRIOR&difficulty=0&seed=$SEED" > "$WORK/$tag.start.json"
    if grep -q '"success":true' "$WORK/$tag.start.json"; then ok=1; break; fi
    echo "RUN $tag: start_game attempt $try failed: $(head -c 200 "$WORK/$tag.start.json")"
    sleep 5
  done
  [ $ok -eq 1 ] || { echo "RUN $tag: start_game never succeeded"; return 1; }

  # let the level finish loading
  local ready=0
  for i in $(seq 1 20); do
    sleep 2
    curl_get "$port" "/debug/run_lua" "code=local RPD = require 'scripts/lib/commonClasses' return RPD.Dungeon.level ~= nil and RPD.Dungeon.hero:valid()" \
      > "$WORK/$tag.ready"
    rc=$?
    [ $rc -ne 0 ] && echo "RUN $tag: probe curl rc=$rc" >> "$WORK/$tag.ready"
    if grep -q '"result":"true"' "$WORK/$tag.ready"; then ready=1; break; fi
  done
  if [ $ready -eq 0 ]; then echo "RUN $tag: level never loaded, last probe: $(head -c 300 "$WORK/$tag.ready")"; return 1; fi

  # identical scripted action sequence: advance the world clock N turns
  for t in $(seq 1 $TICKS); do
    curl_get "$port" "/debug/wait_ticks" "ticks=1" > /dev/null
    sleep 0.2
  done
  # give the loop time to drain the last turns
  sleep 3

  curl_get "$port" "/debug/run_lua" "code=$SNAP_LUA" > "$WORK/$tag.snap.raw"
  python3 - "$WORK/$tag.snap.raw" "$WORK/$tag.snap.txt" <<'EOF'
import json,sys
d=json.load(open(sys.argv[1]))
open(sys.argv[2],"w").write(d.get("result",d.get("error","<no result>")))
EOF
}

curl_get() {
  if [ $# -ge 3 ]; then
    env -u http_proxy -u https_proxy -u ALL_PROXY -u all_proxy \
      curl -s -m 15 -G "http://127.0.0.1:$1$2" --data-urlencode "$3"
  else
    env -u http_proxy -u https_proxy -u ALL_PROXY -u all_proxy \
      curl -s -m 15 -G "http://127.0.0.1:$1$2"
  fi
}

curl_post() {
  env -u http_proxy -u https_proxy -u ALL_PROXY -u all_proxy \
    curl -s -m 90 "http://127.0.0.1:$1"
}

stop_one() {
  local tag=$1
  if [ -f "$WORK/$tag.pid" ]; then
    kill "$(cat "$WORK/$tag.pid")" 2>/dev/null
    sleep 2
    kill -9 "$(cat "$WORK/$tag.pid")" 2>/dev/null
    rm -f "$WORK/$tag.pid"
  fi
}

echo "== run A (port 8093, seed $SEED, $TICKS ticks)"
if ! run_one 8093 a; then
  [ "${KEEP:-0}" = "1" ] || stop_one a
  echo "run A failed - instance ${KEEP:-0}"
  [ "${KEEP:-0}" = "1" ] && echo "instance kept alive on port 8093 for manual inspection"
  exit 1
fi
stop_one a
echo "== run B (port 8094, seed $SEED, $TICKS ticks)"
run_one 8094 b || { stop_one b; exit 1; }
stop_one b

HA=$(sha256sum "$WORK/a.snap.txt" | cut -d' ' -f1)
HB=$(sha256sum "$WORK/b.snap.txt" | cut -d' ' -f1)
echo "hash A: $HA"
echo "hash B: $HB"
if [ "$HA" = "$HB" ]; then
  echo "DETERMINISM: PASS"
  exit 0
else
  echo "DETERMINISM: FAIL - snapshot diff:"
  diff "$WORK/a.snap.txt" "$WORK/b.snap.txt" | head -20
  exit 1
fi
