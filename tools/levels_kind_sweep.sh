#!/bin/bash
# levels_kind_sweep.sh — generate EVERY built-in level id headlessly and
# report identity + errors per level (bd 0p9e slice 3 gate). Complements
# mod_levels_test.sh: that one plays randomly and may miss kinds; this one
# force-hops through the full level list.
set -u
REPO=/home/mike/StudioProjects/remixed-dungeon
JAR=${1:-$REPO/RemixedDungeonHeadless/build/libs/RemixedDungeon-Headless.jar}
PORT=${PORT:-11678}
WORK=${WORK:-/tmp/rpd_kind_sweep}
WAIT=${WAIT:-5}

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

lua_eval 'local Scene=luajava.bindClass("com.watabou.noosa.Scene"); Scene:setMode("levelsTest"); return "ok"' > /dev/null
for i in $(seq 1 20); do
  sleep 3
  if lua_eval 'local RPD=require "scripts.lib.commonClasses" return RPD.Dungeon.hero ~= nil and RPD.Dungeon.hero:valid()' | grep -q '"result":"true"'; then break; fi
done
# park the bot
lua_eval 'local Scene=luajava.bindClass("com.watabou.noosa.Scene"); Scene:setMode("std"); return "ok"' > /dev/null

LEVELS=$(lua_eval 'local DG=luajava.bindClass("com.nyrds.pixeldungeon.utils.DungeonGenerator") local l=DG:getLevelsList() local out={} for i=1,l:size() do out[#out+1]=l:get(i-1) end return table.concat(out, " ")' | python3 -c 'import json,sys; print(json.load(sys.stdin)["result"])')

echo "levels: $LEVELS"
fail=0
for id in $LEVELS; do
  lua_eval "local GC=luajava.bindClass(\"com.nyrds.pixeldungeon.utils.GameControl\"); GC:changeLevel('$id'); return 'ok'" > /dev/null
  sleep "$WAIT"
  res=$(lua_eval 'local RPD=require "scripts.lib.commonClasses" local l=RPD.Dungeon.level if l==nil then return "NO-LEVEL" end return tostring(l.levelId).."/"..tostring(l:levelKind())' | python3 -c 'import json,sys
try:
    d = json.load(sys.stdin)
    print(d.get("result") or d.get("error"))
except Exception:
    print("EVAL-FAIL")')
  echo "  $id -> $res"
  case "$res" in
    *"/NO-LEVEL"*|"EVAL-FAIL"*|"NO-LEVEL"*) echo "  ^^ FAIL"; fail=1;;
  esac
done

echo "=== script errors in log ==="
grep -cE "attempt to|ModError" "$WORK/mods/RePdLogFile.log" || true
grep -E "attempt to|ModError|\.lua:[0-9]+" "$WORK/mods/RePdLogFile.log" | grep -v "sound" | head -10
[ "$fail" -eq 0 ] && echo "KIND-SWEEP: PASS" || echo "KIND-SWEEP: FAIL"
exit $fail
