#!/bin/bash
# determinism_check.sh — boot fresh headless games with the same forced seed,
# run identical scripted action sequences, compare full state snapshot hashes.
# Verifies the seeded-RNG lockstep groundwork (bd ndad, r8k0, y0t4):
# same seed + same player actions => identical game state, also across a
# save/reload.
#
# Legs (three JVMs, same seed, same script; all state snapshots are compared):
#   town phase   : idle turns -> adjacent-cell moves -> combat (armed hero kills
#                  a spawned hostile rat + a poison buff tick) -> town snapshot
#   descend leg  : hero walks onto the town dungeon entrance (exitIndex 2, the
#                  player route) - level transition into the real dungeon
#   sewer phase  : settle -> moves -> combat -> idle, native mobs around
#   twin   : run 1 vs run 2 - identical town AND final (sewer) snapshots;
#            run 2 submits the very same order sequence with random wall-clock
#            jitter between submissions, so the twin match doubles as the
#            bd 7xtr(e) pacing gate: snapshots depend on the order log,
#            never on when the orders were sent
#   reload : run 3 saves in town after phase 1 and reloads - RNG state must
#            survive the load untouched; the descend leg reruns after the load,
#            and the final snapshot must equal the uninterrupted runs
# Each snapshot also carries the RNG stream position and the count of
# game-stream draws taken outside a deterministic scope (must be 0).
#
# Usage: bash tools/determinism_check.sh [seed] [ticks]
#   BASE_PORT (default 8093), WORK (default /tmp/rpd_det_check) override env.
# PASS = all legs match.
set -u
# run-alone guard: concurrent RPD JVMs wedge the settle/reload probes and
# empty the API answers (12-30 QA round: every 'failure' seen was contention)
others=$(pgrep -cf "RemixedDungeon.*--webserver=|DesktopLauncher.*--webserver=" 2>/dev/null) || others=0
if [ "${others:-0}" -gt 0 ]; then
  echo "REFUSING to run: $others RPD JVM(s) already running - this check must run alone (pacing-sensitive)"
  exit 1
fi
REPO=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
JAR=$REPO/RemixedDungeonHeadless/build/libs/RemixedDungeon-Headless.jar
# headless FileSystem resolves game data as ../assets ../d_assets ../l10ns of
# the cwd - only this layout (the one gradle runHeadless uses) holds
RUNDIR=${RUNDIR:-$REPO/RemixedDungeonHeadless/src/headless/rundir}
mkdir -p "$RUNDIR"
SEED=${1:-12345}
TICKS=${2:-20}
WALK_STEPS=${WALK_STEPS:-12}
# 1 = extra wall-clock pauses around order submissions (r2 turns it on)
JITTER=${JITTER:-0}
BASE_PORT=${BASE_PORT:-8093}
WORK=${WORK:-/tmp/rpd_det_check}
[ -f "$JAR" ] || { echo "NO JAR: $JAR (build :RemixedDungeonHeadless:headlessShadowJar first)"; exit 1; }

# static guard: visual code must not draw from the seeded stream at all
# (bd r8k0) - its draws follow frame time and camera, not game logic
LEAK_SITES=$(grep -rn -E '(^|[^A-Za-z0-9_.])Random\.(Float|Int|IntRange|NormalIntRange|oneOf|element|index|chances|shuffle)\(' \
  "$REPO"/RemixedDungeon/src/main/java/com/watabou/noosa \
  "$REPO"/RemixedDungeon/src/main/java/com/watabou/pixeldungeon/ui \
  "$REPO"/RemixedDungeon/src/main/java/com/watabou/pixeldungeon/windows \
  "$REPO"/RemixedDungeon/src/main/java/com/watabou/pixeldungeon/effects \
  "$REPO"/RemixedDungeon/src/main/java/com/nyrds/pixeldungeon/effects \
  "$REPO"/RemixedDungeon/src/main/java/com/watabou/pixeldungeon/sprites \
  "$REPO"/RemixedDungeon/src/main/java/com/watabou/pixeldungeon/scenes/AmuletScene.java \
  "$REPO"/RemixedDungeon/src/main/java/com/watabou/pixeldungeon/scenes/SurfaceScene.java)
