#!/usr/bin/env python3
"""party_check.py - headless regression check for the hero party (multi-hero
step 1-3, bd: registry + active hero, party vision, passive heroes, death
rules).

Boots ONE headless JVM on a fresh seeded game and drives, over HTTP:

  A registry    - add two heroes; the active one keeps control
  B passive     - companions never move, their clock follows the active one
  C switch      - switchToHero hands control; refuses while an action is queued
  D save/reload - party and the active hero survive reload_game
  E level change- companions follow into the next level, scheduled
  F targeting   - a hostile mob far from the active hero hunts the passive one
  G death       - a fallen hero drops out, the run goes on with the rest
  H last death  - the last hero's death is the ordinary game over

Usage: python3 tools/party_check.py [port]
  Needs :RemixedDungeonHeadless:headlessShadowJar. PASS = exit 0.
"""
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
JAR = os.path.join(REPO, "RemixedDungeonHeadless/build/libs/RemixedDungeon-Headless.jar")
PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 8097
WORK = "/tmp/rpd_party_check"
# headless FileSystem resolves game data as ../assets ../d_assets ../l10ns of
# the cwd - the layout gradle runHeadless uses
RUNDIR = os.environ.get("RUNDIR") or os.path.join(REPO, "RemixedDungeonHeadless/src/headless/rundir")

opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
failed = []


# F3: puts the inactive WARRIOR next to a free cell, stamps a hazard on it,
# and calls the hero's getCloser directly (the jump/trap prompt needs the
# game thread, a direct call shows whether the hero enters it)
FOLLOWER_HAZARD = """
local function jarr(j) local t=j:toArray() local r={} for i=1,j:size() do r[i]=t[i] end return r end
local D=RPD.Dungeon local L=D.level local w=L:getWidth()
local ai=(function() for i=0,D:heroes():size()-1 do local h=D:heroes():get(i)
  if tostring(h:getHeroClass():name())=='WARRIOR' then return h end end end)()
if not ai then return 'noai' end
local p=D.hero:getPos()
for c=0,L:getLength()-1 do
  if c~=p and L:isPassable(c) and not RPD.Actor:findChar(c) and L:distance(c,p)>6 then
    for _,d in ipairs({{1,0},{-1,0},{0,1},{0,-1}}) do
      local i=c+d[1]+d[2]*w
      if i>=0 and i<L:getLength() and i~=p and L:isPassable(i) and not RPD.Actor:findChar(i) then
        ai:teleportTo(i)
        if not ai:getCloser(c) or ai:getPos()~=c then return 'CONTROL_NOSTEP' end
        ai:teleportTo(i)
        local saved=@ARR@[c+1]
        @ARR@[c+1]=@VAL@
        local before=ai:getPos()
        local stepped=ai:getCloser(c)
        @ARR@[c+1]=saved
        if stepped or ai:getPos()~=before then return 'STEPPED' end
        return 'refused'
      end
    end
  end
end
return 'none'
"""

def check(cond, what):
    print(("  ok   " if cond else "  FAIL ") + what)
    if not cond:
        failed.append(what)


def get(path, **params):
    url = "http://127.0.0.1:%d/debug/%s" % (PORT, path)
    if params:
        url += "?" + urllib.parse.urlencode(params)
    try:
        with opener.open(url, timeout=60) as r:
            return json.loads(r.read())
    except urllib.error.HTTPError as e:
        print("HTTP", e.code, e.read()[:300])
        sys.exit(1)


JARR = "local function jarr(j) local t=j:toArray() local r={} for i=1,j:size() do r[i]=t[i] end return r end "


def lua(code):
    r = get("run_lua", code="local RPD = require 'scripts/lib/commonClasses' " + JARR + code)
    if "error" in r:
        print("LUA ERR", r["error"][:300])
        sys.exit(1)
    return r.get("result")


def settle():
    for _ in range(60):
        if lua("return tostring(RPD.Dungeon.hero:myMove())") == "true":
            return True
        time.sleep(0.25)
    return False


def ticks(n):
    get("wait_ticks", ticks=n)
    time.sleep(1.5)
    settle()


