#!/bin/bash
# ench_glyph_probe.sh — live verification of the KindEnchantment fold (bd
# rliz): random/byKind/hasKind on both sides, glyph/enchant save-restore via
# the entity resolver, name resolution, proc hooks.
set -u
REPO=/home/mike/StudioProjects/remixed-dungeon
JAR=${1:-$REPO/RemixedDungeonHeadless/build/libs/RemixedDungeon-Headless.jar}
PORT=${PORT:-11691}
WORK=${WORK:-/tmp/rpd_ench_probe}

export NO_PROXY='*' no_proxy='*'
NOPROXY=(env -u http_proxy -u https_proxy -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY -u all_proxy)
lua_eval() { "${NOPROXY[@]}" curl -s -m 30 -G "http://127.0.0.1:$PORT/debug/lua_eval" --data-urlencode "code=$1"; }

rm -rf "$WORK"; mkdir -p "$WORK"
cp -rf "$REPO/rundir/." "$WORK/" 2>/dev/null
rm -rf "$WORK/saves" "$WORK/mods/RePdLogFile.log"; mkdir -p "$WORK/saves"

( cd "$WORK" && exec java --add-opens java.base/java.util=ALL-UNNAMED \
    -jar "$JAR" --webserver=$PORT --fps=60 ) > "$WORK/boot.out" 2>&1 &
PID=$!
trap 'kill $PID 2>/dev/null; sleep 2; kill -9 $PID 2>/dev/null' EXIT

for i in $(seq 1 25); do
  sleep 3
  lua_eval 'return "up"' | grep -q '"up"' && break
done

probe() { echo "[$1] $(lua_eval "$2")"; }

probe "ench-random" 'local RPD=require "scripts.lib.commonClasses" local e=RPD.Enchantment:random() return e ~= nil and e:getEntityKind() or "NIL"'
probe "glyph-random" 'local RPD=require "scripts.lib.commonClasses" local g=RPD.Glyph:random() return g ~= nil and g:getEntityKind() or "NIL"'
probe "ench-hasKind" 'local RPD=require "scripts.lib.commonClasses" return tostring(RPD.Enchantment.hasKind("Flame")).."/"..tostring(RPD.Enchantment.hasKind("NoSuchEnchant"))'
probe "glyph-hasKind" 'local RPD=require "scripts.lib.commonClasses" return tostring(RPD.Glyph.hasKind("Swiftness")).."/"..tostring(RPD.Glyph.hasKind("NoSuchGlyph"))'
probe "ench-byKind" 'local RPD=require "scripts.lib.commonClasses" local e=RPD.Enchantment.byKind("Flame") return e ~= nil and e:getEntityKind() or "NIL"'
probe "glyph-glowing" 'local RPD=require "scripts.lib.commonClasses" local g=RPD.Glyph:random() return g ~= nil and tostring(g:glowing():getColor()) or "NIL"'
probe "ench-name" 'local RPD=require "scripts.lib.commonClasses" local e=RPD.Enchantment.byKind("Flame") return e ~= nil and e:name("Longsword", 0) or "NIL"'
probe "glyph-name" 'local RPD=require "scripts.lib.commonClasses" local g=RPD.Glyph.byKind("Swiftness") return g ~= nil and g:name("Mail armor") or "NIL"'

# real weapon enchant via ItemUtils + resolver-backed restore
probe "enchant-weapon" 'local RPD=require "scripts.lib.commonClasses" local w=RPD.ItemFactory:itemByName("Sword") w:enchant(RPD.Enchantment.byKind("Flame")) local e=w.enchantment return e ~= nil and e:getEntityKind() or "NO-ENCH"'
probe "inscribe-armor" 'local RPD=require "scripts.lib.commonClasses" local a=RPD.ItemFactory:itemByName("MailArmor") a:inscribe(RPD.Glyph.byKind("Swiftness")) local g=a.glyph return g ~= nil and g:getEntityKind() or "NO-GLYPH"'
probe "glyph-system-tag" 'local RPD=require "scripts.lib.commonClasses" local g=RPD.Glyph.byKind("Swiftness") return g:getEntitySystem()'

echo "=== errors ==="
grep -cE "attempt to|ModError|KindEnchantment|Enchantment.java|Glyph.java" "$WORK/mods/RePdLogFile.log" 2>/dev/null || echo 0
grep -E "attempt to|ModError" "$WORK/mods/RePdLogFile.log" 2>/dev/null | head -5
echo done