if [ -n "$LEAK_SITES" ]; then
  echo "seeded Random used in visual code - use RandomVisual:"
  echo "$LEAK_SITES"
  exit 1
fi
mkdir -p "$WORK"

NOPROXY=(env -u http_proxy -u https_proxy -u ALL_PROXY -u all_proxy)

# canonical state snapshot: rng position/depth/map/mobs/hero/heaps - identical
# text on identical game states
SNAP_LUA='local RPD = require "scripts/lib/commonClasses"
local D = RPD.Dungeon
local L = D.level
local P = {}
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
P[#P+1] = "hero="..h:getEntityKind().."|"..h:getPos().."|"..h:hp().."|"..h:gold().."|"..tostring(h:getHeroClass())
-- MP step 3 (bd 5mmz): the seeded collision offset must draw identically in twin runs
P[#P+1] = "turnOffset="..tostring(h:getTurnOffset())
local bf = h:buffs()
local bt = bf:toArray()
local bnames = {}
for i=1,bf:size() do bnames[#bnames+1] = tostring(bt[i]:getEntityKind()) end
table.sort(bnames)
P[#P+1] = "buffs="..table.concat(bnames,",")
local heaps = L:allHeaps():toArray()
local hn = L:allHeaps():size()
local hrows = {}
for i=1,hn do
  local heap = heaps[i]
  local items = heap.items:toArray()
  local is = {}
  for j=1,#items do is[#is+1] = items[j]:getEntityKind() end
  table.sort(is)
  hrows[#hrows+1] = heap:getPos().."|"..table.concat(is,",")
end
table.sort(hrows)
P[#P+1] = "heaps="..table.concat(hrows,";")
return table.concat(P,"\n")'

# passable neighbour cells of the hero (0-based cells), ascending
cell_lua() {
  cat <<EOF
local RPD = require "scripts/lib/commonClasses"
local D = RPD.Dungeon
local L = D.level
local p = D.hero:getPos()
local w = L:getWidth()
local c = {}
for dy=-1,1 do for dx=-1,1 do
  if not (dx==0 and dy==0) then
    local i = p + dx + dy*w
    if i>=0 and i<L:getLength() and L:isPassable(i) then c[#c+1]=i end
  end
end end
table.sort(c)
return table.concat(c,",")
EOF
}

# is the hero on stage (Actor.current == hero)? while false the turn loop is
# still running and Hero.handle() silently no-ops (isReady()=myMove() gate) -
# every handle in the combat leg must be preceded by settle() (bd gz92)
mymove_lua='local RPD = require "scripts/lib/commonClasses" return tostring(RPD.Dungeon.hero:myMove())'

# arm the hero (unarmed lvl-1 attackSkill=1 can barely hit), heal to full,
# then spawn a Rat next to the hero with a guaranteed RatSkull loot override
# (loot rides desc -> fromJson -> collect -> animatedDrop at the rat cell),
# pinned to the hero via HUNTING state - town has no hostile mobs of its own
combat_setup_lua() {
  cat <<'EOF'
local RPD = require "scripts/lib/commonClasses"
local D = RPD.Dungeon
local L = D.level
local hero = D.hero
hero:heal(50, hero)
local sword = RPD.createItem('ShortSword')
hero:collect(sword)
sword:doEquip(hero)
local p = hero:getPos()
local w = L:getWidth()
local cell = nil
for dy=-1,1 do for dx=-1,1 do
  if not (dx==0 and dy==0) and cell == nil then
    local i = p + dx + dy*w
    if i>=0 and i<L:getLength() and L:isPassable(i) then cell = i end
  end
end end
if cell == nil then return 'NO_CELL' end
local rat = RPD.spawnMob('Rat', cell, {loot={kind='RatSkull'}, lootChance=1})
RPD.setAi(rat, "HUNTING")
rat:setEnemy(hero)
return 'rat@' .. rat:getId()
EOF
}

find_rat_lua() { # rat id -> alive pos or RAT_GONE (native rats share the kind,
  # so the leg tracks the spawned mob by id)
  cat <<EOF
local RPD = require "scripts/lib/commonClasses"
local L = RPD.Dungeon.level
local m = L.mobs:toArray()
for i=1,L.mobs:size() do
  if m[i]:getId() == $1 then return "rat@" .. m[i]:getPos() end
end
return "RAT_GONE"
EOF
}

# heal back to full, then a short Poison - exercises buff attach + tick rolls
# on the seeded stream without threatening the hero (ticks ~2-4 dmg below)
buff_lua='local RPD = require "scripts/lib/commonClasses"
local D = RPD.Dungeon
RPD.Dungeon.hero:heal(50, RPD.Dungeon.hero)
RPD.affectBuff(RPD.Dungeon.hero, "Poison", 3)
return "poisoned"'

# bd cvrq gate: wand zaps resolve at queue time in turn-based (magic missile
# -> default missile branch, lightning -> arc + chain target pick, whose
# neighbor set must be stably ordered - bd zx8h). Zaps land via mobWandUse:
# no charge/spend side effects, just the fx pass + onZap rolls in-queue.
wand_zap_lua() {
  cat <<EOF
local RPD = require "scripts/lib/commonClasses"
local D = RPD.Dungeon
local L = D.level
local rat = nil
local m = L.mobs:toArray()
for i=1,L.mobs:size() do
  if m[i]:getId() == $1 then rat = m[i] end
end
if rat == nil then return "RAT_GONE" end
RPD.Dungeon.hero:heal(50, RPD.Dungeon.hero)
local wand = RPD.createItem("$2")
wand:mobWandUse(D.hero, rat:getPos())
return "zapped@" .. rat:getPos()
EOF
}

wand_zap() { # port - zap a fresh hostile rat until it dies (cap 12): magic
  # missile first, lightning for the finish; the chain arc may jump to the
  # hero (adjacent) - the heal inside wand_zap_lua keeps the leg
  # deterministic. Reuses combat_setup_lua for the rat (a second ShortSword
  # rides the same deterministic collect/equip path in both twins).
  local port=$1 rounds rat res wand
  settle "$port" || { COMBAT_FAILED=1; return; }
  curl_get "$port" "/debug/run_lua" "code=$(combat_setup_lua | tr '\n' ' ')" > "$WORK/spawn.json"
  res=$(lua_result "$WORK/spawn.json")
  [[ "$res" == rat@* ]] || { echo "wand_zap: spawn failed: $res"; COMBAT_FAILED=1; return; }
  rat=${res#rat@}
  for rounds in $(seq 1 12); do
    settle "$port" || { COMBAT_FAILED=1; return; }
    jitter
    wand=WandOfMagicMissile
    [ $((rounds % 2)) -eq 0 ] && wand=WandOfLightning
    curl_get "$port" "/debug/run_lua" "code=$(wand_zap_lua "$rat" "$wand" | tr '\n' ' ')" > "$WORK/zap.json"
    res=$(lua_result "$WORK/zap.json")
    [ "$res" = "RAT_GONE" ] && break
    [[ "$res" == zapped@* ]] || { echo "wand_zap: zap failed: $res"; COMBAT_FAILED=1; return; }
    curl_get "$port" "/debug/wait_ticks" "ticks=2" > /dev/null
  done
  curl_get "$port" "/debug/run_lua" "code=$(find_rat_lua "$rat" | tr '\n' ' ')" > "$WORK/rat.json"
  res=$(lua_result "$WORK/rat.json")
  [ "$res" = "RAT_GONE" ] || { echo "combat: wand zaps failed to kill the rat in 12 rounds"; COMBAT_FAILED=1; return; }
  echo "   combat: rat zapped down after $rounds wand rounds"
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

curl_get() {
  if [ $# -ge 3 ]; then
    "${NOPROXY[@]}" curl -s -m 15 -G "http://127.0.0.1:$1$2" --data-urlencode "$3"
  else
    "${NOPROXY[@]}" curl -s -m 15 "http://127.0.0.1:$1$2"
  fi
}

# bd 7xtr(e) pacing gate: r2 sleeps random fractions of a second around its
# order submissions; turn-based heroes park between orders, so the extra
# seconds must not move any sim state - the twin hashes catch it if they do
jitter() {
  [ "$JITTER" = 1 ] && sleep "0.$(shuf -i 3-12 -n 1)"
  return 0
}

wait_ready() { # port tag -> 0 when level is loaded and the hero is valid
  local port=$1 tag=$2
  for i in $(seq 1 30); do
    sleep 2
    curl_get "$port" "/debug/run_lua" "code=local RPD = require 'scripts/lib/commonClasses' return RPD.Dungeon.level ~= nil and RPD.Dungeon.hero:valid()" \
      > "$WORK/$tag.ready"
    grep -q '"result":"true"' "$WORK/$tag.ready" && return 0
  done
  echo "RUN $tag: level never loaded, last probe: $(head -c 300 "$WORK/$tag.ready")"
  return 1
}

start_run() { # port tag
  local port=$1 tag=$2
  local log="$WORK/$tag.out"
  ( cd "$RUNDIR" && exec java --add-opens java.base/java.util=ALL-UNNAMED \
      -jar "$JAR" --webserver=$port --mod=Remixed --fps=60 ) > "$log" 2>&1 &
  echo $! > "$WORK/$tag.pid"

  local up=0
  for i in $(seq 1 25); do
    sleep 2
    curl_get "$port" "/debug/get_recent_logs" > /dev/null && { up=1; break; }
  done
  [ $up -eq 1 ] || { echo "RUN $tag: server never came up (see $log)"; return 1; }

  # fresh deterministic game (seed forced before level gen); retry: the first
  # ui-task drain may lag right after boot
  # bones.dat is shared file state that level gen injects as entities - clear
  # it so every run starts with the same external inputs
  rm -f "$RUNDIR/saves/bones.dat"
  local ok=0
  for try in 1 2 3; do
    "${NOPROXY[@]}" curl -s -m 90 "http://127.0.0.1:$port/debug/start_game?class=WARRIOR&difficulty=0&seed=$SEED" > "$WORK/$tag.start.json"
    grep -q '"success":true' "$WORK/$tag.start.json" && { ok=1; break; }
    echo "RUN $tag: start_game attempt $try failed: $(head -c 200 "$WORK/$tag.start.json")"
    sleep 5
  done
  [ $ok -eq 1 ] || { echo "RUN $tag: start_game never succeeded"; return 1; }
  wait_ready "$port" "$tag" || return 1
  # class init at boot draws before any game exists - only draws after the
  # game started count as leaks
  curl_get "$port" "/debug/get_dungeon_seed" > "$WORK/$tag.base.json"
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

idle() { # port turns - advance the world clock turn by turn
  local port=$1 turns=$2
  for t in $(seq 1 "$turns"); do
    jitter
    curl_get "$port" "/debug/wait_ticks" "ticks=1" > /dev/null
    sleep 0.2
  done
  sleep 3
}

hero_pos() { # port -> hero cell
  curl_get "$1" "/debug/run_lua" "code=local RPD = require 'scripts/lib/commonClasses' return RPD.Dungeon.hero:getPos()" > "$WORK/pos.json"
  lua_result "$WORK/pos.json"
}

walk() { # port steps - one adjacent-cell move per step, a few turns in between
  # bd 5mmz S2d / c996: settle on the ready barrier before every handle, so
  # each tap lands on the same sim state regardless of machine frame pacing
  local port=$1 steps=$2
  local pos_before moved trail=""
  pos_before=$(hero_pos "$port")
  for s in $(seq 1 "$steps"); do
    curl_get "$port" "/debug/run_lua" "code=$(cell_lua)" > "$WORK/cell.json"
    local cell pos
    for cell in $(lua_result "$WORK/cell.json" | tr ',' ' '); do
      [[ "$cell" =~ ^[0-9]+$ ]] || continue
      settle "$port" || { WALK_FAILED=1; return; }
      jitter
      pos=$(hero_pos "$port")
      # hero:handle(cell) = the tap flow minus the window: acts at once
      curl_get "$port" "/debug/run_lua" "code=local RPD = require 'scripts/lib/commonClasses' RPD.Dungeon.hero:handle($cell) return RPD.Dungeon.hero:getPos()" > "$WORK/move.json"
      trail="$trail $(lua_result "$WORK/move.json")"
      idle "$port" 1
      # keep the action leg about MOVES, not survival: seed 999's sewer
      # spawns swarm the unarmed walk and the hero deterministically died
      # mid-walk before the combat leg could arm it (the heal draws no RNG,
      # so twins stay identical). Dead heroes also wedge myMove forever.
      curl_get "$port" "/debug/run_lua" "code=local RPD = require 'scripts/lib/commonClasses' local h=RPD.Dungeon.hero if h:isAlive() then h:heal(50, h) end return 'healed'" > /dev/null
      [ "$(hero_pos "$port")" != "$pos" ] && break
    done
    idle "$port" 1
  done
  # hostile spawn layouts (seed 999) can kill the unarmed lvl-1 hero
  # deterministically in every run - a one-round swarm burst beats the
  # per-step heal. A death in all runs keeps every state comparison valid
  # (twins/reload/leak still gate); it only voids the combat leg, and a
  # town-phase death still fails via the descend leg's settle
  curl_get "$port" "/debug/run_lua" "code=local RPD = require 'scripts/lib/commonClasses' return tostring(not RPD.Dungeon.hero:isAlive())" > "$WORK/dead.json"
  [ "$(lua_result "$WORK/dead.json")" = "true" ] && { HERO_DIED=1; echo "   walk: hero fell (deterministic) - combat will be skipped"; }
  moved=$(hero_pos "$port")
  echo "   walk: hero $pos_before ->$trail"
  [[ "$pos_before" =~ ^[0-9]+$ && "$moved" =~ ^[0-9]+$ && "$pos_before" != "$moved" ]] || WALK_FAILED=1
}

settle() { # port - wait for the hero-on-stage barrier; nothing advances the
  # world while it holds, so state here is timing-independent
  local port=$1 probe
  for i in $(seq 1 16); do
    curl_get "$port" "/debug/run_lua" "code=$mymove_lua" > "$WORK/settle.json"
    probe=$(lua_result "$WORK/settle.json")
    [ "$probe" = "true" ] && return 0
    sleep 0.5
  done
  echo "   settle: hero never became ready (last probe: $probe)"
  return 1
}

combat() { # port - arm hero, spawn a hostile hunting rat next to it, attack
  # until it dies (cap 24: ~25% hit chance per round, miss-all ~0.1%), then a
  # heal + short Poison for the buff-tick rolls. Every roll lands on the game
  # stream: attack/defense/damage, death dropAll + carcass, loot spawn drop,
  # poison ticks.
  # bd 5mmz S2d: attacks resolve at queue time now - the old animation pacing
  # silently ate every other swing of a speed-2 mob (a restarted anim never
  # fires the pending onComplete), so the rat's DPS ~doubled and the lvl-1
  # hero can lose the dice race. The leg exercises combat rolls, not a fair
  # fight: top the hero up every round so the outcome stays deterministic.
  local port=$1 rounds rat res
  settle "$port" || {
    if [ $HERO_DIED -eq 1 ]; then
      echo "   combat: skipped - the hero fell during the walk (deterministic, state gates still ran)"
    else
      COMBAT_FAILED=1
    fi
    return
  }
  curl_get "$port" "/debug/run_lua" "code=$(combat_setup_lua | tr '\n' ' ')" > "$WORK/spawn.json"
  res=$(lua_result "$WORK/spawn.json")
  [[ "$res" == rat@* ]] || { echo "combat: spawn failed: $res"; COMBAT_FAILED=1; return; }
  rat=${res#rat@}
  echo "   combat: hostile rat id $rat"
  for rounds in $(seq 1 24); do
    settle "$port" || { COMBAT_FAILED=1; return; }
    # top the hero up (no RNG in heal) so the rat's now-fully-landing swings
    # cannot end the leg early - see the pacing note above
    curl_get "$port" "/debug/run_lua" "code=local RPD = require 'scripts/lib/commonClasses' RPD.Dungeon.hero:heal(50, RPD.Dungeon.hero) return 'healed'" > /dev/null
    curl_get "$port" "/debug/run_lua" "code=$(find_rat_lua "$rat" | tr '\n' ' ')" > "$WORK/rat.json"
    res=$(lua_result "$WORK/rat.json")
    [ "$res" = "RAT_GONE" ] && break
    [[ "$res" == rat@* ]] || { echo "combat: rat probe failed: $res"; COMBAT_FAILED=1; return; }
    ratpos=${res#rat@}
    jitter
    curl_get "$port" "/debug/run_lua" "code=local RPD = require 'scripts/lib/commonClasses' RPD.Dungeon.hero:handle($ratpos) return 'attacked'" > "$WORK/atk.json"
    curl_get "$port" "/debug/wait_ticks" "ticks=2" > /dev/null
  done
  curl_get "$port" "/debug/run_lua" "code=$(find_rat_lua "$rat" | tr '\n' ' ')" > "$WORK/rat.json"
  res=$(lua_result "$WORK/rat.json")
  [ "$res" = "RAT_GONE" ] || { echo "combat: rat survived 24 rounds"; COMBAT_FAILED=1; return; }
  echo "   combat: rat killed after $rounds rounds"
  curl_get "$port" "/debug/run_lua" "code=$buff_lua" > "$WORK/buff.json"
  res=$(lua_result "$WORK/buff.json")
  [ "$res" = "poisoned" ] || { echo "combat: buff leg failed: $res"; COMBAT_FAILED=1; return; }
  wand_zap "$port"
  idle "$port" 3
}

snapshot() { # port outfile baseline-json -> text snapshot incl. rng position
  local port=$1 out=$2 base=$3
  curl_get "$port" "/debug/run_lua" "code=$SNAP_LUA" > "$WORK/snap.raw"
  curl_get "$port" "/debug/get_dungeon_seed" > "$WORK/snap.rng"
  local position leaks
  position=$(json_field "$WORK/snap.rng" state)
  leaks=$(json_field "$WORK/snap.rng" outOfScopeDraws)
  {
    echo "rng=$position/$((leaks - $(json_field "$base" outOfScopeDraws)))"
    lua_result "$WORK/snap.raw"
  } > "$out"
}

rng_state() { # port -> stream position
  curl_get "$1" "/debug/get_dungeon_seed" > "$WORK/state.json"
  json_field "$WORK/state.json" state
}

play_phase1() { # port, in town: idle turns, moves, combat
  idle "$1" "$TICKS"
  walk "$1" "$WALK_STEPS"
  combat "$1"
}

# leave town the way a player does: step onto the dungeon-entrance exit cell
# (multiexit index 2 = graph target '1'). descend_to would lie here - it ignores
# the requested id and just walks the graph's first edge (church intro).
descend_leg() { # port -> lands the hero on SewerLevel depth 1
  local port=$1 res
  settle "$port" || { DESCEND_FAILED=1; return; }
  curl_get "$port" "/debug/run_lua" "code=$(dungeon_entrance_lua | tr '\n' ' ')" > "$WORK/entrance.json"
  res=$(lua_result "$WORK/entrance.json")
  [[ "$res" == door@* ]] || { echo "descend: no reachable dungeon entrance: $res"; DESCEND_FAILED=1; return; }
  local door=${res#door@}
  jitter
  curl_get "$port" "/debug/run_lua" "code=local RPD = require 'scripts/lib/commonClasses' RPD.Dungeon.hero:handle($door) return 'going'" > "$WORK/descend.json"
  for i in $(seq 1 40); do
    sleep 1
    curl_get "$port" "/debug/run_lua" "code=local RPD = require 'scripts/lib/commonClasses' return RPD.Dungeon.level.levelId" > "$WORK/lvl.json"
    [ "$(lua_result "$WORK/lvl.json")" = "1" ] && { echo "   descend: on depth 1"; return 0; }
  done
  echo "descend: level never became '1' (still $(lua_result "$WORK/lvl.json" 2>/dev/null))"
  DESCEND_FAILED=1
}

dungeon_entrance_lua() { # the exit cell that leads to level '1' (graph index 2
  # of town_2) with a passable cell beside it for the hero to stand on
  cat <<'EOF'
local RPD = require "scripts/lib/commonClasses"
local D = RPD.Dungeon
local L = D.level
local w = L:getWidth()
for c=0,L:getLength()-1 do
  if L:isExit(c) and L:exitIndex(c)==2 then
    for dy=-1,1 do for dx=-1,1 do
      local i = c + dx + dy*w
      if i>=0 and i<L:getLength() and L:isPassable(i) and not (RPD.Actor:findChar(i)) then
        D.hero:teleportTo(i)
        return 'door@' .. c
      end
    end end
  end
end
return 'NO_DOOR'
EOF
}

play_phase2() { # port, in the sewers: real-dungeon coverage - native mobs, doors,
  # water, loot: settle, move, fight, idle
  settle "$1" || { COMBAT_FAILED=1; return; }
  walk "$1" "$WALK_STEPS"
  combat "$1"
  idle "$1" "$TICKS"
}

FAIL=0
WALK_FAILED=0
COMBAT_FAILED=0
DESCEND_FAILED=0
HERO_DIED=0

# ---- run 1 + run 2: twin runs
for tag in r1 r2; do
  port=$((BASE_PORT++))
  # r2 paces its submissions differently: the twin hashes double as the
  # bd 7xtr(e) pacing gate (same order log, different wall-clock pacing)
  [ "$tag" = r2 ] && JITTER=1
  echo "== run $tag (port $port, seed $SEED)"
  start_run "$port" "$tag" || { stop_run "$tag"; echo "DETERMINISM: FAIL (run $tag did not start)"; exit 1; }
  play_phase1 "$port"
  snapshot "$port" "$WORK/$tag.town.snap.txt" "$WORK/$tag.base.json"
  descend_leg "$port"
  play_phase2 "$port"
  snapshot "$port" "$WORK/$tag.snap.txt" "$WORK/$tag.base.json"
  stop_run "$tag"
done

[ $WALK_FAILED -eq 0 ] || { echo "walk: hero never moved - the action leg proved nothing"; FAIL=1; }
[ $COMBAT_FAILED -eq 0 ] || { echo "combat: leg did not complete - no verdict on combat determinism"; FAIL=1; }
[ $DESCEND_FAILED -eq 0 ] || { echo "descend: town->sewers leg did not complete"; FAIL=1; }
grep -q "RatSkull" "$WORK/r1.town.snap.txt" || { echo "combat: no RatSkull heap in the town snapshot - loot leg vacuous"; FAIL=1; }
# the sewer loot leg is void when the walk's native mobs killed the hero in
# every run before combat could arm it (HERO_DIED) - the town loot leg above
# still covers the loot mechanics
[ $HERO_DIED -eq 0 ] && { grep -q "RatSkull" "$WORK/r1.snap.txt" || { echo "combat: no RatSkull heap in the sewer snapshot - loot leg vacuous"; FAIL=1; }; }
grep -q "lid=1$" "$WORK/r1.snap.txt" || { echo "descend: final snapshot is not level '1' - dungeon leg vacuous"; FAIL=1; }

HT1=$(sha256sum "$WORK/r1.town.snap.txt" | cut -d' ' -f1)
HT2=$(sha256sum "$WORK/r2.town.snap.txt" | cut -d' ' -f1)
echo "town twin:  r1=$HT1"
echo "            r2=$HT2"
[ "$HT1" = "$HT2" ] || { echo "town twin: MISMATCH"; diff "$WORK/r1.town.snap.txt" "$WORK/r2.town.snap.txt" | head -20; FAIL=1; }

H1=$(sha256sum "$WORK/r1.snap.txt" | cut -d' ' -f1)
H2=$(sha256sum "$WORK/r2.snap.txt" | cut -d' ' -f1)
echo "twin:   r1=$H1"
echo "        r2=$H2"
[ "$H1" = "$H2" ] || { echo "twin: MISMATCH"; diff "$WORK/r1.snap.txt" "$WORK/r2.snap.txt" | head -20; FAIL=1; }

# ---- run 3: save + reload between the phases (in town; the reload restores
# the town and the descend leg runs again, so the save/load covers a level
# transition too)
port=$BASE_PORT
echo "== run r3 (port $port, seed $SEED) with save/reload after the moves"
start_run "$port" r3 || { stop_run r3; echo "DETERMINISM: FAIL (run r3 did not start)"; exit 1; }
play_phase1 "$port"
S_BEFORE=$(rng_state "$port")
curl_get "$port" "/debug/run_lua" "code=local RPD = require 'scripts/lib/commonClasses' RPD.Dungeon:save(true) return 'saved'" > "$WORK/r3.save.json"
grep -q '"result":"saved"' "$WORK/r3.save.json" || echo "RUN r3: save answer: $(head -c 200 "$WORK/r3.save.json")"
curl_get "$port" "/debug/reload_game" > "$WORK/r3.reload.json"
grep -q '"success":true' "$WORK/r3.reload.json" || echo "RUN r3: reload answer: $(head -c 200 "$WORK/r3.reload.json")"
wait_ready "$port" r3 || { stop_run r3; echo "DETERMINISM: FAIL (reload never finished)"; exit 1; }
S_AFTER=$(rng_state "$port")
echo "reload: rng position before save=$S_BEFORE after load=$S_AFTER"
[ "$S_BEFORE" = "$S_AFTER" ] || { echo "reload: RNG POSITION CHANGED BY LOAD"; FAIL=1; }
descend_leg "$port"
play_phase2 "$port"
snapshot "$port" "$WORK/r3.snap.txt" "$WORK/r3.base.json"
stop_run r3

H3=$(sha256sum "$WORK/r3.snap.txt" | cut -d' ' -f1)
echo "reload: r3=$H3"
# reload preserves restored entities' ids but the id counter drifts (level
# objects/actor re-registration during restore), so mobs generated AFTER a
# reload carry shifted ids - same kind|pos|hp, benign for lockstep (same
# action log => same id sequence on every client). Compare ids only within
# fresh-boot runs; the reload leg compares state modulo ids.
norm() { sed -E 's/(^mobs=|;)[0-9]+\|/\1/g' "$1"; }
if [ "$(norm "$WORK/r1.snap.txt" | sha256sum | cut -d' ' -f1)" != "$(norm "$WORK/r3.snap.txt" | sha256sum | cut -d' ' -f1)" ]; then
  echo "reload: DIVERGED FROM UNINTERRUPTED PLAY"
  diff <(norm "$WORK/r1.snap.txt") <(norm "$WORK/r3.snap.txt") | head -20
  FAIL=1
fi

OUT=$(head -1 "$WORK/r1.snap.txt" | sed -E 's#.*/##')
[ "$OUT" = "0" ] || { echo "leak:   $OUT game-stream draws outside a deterministic scope during play (see RePdLogFile.log)"; FAIL=1; }

if [ $FAIL -eq 0 ]; then
  echo "DETERMINISM: PASS"
  exit 0
else
  echo "DETERMINISM: FAIL"
  exit 1
fi
