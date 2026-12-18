#!/bin/bash
# sewer_pilot_probe.sh — targeted verification of the scripted Sewer kinds
# (bd 0p9e slice 2 pilot): boots the headless build, starts a run, then
# force-hops to level 1 (SewerLevel -> ScriptedLevel anchor) and level 5
# (SewerBossLevel anchor), asserting per level:
#   - the level loads (levelId + levelKind tag correct)
#   - the kind script loaded (water/grass Patch painted: WATER terrain on map)
#   - decorate ran (WALL_DECO / EMPTY_DECO present on level 1)
#   - visuals emitters (WaterSink count via scene) - implicit: no errors
#   - save+restore roundtrip: hop away, hop back, kind tag survives
set -u
REPO=/home/mike/StudioProjects/remixed-dungeon
JAR=${1:-$REPO/RemixedDungeonHeadless/build/libs/RemixedDungeon-Headless.jar}
PORT=${PORT:-11677}
WORK=${WORK:-/tmp/rpd_sewer_probe}
DURATION=${DURATION:-25}

export NO_PROXY='*' no_proxy='*'
NOPROXY=(env -u http_proxy -u https_proxy -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY -u all_proxy)
curl_get() { "${NOPROXY[@]}" curl -s -m 20 "http://127.0.0.1:$PORT$1"; }
lua_eval() { "${NOPROXY[@]}" curl -s -m 30 -G "http://127.0.0.1:$PORT/debug/lua_eval" --data-urlencode "code=$1"; }

rm -rf "$WORK"
mkdir -p "$WORK"
cp -rf "$REPO/rundir/." "$WORK/" 2>/dev/null
rm -rf "$WORK/saves" "$WORK/mods/RePdLogFile.log"
mkdir -p "$WORK/saves"

( cd "$WORK" && exec java --add-opens java.base/java.util=ALL-UNNAMED \
    -jar "$JAR" --webserver=$PORT --fps=60 ) > "$WORK/boot.out" 2>&1 &
PID=$!
trap 'kill $PID 2>/dev/null; sleep 2; kill -9 $PID 2>/dev/null' EXIT

up=0
for i in $(seq 1 25); do
  sleep 3
  curl_get "/debug/get_recent_logs" >/dev/null 2>&1 && { up=1; break; }
done
[ $up -eq 1 ] || { echo "FAIL: server never came up"; tail -20 "$WORK/boot.out"; exit 1; }
echo "server up"

lua_eval 'local Scene=luajava.bindClass("com.watabou.noosa.Scene"); Scene:setMode("levelsTest"); return "ok"' > /dev/null
for i in $(seq 1 20); do
  sleep 3
  if lua_eval 'local RPD=require "scripts.lib.commonClasses" return RPD.Dungeon.hero ~= nil and RPD.Dungeon.hero:valid()' | grep -q '"result":"true"'; then break; fi
done
echo "game started"

# park the bot: std mode keeps game ticks but stops the sweep hops racing us
lua_eval 'local Scene=luajava.bindClass("com.watabou.noosa.Scene"); Scene:setMode("std"); return "ok"' > /dev/null

probe() { # probe <label> <lua>
  local label="$1" lua="$2" res
  res=$(lua_eval "$lua")
  echo "[$label] $res"
}

# --- level 1: SewerLevel anchor ---
lua_eval 'local GC=luajava.bindClass("com.nyrds.pixeldungeon.utils.GameControl"); GC:changeLevel("1"); return "ok"' > /dev/null
sleep "$DURATION"

probe "level1-identity" 'local RPD=require "scripts.lib.commonClasses" local l=RPD.Dungeon.level return tostring(l.levelId).."/"..tostring(l:levelKind())'
probe "level1-water" 'local RPD=require "scripts.lib.commonClasses" local l=RPD.Dungeon.level local n=0 for c=0,l:getLength()-1 do if l:getTile(c)==63 then n=n+1 end end return tostring(n)'
probe "level1-deco" 'local RPD=require "scripts.lib.commonClasses" local l=RPD.Dungeon.level local wd=0 local ed=0 for c=0,l:getLength()-1 do local t=l:getTile(c) if t==12 then wd=wd+1 end if t==24 then ed=ed+1 end end return tostring(wd).."/"..tostring(ed)'
probe "level1-entrance" 'local RPD=require "scripts.lib.commonClasses" return tostring(RPD.Dungeon.level.entrance)'
probe "level1-mobs" 'local RPD=require "scripts.lib.commonClasses" local l=RPD.Dungeon.level local arr=l.mobs:toArray() return tostring(arr.length)'

# --- level 5: SewerBossLevel anchor ---
lua_eval 'local GC=luajava.bindClass("com.nyrds.pixeldungeon.utils.GameControl"); GC:changeLevel("5"); return "ok"' > /dev/null
sleep "$DURATION"

probe "level5-identity" 'local RPD=require "scripts.lib.commonClasses" local l=RPD.Dungeon.level return tostring(l.levelId).."/"..tostring(l:levelKind())'
probe "level5-isboss" 'local RPD=require "scripts.lib.commonClasses" return tostring(RPD.Dungeon.level:isBossLevel())'
probe "level5-water" 'local RPD=require "scripts.lib.commonClasses" local l=RPD.Dungeon.level local n=0 for c=0,l:getLength()-1 do if l:getTile(c)==63 then n=n+1 end end return tostring(n)'
probe "level5-lockexit" 'local RPD=require "scripts.lib.commonClasses" local l=RPD.Dungeon.level local n=0 for c=0,l:getLength()-1 do if l:getTile(c)==25 then n=n+1 end end return tostring(n)'

# --- restore roundtrip: leave to 4 (saves level 5), come back (loads it) ---
lua_eval 'local GC=luajava.bindClass("com.nyrds.pixeldungeon.utils.GameControl"); GC:changeLevel("4"); return "ok"' > /dev/null
sleep 12
lua_eval 'local GC=luajava.bindClass("com.nyrds.pixeldungeon.utils.GameControl"); GC:changeLevel("5"); return "ok"' > /dev/null
sleep 12

probe "level5-restored-kind" 'local RPD=require "scripts.lib.commonClasses" local l=RPD.Dungeon.level return tostring(l.levelId).."/"..tostring(l:levelKind()).."/boss="..tostring(l:isBossLevel())'

# --- and level 1 restore (was saved on the hop to 5 earlier? only if visited-then-left; 1->5 saved it) ---
probe "tileName" 'local RPD=require "scripts.lib.commonClasses" local l=RPD.Dungeon.level return tostring(l:tileName(63))'

echo "=== recent errors ==="
grep -iE "attempt to|ModError|kindScript|levelScript|SewerLevel.lua|SewerBossLevel.lua" "$WORK/mods/RePdLogFile.log" | head -10
echo "=== done ==="