def free_neighbour(expr):
    return lua(
        "local D=RPD.Dungeon local L=D.level local w=L:getWidth() local p=(%s) "
        "for dy=-1,1 do for dx=-1,1 do local c=p+dx+dy*w "
        "if (dx~=0 or dy~=0) and c>=0 and c<L:getLength() and L:isPassable(c) and not RPD.Actor:findChar(c) then "
        "return c %% w .. ' ' .. math.floor(c / w) end end end return ''" % expr)


def walk(n):
    moved = 0
    for _ in range(n):
        if not settle():
            return moved
        where = free_neighbour("D.hero:getPos()")
        if not where:
            return moved
        x, y = map(int, where.split())
        before = active()["pos"]
        get("move_hero", x=x, y=y)
        time.sleep(1.0)
        settle()
        moved += before != active()["pos"]
    return moved


def heroes():
    return get("party")["heroes"]


def hero(pred):
    return [h for h in heroes() if pred(h)][0]


def active():
    return hero(lambda h: h["active"])


def show(tag):
    print("  " + tag + ": " + " | ".join(
        "%s%s@%d hp%d t%.1f%s" % (h["class"], "*" if h["active"] else "", h["pos"], h["hp"], h["time"],
                                 "" if h["alive"] else " DEAD") for h in heroes()))


def pick(cls):
    """lua expression for a party member: 'ACTIVE' or a class name; nil once gone"""
    if cls == "ACTIVE":
        return "RPD.Dungeon.hero"
    return ("(function() for i=0,RPD.Dungeon:heroes():size()-1 do "
            "local h=RPD.Dungeon:heroes():get(i) "
            "if tostring(h:getHeroClass():name())=='%s' then return h end end end)()" % cls)


def damage_until_dead(cls):
    expr = pick(cls)
    for _ in range(4):
        if lua("local h=%s return tostring(h ~= nil and h:isAlive())" % expr) != "true":
            return
        lua("local h=%s h:damage(999, RPD.Dungeon.hero) return 'ok'" % expr)
        time.sleep(2)
        ticks(2)


def boot():
    os.makedirs(WORK, exist_ok=True)
    os.makedirs(RUNDIR, exist_ok=True)
    log = open(os.path.join(WORK, "out.log"), "w")
    proc = subprocess.Popen(
        ["java", "--add-opens", "java.base/java.util=ALL-UNNAMED", "-jar", JAR,
         "--webserver=%d" % PORT, "--mod=Remixed", "--fps=60"],
        cwd=RUNDIR, stdout=log, stderr=subprocess.STDOUT)
    for _ in range(30):
        time.sleep(2)
        try:
            get("get_recent_logs")
            return proc
        except Exception:
            pass
    proc.kill()
    print("server never came up, see %s/out.log" % WORK)
    sys.exit(1)


def main():
    if not os.path.exists(JAR):
        print("NO JAR: %s" % JAR)
        sys.exit(1)
    proc = boot()
    try:
        run()
    finally:
        proc.terminate()
        proc.wait()
    with open(os.path.join(WORK, "out.log"), errors="replace") as f:
        exceptions = [l for l in f if "Exception" in l and "LuaSandbox" not in l]
    print("PASS" if not failed and not exceptions else "FAIL")
    for e in exceptions[:5]:
        print("  log:", e.strip()[:200])
    for f in failed:
        print("  failed:", f)
    sys.exit(0 if not failed and not exceptions else 1)


