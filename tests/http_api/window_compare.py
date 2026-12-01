#!/usr/bin/env python3
"""Live test + visual compare for the lua window bridge (choose-way pair).

Drives the running desktop game over /debug, screenshots each window after
a fixed settle delay, and reports pixel diffs java vs lua.
"""
import json
import sys
import time
import urllib.error
from PIL import Image, ImageChops
import urllib.parse
import urllib.request

BASE = "http://127.0.0.1:8080"
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))
OUT = sys.argv[1] if len(sys.argv) > 1 else "/tmp/wndcmp"


def get(path, timeout=30):
    try:
        with OPENER.open(BASE + path, timeout=timeout) as r:
            return r.read()
    except urllib.error.HTTPError as e:
        return e.read()


def api(path):
    return json.loads(get(path).decode())


def lua(code):
    return get("/debug/lua_eval?code=" + urllib.parse.quote(code)).decode()[:300]


def shot(name):
    data = get("/debug/screenshot")
    path = f"{OUT}/{name}.png"
    with open(path, "wb") as f:
        f.write(data)
    return path


HEAP_KINDS = ('local RPD = require "scripts/lib/commonClasses" local h = RPD.Dungeon.hero '
              'local heap = RPD.Dungeon.level:getHeap(h.pos) if not heap then return "no heap" end '
              'local t = {} for i = 0, heap.items:size() - 1 do t[#t+1] = heap.items:get(i):getEntityKind() end '
              'return table.concat(t, ",")')


def sub_class():
    return lua('local RPD = require "scripts/lib/commonClasses" return RPD.Dungeon.hero:getSubClass():name()')


def main():
    results = {}
    for variant in ("java", "lua"):
        for case in ("", "_lich"):
            wnd = f"chooseway_{variant}{case}"
            r = api(f"/debug/open_window?wnd={wnd}")
            time.sleep(1.5)
            shot(wnd)
            results[wnd] = r
    for k, v in results.items():
        print(k, v)

    for jname, lname in (("chooseway_java", "chooseway_lua"), ("chooseway_java_lich", "chooseway_lua_lich")):
        a = Image.open(f"{OUT}/{jname}.png").convert("RGB")
        b = Image.open(f"{OUT}/{lname}.png").convert("RGB")
        diff = ImageChops.difference(a, b)
        px = sum(1 for p in diff.getdata() if p != (0, 0, 0))
        print(f"visual {jname} vs {lname}: differing px = {px}")

    # behaviour: the lua window must complete the mastery on button press
    before = sub_class()
    api("/debug/open_window?wnd=chooseway_lua")
    time.sleep(1.0)
    click1 = api("/debug/window_click?index=1")
    after = sub_class()
    print("subclass before/after click:", before, "->", after, click1)

    print("collect tome:", lua('local RPD = require "scripts/lib/commonClasses" return tostring(RPD.item("BlackSkullOfMastery"):collect(RPD.Dungeon.hero:getBelongings().backpack))'))
    api("/debug/open_window?wnd=chooseway_lua_lich")
    time.sleep(1.0)
    tome_before = lua('local RPD = require "scripts/lib/commonClasses" return tostring(RPD.Dungeon.hero:getBelongings():getItem("BlackSkullOfMastery") ~= nil)')
    click2 = api("/debug/window_click?index=2")
    time.sleep(0.3)
    tome_after = lua('local RPD = require "scripts/lib/commonClasses" return tostring(RPD.Dungeon.hero:getBelongings():getItem("BlackSkullOfMastery") ~= nil)')
    # doDrop puts the skull on the floor at the hero's cell (same as the java original)
    floor = lua(HEAP_KINDS)
    print("remain-necromancer: tome held", tome_before, "->", tome_after, "| floor heap", floor, click2)

    # cancel button hides without choosing
    api("/debug/open_window?wnd=chooseway_lua")
    time.sleep(1.0)
    click3 = api("/debug/window_click?index=3")
    print("cancel:", click3, "subclass still", sub_class())
    print("click with no window:", get("/debug/window_click?index=1").decode())


if __name__ == "__main__":
    main()