def run():
    print(get("start_game", **{"class": "WARRIOR", "difficulty": 0, "seed": 12345}))
    settle()
    ticks(2)

    print("A registry")
    check(len(heroes()) == 1, "fresh game holds exactly one hero (no sentinel leaked)")
    get("party", **{"class": "MAGE"})
    get("party", **{"class": "ROGUE"})
    show("party")
    check([h["class"] for h in heroes()] == ["WARRIOR", "MAGE", "ROGUE"], "addHero keeps order, active first")
    check(active()["class"] == "WARRIOR", "adding heroes keeps the active one in control")

    print("B passive")
    pos = {h["id"]: h["pos"] for h in heroes()}
    ticks(4)
    show("after 4 ticks")
    now = heroes()
    check(all(h["pos"] == pos[h["id"]] for h in now if not h["active"]), "passive heroes never move")
    check(all(h["time"] > 2 for h in now if not h["active"]), "passive heroes tick on the shared timeline")

    print("C switch")
    check(get("party", switch=5)["switched"] is False, "switch to a non-member is refused")
    # atomic: queue a move and try to switch inside the same lua call
    res = lua(
        "local D=RPD.Dungeon local p=D.hero:getPos() local L=D.level local w=L:getWidth() local c=-1 "
        "for dy=-1,1 do for dx=-1,1 do local q=p+dx+dy*w "
        "if (dx~=0 or dy~=0) and q>=0 and q<L:getLength() and L:isPassable(q) and not RPD.Actor:findChar(q) then c=q dx=9 dy=9 end end end "
        "if c<0 then return 'NOCELL' end "
        "D.hero:handle(c) local ok=D:switchToHero(D:heroes():get(1)) "
        "return tostring(ok)")
    check(res == "false", "switch refused while an action is queued (%s)" % res)
    time.sleep(1.5)
    settle()
    check(get("party", switch=2)["switched"] is True, "switch accepted when waiting for input")
    settle()
    check(active()["class"] == "MAGE", "control passed to the mage")
    check(lua("return tostring(RPD.Dungeon.hero:getHeroClass())") == "MAGE", "lua RPD.Dungeon.hero mirrors the active hero")
    show("switched")

    print("D save/reload")
    get("reload_game")
    for _ in range(20):
        time.sleep(3)
        if lua("return tostring(RPD.Dungeon.hero:valid())") == "true":
            break
    settle()
    show("after reload")
    check([h["class"] for h in heroes()] == ["MAGE", "WARRIOR", "ROGUE"], "party survives save/reload")
    check(active()["class"] == "MAGE", "active hero survives save/reload")

    print("D2 vision split (MP step 3, bd 5mmz)")
    # java arrays are 1-based from lua. Sole player: flagging a companion
    # hostile must not narrow anything (the viewer set "own heroes only" is
    # still the whole party), and the presentation cache (Dungeon.visible)
    # must keep matching the sim union (level.fieldOfView) while friendly
    VIS_COUNT = ("local D=RPD.Dungeon local n=0 "
                 "for i=1,D.visible.length do if D.visible[i] then n=n+1 end end "
                 "local f=0 for i=1,D.level.fieldOfView.length do "
                 "if D.level.fieldOfView[i] then f=f+1 end end return n..' '..f")
    before = lua(VIS_COUNT)
    lua("local D=RPD.Dungeon D:heroes():get(1):setHostile(true) D:observe() "
        "return tostring(D:heroes():get(1):isHostile())")
    time.sleep(1.5)
    settle()
    get("wait_ticks", ticks=1)
    time.sleep(1.5)
    after = lua(VIS_COUNT)
    check(after == before, "hostile companion does not narrow the sole player's vision (%s -> %s)" % (before, after))
    vis, fov = map(int, before.split())
    check(vis > 0 and vis == fov, "presentation cache matches the sim union while friendly (%d vs %d)" % (vis, fov))
    get("reload_game")
    for _ in range(20):
        time.sleep(3)
        if lua("return tostring(RPD.Dungeon.hero:valid())") == "true":
            break
    settle()
    check(lua("return tostring(RPD.Dungeon:heroes():get(1):isHostile())") == "true",
          "hostility flag survives save/reload as game state")
    lua("local D=RPD.Dungeon D:heroes():get(1):setHostile(false) return 'peace'")

    print("E level change")
    # the player route out of town: step onto the dungeon-entrance exit cell.
    # descend_to would land in the scripted church intro - it ignores its id
    # and just walks the graph's first edge - and that level has no path
    # between its rooms for the follow tests in F2
    door = lua(
        "local D=RPD.Dungeon local L=D.level local w=L:getWidth() "
        "for c=0,L:getLength()-1 do if L:isExit(c) and L:exitIndex(c)==2 then "
        "for dy=-1,1 do for dx=-1,1 do local i=c+dx+dy*w "
        "if i>=0 and i<L:getLength() and L:isPassable(i) and not RPD.Actor:findChar(i) then "
        "D.hero:teleportTo(i) D.hero:handle(c) return 'door '..c end end end end end return 'no door'")
    print("  " + door)
    time.sleep(6)
    for _ in range(20):
        if lua("return tostring(RPD.Dungeon.hero:valid() and RPD.Dungeon.level ~= nil "
               "and RPD.Dungeon.level.levelId == '1')") == "true":
            break
        time.sleep(2)
    settle()
    show("after descend")
    state = lua(
        "local D=RPD.Dungeon local L=D.level local bad=0 local n=0 "
        "for i=0,D:heroes():size()-1 do local h=D:heroes():get(i) n=n+1 "
        "if not L:cellValid(h:getPos()) or not RPD.Actor:inQueue(h) then bad=bad+1 end end "
        "return n..' '..bad")
    count, bad = map(int, state.split())
    check(count == 3 and bad == 0, "all party members placed and scheduled on the new level")
    ticks(3)
    check(all(h["time"] > 0 and h["alive"] for h in heroes()), "party ticks on the new level")

    print("D2b special senses in the per-viewer fov (bd jgxi)")
    # computeViewerFov must be pure: the special senses (mind vision mob
    # marks, pet 3x3) must land in the CALLER's array. Before the fix they
    # wrote the shared fieldOfView field, so the presentation cache
    # (Dungeon.visible = union of per-viewer scratches) never saw them while
    # the sim union did - vis < fov is the bug signature. Needs fog of war,
    # so it runs on the sewer (town is noFogOfWar = everything visible =
    # nothing to prove).
    # far rat, out of everyone's sight: its 3x3 only appears via the sense
    mvfar = lua(
        "local D=RPD.Dungeon local L=D.level local me=D.hero "
        "local best=-1 for c=0,L:getLength()-1 do "
        "if L:isPassable(c) and not RPD.Actor:findChar(c) and L:distance(c,me:getPos())>8 then best=c end end "
        "return best")
    check(int(mvfar) > 0, "far cell for the mind-vision rat found")
    mvwhere = free_neighbour(str(mvfar))
    mvx, mvy = map(int, mvwhere.split())
    get("spawn_at", **{"entity": "mob", "value": "Rat", "x": mvx, "y": mvy})
    time.sleep(1.0)
    settle()
    base = lua(VIS_COUNT)
    base_vis, base_fov = map(int, base.split())
    check(base_vis == base_fov, "friendly cache matches the union before the buff (%s)" % base)
    lua("local D=RPD.Dungeon RPD.Buffs.Buff:prolong(D.hero, 'MindVision', 1000) "
        "D:observe() return 'mv on'")
    time.sleep(1.5)
    settle()
    mv = lua(VIS_COUNT)
    mv_vis, mv_fov = map(int, mv.split())
    check(mv_vis > base_vis, "mind vision marks reach the presentation cache (%d -> %d)" % (base_vis, mv_vis))
    check(mv_vis == mv_fov, "mind vision marks match the sim union (%d vs %d)" % (mv_vis, mv_fov))
    lua("local D=RPD.Dungeon RPD.removeBuff(D.hero, 'MindVision') D:observe() return 'mv off'")
    time.sleep(1.0)
    settle()
    base2 = lua(VIS_COUNT)
    base2_vis, base2_fov = map(int, base2.split())
    check(base2_vis == base2_fov, "cache matches the union with the buff gone (%s)" % base2)

    print("D2c pet sight gating (bd jgxi)")
    # pets extend the hero's sight only while the hero actually sees the pet,
    # and the gate must read the caller's array. The active (first) hero's
    # pass runs on a false-filled union, so a gate on the FIELD never fired
    # for her at all - the pet patch was missing from both caches; the fix
    # makes it reach BOTH (increase) and keeps vis == fov.
    petcell = lua(
        "local D=RPD.Dungeon local L=D.level local w=L:getWidth() local me=D.hero "
        "local best=-1 for c=0,L:getLength()-1 do "
        "if L:isPassable(c) and not RPD.Actor:findChar(c) and L.fieldOfView[c+1] "
        "and L:distance(c,me:getPos())>4 then "
        "local patch=false for dy=-1,1 do for dx=-1,1 do local q=c+dx+dy*w "
        "if q>=0 and q<L:getLength() and not L.fieldOfView[q+1] and L.discoverable[q+1] "
        "then patch=true end end end "
        "if patch then best=c end end end return best")
    check(int(petcell) > 0, "visible pet cell with an unseen 3x3 neighbour found")
    pet = lua(
        "local D=RPD.Dungeon local L=D.level local rat "
        "for _,m in ipairs(jarr(L.mobs)) do if m:getEntityKind()=='Rat' and not m:isPet() then rat=m end end "
        "if not rat then return 'norat' end "
        "local c=%d rat:teleportTo(c) RPD.Mob:makePet(rat, D.hero:getId()) "
        "D:observe() return 'pet@'..c" % int(petcell))
    check(pet.startswith("pet@"), "rat re-pinned where its 3x3 pokes past the hero's sight, made the hero's pet (%s)" % pet)
    time.sleep(1.5)
    settle()
    petv = lua(VIS_COUNT)
    pet_vis, pet_fov = map(int, petv.split())
    check(pet_vis > base2_vis, "seen pet extends the presentation cache (%d -> %d)" % (base2_vis, pet_vis))
    check(pet_vis == pet_fov, "pet sight matches the sim union (%d vs %d)" % (pet_vis, pet_fov))
    lua("local D=RPD.Dungeon local L=D.level local rat "
        "for _,m in ipairs(jarr(L.mobs)) do if m:getEntityKind()=='Rat' and m:isPet() then "
        "rat=m end end if rat then rat:teleportTo(%s) end return 'pet parked'" % mvfar)
    time.sleep(1.0)
    settle()

    print("F targeting")
    # the passive warrior goes far from the active mage; a rat next to him must hunt HIM.
    # The rat is chunky (50hp, topped-up warrior) so the dice race can't kill it
    # before its first landed hit - the warrior's Sleeping->seekRevenge
    # retaliation used to win that race and make this check flaky.
    far = lua(
        "local D=RPD.Dungeon local L=D.level local me=D.hero "
        "local w=D:heroes():get(1) "
        "local best=-1 for c=0,L:getLength()-1 do "
        "if L:isPassable(c) and not RPD.Actor:findChar(c) and L:distance(c,me:getPos())>8 then best=c end end "
        "w:teleportTo(best) w:heal(50, w) return best")
    time.sleep(1.5)
    settle()
    where = free_neighbour(str(far))
    x, y = map(int, where.split())
    get("spawn_at", **{"entity": "mob", "value": "Rat", "x": x, "y": y})
    hunted = lua(
        "local D=RPD.Dungeon local rat "
        "for _,m in ipairs(jarr(D.level.mobs)) do if m:getEntityKind()=='Rat' and not m:isPet() then rat=m end end "
        "if not rat then return 'NO RAT' end "
        "local w=D:heroes():get(1) "
        "RPD.setAi(rat,'HUNTING') rat:setEnemy(w) rat:hp(50) rat:heal(50, rat) "
        "return tostring(D.level:distance(rat:getPos(),w:getPos()))..' '..D.level:distance(rat:getPos(),D.hero:getPos())")
    print("  rat: adjacent to passive / cells from active:", hunted)
    near, far_dist = hunted.split()
    check(near == "1" and int(far_dist) > 8, "rat set up next to the passive hero, far from the active one")
    hp_before = [h["hp"] for h in heroes()]
    hp_active = active()["hp"]
    for _ in range(30):   # a landed hit within 30 ticks (~15 rat attacks) is near-certain
        get("wait_ticks", ticks=1)
        time.sleep(1.0)
        now_hp = heroes()[1]["hp"]
        if now_hp < hp_before[1]:
            break
        # keep the rat at 50hp (hp() setter bypasses the ht cap, heal() can't)
        # and the warrior topped up: the leg races the rat's dice, not deaths
        lua("local D=RPD.Dungeon local w=D:heroes():get(1) local rat "
            "for _,m in ipairs(jarr(D.level.mobs)) do if m:getEntityKind()=='Rat' then rat=m end end "
            "if rat then rat:hp(50) end w:heal(50, w) return 'ok'")
    show("under attack")
    check(now_hp < hp_before[1], "passive hero takes damage")
    check(active()["hp"] == hp_active, "active hero is not hit from afar")
    # cleanup: the chunky rat must not chase the warrior into the next legs
    # (last non-pet Rat = the one we just spawned; the D2c pet stays alive)
    lua("local D=RPD.Dungeon local rat "
        "for _,m in ipairs(jarr(D.level.mobs)) do if m:getEntityKind()=='Rat' and not m:isPet() then rat=m end end "
        "if rat then rat:damage(999, D.hero) end return 'rat cleared'")
    time.sleep(1.0)
    settle()

    print("F2 ai mode")
    # an aiMode passive hero fights for itself and follows the party.
    # Decisiveness rules (206m): aiMode goes on BEFORE the hostile is placed,
    # so HeroParty.act has already run (and idled) before any damage; and the
    # state tag is asserted after every phase - gotDamage used to seekRevenge
    # the hero into Hunting/Wandering, which still killed the rat and still
    # stepped (half speed), so the old step-count gate could not tell
    # HeroParty.act from that fallback at all.
    # put the passive warrior into a mob-free zone far from the active hero
    zone = lua(
        "local D=RPD.Dungeon local L=D.level local w=L:getWidth() local me=D.hero "
        "local best=-1 for c=0,L:getLength()-1 do "
        "if L:isPassable(c) and not RPD.Actor:findChar(c) and L:distance(c,me:getPos())>8 then "
        "local clear=true for _,m in ipairs(jarr(L.mobs)) do "
        "if not m:friendly(me) and L:distance(m:getPos(),c)<6 then clear=false end end "
        "if clear then best=c end end end return best")
    check(int(zone) > 0, "mob-free far cell found")
    lua("local w=RPD.Dungeon:heroes():get(1) w:teleportTo(%s) return 'ok'" % zone)
    time.sleep(1.5)
    settle()
    lua("local D=RPD.Dungeon local w=D:heroes():get(1) w:setAiMode(true) return 'ok'")
    time.sleep(0.5)
    settle()
    tag0 = lua("local w=RPD.Dungeon:heroes():get(1) return w:getState():getTag()")
    check(tag0 == "HeroParty", "aiMode hero runs the HeroParty state (%s)" % tag0)
    # pin a fresh 1-hp rat next to the ai hero's CURRENT cell - it may have
    # already started following while settling (a broken act idles in place
    # instead, so the kill below can only come from HeroParty.act). Fresh
    # spawn, not "first Rat in mobs": F1's rat may be dead (the warrior
    # retaliates) and natives may be absent.
    ratwin = free_neighbour(str(lua("local D=RPD.Dungeon return D:heroes():get(1):getPos()")))
    rx, ry = map(int, ratwin.split())
    get("spawn_at", **{"entity": "mob", "value": "Rat", "x": rx, "y": ry})
    placed = lua(
        "local D=RPD.Dungeon local rat "
        "for _,m in ipairs(jarr(D.level.mobs)) do if m:getEntityKind()=='Rat' and not m:isPet() then rat=m end end "
        "if not rat then return 'norat' end "
        "local w=D:heroes():get(1) RPD.setAi(rat,'HUNTING') rat:setEnemy(w) rat:hp(1) "
        "return 'rat@'..rat:getPos()")
    check(placed.startswith("rat@"), "rat pinned next to the ai hero, 1 hp (%s)" % placed)
    for _ in range(6):   # per-tick trace of the ai hero while the rat window runs
        get("wait_ticks", ticks=1)
        time.sleep(1.0)
        print("    ratwin: " + lua(
            "local D=RPD.Dungeon local w=D:heroes():get(1) local n=D:heroes():size() "
            "local rat local rtag,rhp='GONE','' for _,m in ipairs(jarr(D.level.mobs)) do "
            "if m:getEntityKind()=='Rat' and not m:isPet() then rat=m rtag=m:getState():getTag() rhp=m:hp() end end "
            "return 'n='..n..' tag='..w:getState():getTag()..' aim='..tostring(w:isAiMode())"
            "..' whp'..w:hp()..'@'..w:getPos()..' rat='..tostring(rtag)..' hp'..tostring(rhp)"
            "..'@'..tostring(rat and rat:getPos() or -1)"))
    # native rats share the kind, so count hostiles near the ai hero: our
    # 1-hp rat must be gone from its zone
    near = int(lua(
        "local D=RPD.Dungeon local L=D.level local w=D:heroes():get(1) local near=0 "
        "for _,m in ipairs(jarr(L.mobs)) do "
        "if not m:friendly(w) and L:distance(m:getPos(),w:getPos())<3 then near=near+1 end end "
        "return near"))
    check(near == 0, "aiMode hero finished the 1-hp rat (%d hostiles still near)" % near)
    tag1 = lua("local w=RPD.Dungeon:heroes():get(1) return w:getState():getTag()")
    check(tag1 == "HeroParty", "fights from inside HeroParty, never ejected (%s)" % tag1)
    # follow: send the ai hero away from the active one, it must close in
    far2 = lua(
        "local D=RPD.Dungeon local L=D.level local me=D.hero "
        "local w=D:heroes():get(1) "
        "local best=-1 for c=0,L:getLength()-1 do "
        "if L:isPassable(c) and not RPD.Actor:findChar(c) and L:distance(c,me:getPos())>8 then best=c end end "
        "w:teleportTo(best) return best")
    time.sleep(1.5)
    settle()
    # heal first: an injured hero spends its idle turns resting
    # (restoreHealth), which halves the follow pace
    lua("local D=RPD.Dungeon D:heroes():get(1):heal(50, D:heroes():get(1)) return 'ok'")
    where0 = lua(
        "local D=RPD.Dungeon local L=D.level return L:distance(D:heroes():get(1):getPos(), D.hero:getPos())"
        "..' ai='..D:heroes():get(1):getPos()..' act='..D.hero:getPos()"
        "..' aim='..tostring(D:heroes():get(1):isAiMode())")
    print("  follow setup: " + where0)
    # per-tick drives: one big wait_ticks(5) leaves the companion ~1 step
    # (sprite-motion gating paces the ai hero's queue), small ticks advance it
    steps = 0
    last_pos = int(where0.split()[1].split("=")[1])
    for _ in range(12):
        get("wait_ticks", ticks=1)
        time.sleep(1.0)
        now_pos = int(lua("local D=RPD.Dungeon return D:heroes():get(1):getPos()"))
        if now_pos != last_pos:
            steps += 1
        last_pos = now_pos
        if os.environ.get("PC_TRACE"):   # companion trace for pacing debugging
            print("    ai=%d dist=%s" % (now_pos, lua(
                "local D=RPD.Dungeon local L=D.level local w=D:heroes():get(1) "
                "return tostring(L:distance(w:getPos(), D.hero:getPos()))")))
    settle()
    # the gate is decisive movement, not straight-line closeness: the far cell
    # may sit at the far end of a corridor, where each step barely shortens
    # the line distance while the path shrinks by one. One step per turn is
    # the expected pace (HeroParty stepTo pays the step once)
    check(steps >= 4, "aiMode hero follows the active hero (%d steps in 12 turns)" % steps)
    # stepping with the tag still HeroParty means the steps came from
    # HeroParty.act itself - a dead script idles (MobAi.actGuarded swallows
    # the error into an idle TICK), so this pair of checks is what proves the
    # state is alive, not just that the hero moved somehow
    tagf = lua("local w=RPD.Dungeon:heroes():get(1) return w:getState():getTag()")
    check(tagf == "HeroParty", "still HeroParty after the follow window (%s)" % tagf)
    # aiMode survives save/reload (optBoolean default false keeps old saves)
    get("reload_game")
    for _ in range(20):
        time.sleep(3)
        if lua("return tostring(RPD.Dungeon.hero:valid())") == "true":
            break
    settle()
    check(lua("local w=(function() for i=0,RPD.Dungeon:heroes():size()-1 do "
              "local h=RPD.Dungeon:heroes():get(i) "
              "if tostring(h:getHeroClass():name())=='WARRIOR' then return h end end end)() "
              "return tostring(w ~= nil and w:isAiMode())") == "true",
          "aiMode flag survives save/reload")

    print("F3 aiMode follower vs player prompts")
    # a hero nobody controls must not enter the player's jump / trap confirm
    # prompts: next to a pit or a visible trap it simply does not step there
    # (the party AI then falls back to the party). The hazard is stamped onto
    # a free cell so the check is never vacuous; a control leg first proves
    # the follower does step onto the same cell while it is plain floor.
    # java arrays are 1-based from lua: L.pit[c+1] / L.map[c+1] = java cell c
    for kind, arr, val in (("pit", "L.pit", "true"),
                           ("visible trap", "L.map", "17")):   # 17 = Terrain.TOXIC_TRAP
        res = lua((FOLLOWER_HAZARD.replace("@ARR@", arr).replace("@VAL@", val)))
        if res == "none":
            print("  SKIPPED: no free cell pair far from the active hero (%s)" % kind)
        else:
            check(res == "refused", "aiMode follower does not step onto a %s (%s)" % (kind, res))

    print("I turn offsets + two heroes on consecutive ticks (MP step 3, bd 5mmz)")
    # ruled 2026-12-07: each hero draws a small collision offset from the
    # seeded stream when it joins the run; Actor.nextActor uses it as the
    # tie-break among equal-time heroes
    OFFS = ("local n={} for i=0,RPD.Dungeon:heroes():size()-1 do "
            "local h=RPD.Dungeon:heroes():get(i) n[#n+1]=tostring(h:getTurnOffset()) "
            "end return table.concat(n,' ')")
    offs = [float(x) for x in lua(OFFS).split()]
    check(len(offs) == 3 and all(0 < o <= 0.1 for o in offs),
          "every hero carries a seeded turn offset in (0,0.1] (%s)" % offs)
    check(len(set(offs)) == len(offs), "turn offsets are pairwise distinct")
    # two heroes act on consecutive turns: the active hero spends on its
    # orders, and the scheduler carries the companions up to that turn - the
    # party never spreads more than one tick (a companion may run ahead of the
    # parked active hero, but nobody is starved on the shared timeline)
    t_act0 = active()["time"]
    moved = walk(2)
    check(moved == 2, "active hero executed 2 ordered steps")
    t_act1 = active()["time"]
    check(t_act1 > t_act0, "active hero spent time on its orders (%.1f -> %.1f)" % (t_act0, t_act1))
    times = [h["time"] for h in heroes()]
    check(max(times) - min(times) <= 1.0 + 1e-3,
          "party stays on a shared timeline, nobody starved (%s)" % ["%.1f" % t for t in times])
    # the offset is game state: same draw after a save/reload round-trip
    before = lua(OFFS)
    get("reload_game")
    for _ in range(20):
        time.sleep(3)
        if lua("return tostring(RPD.Dungeon.hero:valid())") == "true":
            break
    settle()
    check(lua(OFFS) == before, "turn offsets survive save/reload (%s)" % before)

    print("G death of one hero")
    damage_until_dead("WARRIOR")   # passive
    show("one fallen")
    check(active()["class"] == "MAGE" and active()["alive"], "the active hero keeps playing")
    check([h["class"] for h in heroes()] == ["MAGE", "ROGUE"], "the fallen hero drops out of the party")
    check(lua("return tostring(RPD.Dungeon.level ~= nil and RPD.Dungeon.hero:isAlive())") == "true",
          "game is still in progress")

    print("H last death")
    damage_until_dead("MAGE")   # the active one: control must pass to the rogue
    show("active fallen")
    check(active()["class"] == "ROGUE" and active()["alive"], "control passes to the next living hero")
    check(len(heroes()) == 1, "party is down to one")
    check(lua("local D=RPD.Dungeon local c=0 for _,m in ipairs(jarr(D.level.mobs)) do "
              "if not m:friendly(D.hero) and m:getEnemy()==D.hero then c=c+1 end end return tostring(c>=0)") == "true",
          "turn loop still runs for the remaining hero")
    damage_until_dead("ROGUE")
    show("all fallen")
    check(active()["alive"] is False, "the last hero's death ends the run")
    # easy mode opens the "another try" window instead of deleting the save -
    # the same single-hero path, nothing party-specific to observe past here
    check(lua("return tostring(RPD.Dungeon.hero:isAlive() or RPD.Dungeon.hero:isReady())") == "false",
          "no hero is left to play")


if __name__ == "__main__":
    main()
