#!/usr/bin/env python3
"""Selftest suite for the l10n site (the flatboard shape).

Builds a scratch git repo (a tiny res tree), imports it with build_db.py,
boots site.py on a loopback port and exercises the whole flow: identity
claim, dry_run, propose, vetted edit acceptance, votes and the challenger
rules, moderation, source sync staleness, work queue, render, idempotency,
the MCP door and the html pages.

No network, no repo state touched. Wired into python-tests.yml.
"""

import base64
import hashlib
import io
import gzip
import json
import os
import re
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import time
import urllib.parse
import urllib.request


def token_hash(t):
    return hashlib.sha256(t.encode()).hexdigest()

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))

FAILURES = []


def check(name, cond, detail=""):
    if cond:
        print(f"ok   {name}")
    else:
        print(f"FAIL {name} {detail}")
        FAILURES.append(name)


def git(cwd, *args):
    subprocess.run(["git", "-C", cwd, *args], check=True, capture_output=True)


def scratch_repo(tmp):
    repo = os.path.join(tmp, "repo")
    res = os.path.join(repo, "RemixedDungeon", "src", "main", "res")
    en = os.path.join(res, "values")
    os.makedirs(en)
    with open(os.path.join(en, "strings_all.xml"), "w", encoding="utf-8") as f:
        f.write("""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="AC_Kick">Kick</string>
    <string name="Char_Hit">{0} hit {1:obj}</string>
    <string name="Char_Hit_m">@string/Char_Hit</string>
    <string name="Char_Hit_f">\@string/Char_Hit</string>
    <string name="Rat_Name">rat</string>
    <string name="Rat_Name_Gen">of the rat</string>
    <string name="Rat_Name_Objective">the rat</string>
    <string name="Rat_Gender">masculine</string>
    <string name="Wnd_Title_Btn">Press</string>
    <string name="Sample_Plain">A plain sentence.</string>
    <string name="Nlg_Points_one">{0} point</string>
    <string name="Nlg_Points_other">{0} points</string>
    <string name="Nlg_StrPoints_one">{0} strength</string>
    <string name="Nlg_StrPoints_other">{0} strength</string>
    <string name="Armor_Info4">Typical {0} provides damage absorption up to {1:#Nlg_Points} per attack and requires {2:#Nlg_StrPoints}.</string>
</resources>
""")
    subprocess.run(["git", "init", "-q", repo], check=True)
    git(repo, "add", ".")
    git(repo, "-c", "user.name=mike", "-c", "user.email=mike@rpd", "commit", "-m", "en init")
    for lang, body in (
        ("de", ('<string name="Char_Hit">{0} trifft {1:obj}</string>\n'
                '<string name="Rat_Name">Ratte</string>\n'
                '<string name="AC_Kick">Treten</string>\n'
                '<string name="Armor_Info4">Typische {0} absorbiert bis zu {1:#Nlg_Points} pro Angriff und benoetigt {2:#Nlg_StrPoints}.</string>\n'
                '<string name="Wnd_Title_Btn">Drücken</string>\n')),
        ("ru", ('<string name="Char_Hit">{0} ударил {1:obj}</string>\n'
                '<string name="Rat_Name">крыса</string>\n'
                '<string name="AC_Kick">Пнуть</string>\n')),
        ("el", '<string name="AC_Kick">Λάκτισμα</string>\n'),
    ):
        d = os.path.join(res, "values-" + lang)
        os.makedirs(d)
        with open(os.path.join(d, "strings_all.xml"), "w", encoding="utf-8") as f:
            f.write('<?xml version="1.0" encoding="utf-8"?>\n<resources>\n' + body + "</resources>\n")
        git(repo, "add", ".")
        git(repo, "-c", "user.name=hermes", "-c", "user.email=hermes@rpd",
            "commit", "-m", f"{lang} fill")
    # a second en commit changing AC_Kick (stale trigger)
    with open(os.path.join(en, "strings_all.xml"), "w", encoding="utf-8") as f:
        f.write("""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="AC_Kick">Kick hard</string>
    <string name="Char_Hit">{0} hit {1:obj}</string>
    <string name="Char_Hit_m">@string/Char_Hit</string>
    <string name="Char_Hit_f">\@string/Char_Hit</string>
    <string name="Rat_Name">rat</string>
    <string name="Rat_Name_Gen">of the rat</string>
    <string name="Rat_Name_Objective">the rat</string>
    <string name="Rat_Gender">masculine</string>
    <string name="Wnd_Title_Btn">Press</string>
    <string name="Sample_Plain">A plain sentence.</string>
    <string name="Nlg_Points_one">{0} point</string>
    <string name="Nlg_Points_other">{0} points</string>
    <string name="Nlg_StrPoints_one">{0} strength</string>
    <string name="Nlg_StrPoints_other">{0} strength</string>
    <string name="Armor_Info4">Typical {0} provides damage absorption up to {1:#Nlg_Points} per attack and requires {2:#Nlg_StrPoints}.</string>
</resources>
""")
    git(repo, "add", ".")
    git(repo, "-c", "user.name=mike", "-c", "user.email=mike@rpd", "commit", "-m", "en tweak")
    # usage: a java file and a lua file referencing keys
    src = os.path.join(repo, "RemixedDungeon", "src", "main", "java")
    os.makedirs(src, exist_ok=True)
    with open(os.path.join(src, "Game.java"), "w") as f:
        # three lines around the call site: the usage view shows them
        f.write("public class Game {\n"
                "  void x() {\n"
                "    // the kick off a ledge\n"
                "    TXT(R.string.AC_Kick);\n"
                "  }\n"
                "}\n")
    scripts = os.path.join(repo, "scripts")
    os.makedirs(scripts, exist_ok=True)
    with open(os.path.join(scripts, "item.lua"), "w") as f:
        f.write('local K = "Rat_Name"\n')
    # an entity convention the text scan cannot see: every mob's gender is
    # read as <Kind>_Gender, and the mob is defined by its own file
    mobs = os.path.join(scripts, "mobs")
    os.makedirs(mobs, exist_ok=True)
    with open(os.path.join(src, "Char.java"), "w") as f:
        f.write('public class Char { String g() { return get(getEntityKind() + "_Gender"); } }\n')
    with open(os.path.join(mobs, "Rat.lua"), "w") as f:
        f.write('return mob.init{}\n')
    # the rat's picture, as the assets state it: a 2x1 sheet of 16x16 frames
    sprites_desc = os.path.join(repo, "RemixedDungeon", "src", "main", "assets",
                                "spritesDesc")
    os.makedirs(sprites_desc, exist_ok=True)
    with open(os.path.join(sprites_desc, "Rat.json"), "w") as f:
        f.write('{"texture": "rat.png", "width": 16, "height": 16, '
                '"idle": {"fps": 8, "looped": true, "frames": [1, 0]}}\n')
    levels_desc = os.path.join(repo, "RemixedDungeon", "src", "main", "assets",
                               "levelsDesc")
    os.makedirs(levels_desc, exist_ok=True)
    with open(os.path.join(levels_desc, "LongLine.json"), "w") as f:
        f.write('{"filler":"' + "x" * 5000 +
                '", "key":"Wnd_Title_Btn"}\n')
    try:
        from PIL import Image
        sheet = Image.new("RGBA", (32, 16), (0, 0, 0, 0))
        sheet.putpixel((20, 3), (255, 0, 0, 255))     # frame 1: the idle one
        sheet.putpixel((4, 3), (0, 255, 0, 255))      # frame 0
        sheet.save(os.path.join(repo, "RemixedDungeon", "src", "main", "assets",
                                "rat.png"))
    except ImportError:
        pass
    return repo


def repo_init(repo):
    return ["init", "-q", repo]


def build_db(repo, db, seeds):
    out = subprocess.run([sys.executable, os.path.join(HERE, "build_db.py"),
                          repo, db, "--no-usage", "--no-metrics", "--seeds", seeds],
                         capture_output=True, text=True)
    if out.returncode != 0:
        raise RuntimeError(f"build_db failed: {out.stderr[-2000:]}")


def wait_port(port, tries=50):
    for _ in range(tries):
        try:
            urllib.request.urlopen(f"http://127.0.0.1:{port}/api/stats", timeout=1)
            return True
        except Exception:
            time.sleep(0.2)
    return False


def get(port, path, params=None):
    if params:
        path += ("&" if "?" in path else "?") + urllib.parse.urlencode(params)
    req = urllib.request.Request(f"http://127.0.0.1:{port}{path}")
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            return r.status, dict(r.headers), r.read().decode("utf-8")
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers), e.read().decode("utf-8")


def post_json(port, path, payload, headers=None):
    hdrs = {"Content-Type": "application/json"}
    hdrs.update(headers or {})
    req = urllib.request.Request(f"http://127.0.0.1:{port}{path}",
                                 data=json.dumps(payload).encode("utf-8")
                                 if not isinstance(payload, str) else payload.encode("utf-8"),
                                 headers=hdrs)
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            body = r.read().decode("utf-8")
            return r.status, (json.loads(body) if body.strip() else {})
    except urllib.error.HTTPError as e:
        body = e.read().decode("utf-8")
        return e.code, (json.loads(body) if body.strip() else {})


def get_json_accept(port, path, params=None):
    """A GET with Accept: application/json (the agent contract door)."""
    if params:
        path += ("&" if "?" in path else "?") + urllib.parse.urlencode(params)
    req = urllib.request.Request(f"http://127.0.0.1:{port}{path}",
                                 headers={"Accept": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            return r.status, dict(r.headers), r.read().decode("utf-8")
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers), e.read().decode("utf-8")


def get_with_cookie(port, path, params=None, cookie=""):
    if params:
        path += ("&" if "?" in path else "?") + urllib.parse.urlencode(params)
    req = urllib.request.Request(f"http://127.0.0.1:{port}{path}",
                                 headers={"Cookie": cookie})
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            return r.status, dict(r.headers), r.read().decode("utf-8")
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers), e.read().decode("utf-8")


def post_form(port, path, body, headers=None):
    """A urlencoded form POST; returns (status, headers, body) and does not
    raise on a redirect (303 is read manually to keep Location visible)."""
    import urllib.error as ue_
    req = urllib.request.Request(
        f"http://127.0.0.1:{port}{path}",
        data=body.encode("utf-8"),
        headers=dict(headers or {},
                     Content_Type="application/x-www-form-urlencoded"))
    opener = urllib.request.build_opener(_NoRedirect)
    try:
        with opener.open(req, timeout=10) as r:
            return r.status, dict(r.headers), r.read().decode("utf-8")
    except ue_.HTTPError as e:
        return e.code, dict(e.headers), e.read().decode("utf-8")


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *a, **k):
        return None


def main():
    tmp = tempfile.mkdtemp(prefix="l10n_site_test_")
    port = 8597
    proc = None
    try:
        repo = scratch_repo(tmp)
        seeds = os.path.join(tmp, "seeds.json")
        maint_token = "m" * 40
        vetted_token = "v" * 40
        pending_token = "p" * 40
        q_token = "q" * 40
        recover_token = "r" * 40
        recover_secret = "recover-secret"
        with open(seeds, "w") as f:
            json.dump({"identities": {
                "mike": {"standing": "vetted", "note": "maintainer",
                         "token_hash": token_hash(maint_token)},
                "hermes": {"standing": "vetted",
                           "token_hash": token_hash(vetted_token)},
                "newcomer": {"standing": "pending",
                             "token_hash": token_hash(pending_token)},
                "r14qa": {"standing": "pending",
                          "token_hash": token_hash(q_token)},
                "recoverme": {"standing": "pending",
                              "token_hash": token_hash(recover_token),
                              "recovery_hash": token_hash(recover_secret)},
            }}, f)
        db = os.path.join(tmp, "l10n.db")
        build_db(repo, db, seeds)

        proc = subprocess.Popen([sys.executable, os.path.join(HERE, "site.py"),
                                 "--host", "127.0.0.1", "--port", str(port),
                                 "--db", db,
                                 "--shots-dir", os.path.join(tmp, "shots")],
                                stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
        if not wait_port(port):
            print("server did not boot")
            return 1

        # ---- read surfaces ----
        st, hd, body = get(port, "/api/stats")
        stats = json.loads(body)
        check("stats 4 locales", st == 200 and len(stats["locales"]) == 4)
        ru = next(x for x in stats["locales"] if x["locale"] == "ru")
        check("ru accepted >= 3", ru["accepted"] >= 3, ru)
        en = next(x for x in stats["locales"] if x["locale"] == "en")
        check("en done 100% (source language, non-work units excluded)",
              en["done"] == 100 and en["work"] == en["accepted"], en)
        de0 = next(x for x in stats["locales"] if x["locale"] == "de")
        check("done excludes absent/generated/covered from the denominator",
              de0["generated"] >= 1
              and de0["work"] == de0["total"] - de0["absent"]
              - de0["generated"] - de0["covered"]
              and de0["work"] < de0["total"]
              and de0["done"] == int(100 * de0["accepted"] / de0["work"]), de0)
        check("base + form = per-locale work units",
              all(x["base"] + x["form"] == x["work"] and x["work"] <= x["total"]
                  for x in stats["locales"]), stats["locales"])
        check("form units counted (stored forms in the fixture)",
              de0["form"] >= 1 and en["base"] >= 1, de0)

        st, hd, body = get(port, "/api/unit", {"key": "Char_Hit", "lang": "de"})
        u = json.loads(body)
        check("unit accepted text", u["accepted"]["text"] == "{0} trifft {1:obj}")
        check("unit family template", u["family"] == "template")
        check("unit en source", u["en"]["text"] == "{0} hit {1:obj}")
        check("unit budget", u["surface"] == "description"
              and u["budget"]["limit"] is None)
        check("unit usage from git history", u["history"]["variants"] >= 1)
        check("unit: close-language suggestion fields",
              isinstance(u.get("close_languages"), list)
              and isinstance(u.get("close_refs"), list), u.keys())

        # ---- usage index (snap-843): sync, context, conventions, links ----
        st, _, body = get(port, "/api/unit", {"key": "AC_Kick", "lang": "de"})
        check("usage before sync: honest 'no reference'",
              json.loads(body)["usage"] == [], body[:200])
        usage_file = os.path.join(tmp, "usage.json.gz")
        out = subprocess.run([sys.executable, os.path.join(HERE, "build_db.py"),
                              repo, "--usage-only", "--out", usage_file],
                             capture_output=True, text=True)
        check("usage-only build runs", out.returncode == 0, out.stderr[-300:])
        import base64 as _b64
        import gzip as _gz
        payload = _b64.b64encode(open(usage_file, "rb").read()).decode()
        head = git_out = subprocess.run(["git", "-C", repo, "rev-parse", "HEAD"],
                                        capture_output=True, text=True).stdout.strip()
        import gzip as _gz
        check("source links point at a published commit",
              json.load(_gz.open(usage_file, "rt"))["commit"] == head, head)
        st, _, body = get(port, "/api/usage_sync", {"payload": payload,
                                                    "token": vetted_token})
        check("usage sync needs maintainer",
              st == 403 and json.loads(body).get("error") == "not_maintainer", (st, body[:120]))
        st, _, body = get(port, "/api/usage_sync", {"payload": payload,
                                                    "token": maint_token})
        us = json.loads(body)
        check("usage sync by maintainer",
              st == 200 and us.get("synced") and us.get("commit") == head, (st, body[:200]))

        st, _, body = get(port, "/api/unit", {"key": "AC_Kick", "lang": "de"})
        use = json.loads(body)["usage"]
        st, _, body = get(port, "/unit", {"key": "AC_Kick", "lang": "de"})
        check("an action id's page says its text is the button label",
              "this names an action; its text is the label" in body)
        check("usage: direct site with context and source link",
              use and use[0]["kind"] == "java"
              and use[0]["ctx"]["b"] and "kick off a ledge" in use[0]["ctx"]["b"][-1]
              and use[0]["url"].endswith(f"/{head}/RemixedDungeon/src/main/java/Game.java#L4"),
              json.dumps(use)[:300])
        st, _, body = get(port, "/api/unit", {"key": "Rat_Gender", "lang": "de"})
        kinds = [(x["kind"], x["file"]) for x in json.loads(body)["usage"]]
        check("usage: convention + definition for a dynamic key",
              ("convention", "RemixedDungeon/src/main/java/Char.java") in kinds
              # the descriptor that names the string wins over the kind's file
              and any(k == "definition" and f.endswith("/Rat.json") for k, f in kinds), kinds)
        st, _, body = get(port, "/api/unit", {"key": "Wnd_Title_Btn", "lang": "de"})
        ll_use = json.loads(body)["usage"]
        check("usage: long JSON line key has a local snippet",
              any(x["kind"] == "json"
                  and x["file"].endswith("/levelsDesc/LongLine.json")
                  and "Wnd_Title_Btn" in x["snippet"] for x in ll_use),
              json.dumps(ll_use)[:300])
        st, _, body = get(port, "/api/unit", {"key": "Rat_Gender", "lang": "de"})
        g_der = next((x for x in json.loads(body)["usage"]
                      if x.get("kind") == "derived"), None)
        check("gender token has explicit derived layer 1",
              g_der is not None and g_der["ctx"]["entity"] == "Rat"
              and g_der["ctx"]["name_key"] == "Rat_Name"
              and g_der["ctx"]["name_lang"] == "Ratte"
              and "computed from the localized name" in g_der["ctx"]["explanation"],
              json.dumps(g_der)[:400])
        st, _, body = get(port, "/api/unit", {"key": "Rat_Name_Objective", "lang": "ru"})
        sf_use = json.loads(body)
        check("stored form inherits the base name's usage sites",
              any(x.get("via_key") == "Rat_Name" for x in sf_use["usage"])
              and sf_use.get("usage_inherited_from") == "Rat_Name",
              json.dumps(sf_use.get("usage"))[:300])
        sf_der = next((x for x in sf_use["usage"]
                       if x.get("kind") == "derived"), None)
        check("stored form has explicit derived layer 1",
              sf_der is not None and sf_der["ctx"]["entity"] == "Rat"
              and sf_der["ctx"]["name_key"] == "Rat_Name"
              and sf_der["ctx"]["role"] == "Objective"
              and "inflects the localized name" in sf_der["ctx"]["explanation"],
              json.dumps(sf_der)[:400])
        st, _, body = get(port, "/unit", {"key": "Rat_Name_Objective", "lang": "ru"})
        check("stored form page shows derived layer 1",
              "derived from name" in body
              and "Rat_Name_Objective is a stored grammatical form" in body
              and "Rat_Name" in body and "крыса" in body, body[:400])
        st, _, body = get(port, "/unit", {"key": "Rat_Gender", "lang": "de"})
        check("gender token page shows derived layer 1",
              "derived from name" in body
              and "Rat_Gender is the grammatical gender token" in body,
              body[:400])
        st, _, body = get(port, "/unit", {"key": "AC_Kick", "lang": "de"})
        check("unit page shows context + link",
              '<details class=ctx>' in body and f"/blob/{head}/" in body
              and "<mark>TXT(R.string.AC_Kick);</mark>" in body, body[:100])
        check("mobile QA: source link label is short, full path in title",
              'title="RemixedDungeon/src/main/java/Game.java:4"' in body
              and '<code>Game.java:4</code>' in body)
        st, _, body = get(port, "/unit", {"key": "Rat_Gender", "lang": "de"})
        check("unit page explains the convention",
              "every entity of this family gets this string the same way" in body
              and "the entity this string belongs to is defined in" in body)
        st, _, body = get(port, "/unit", {"key": "Sample_Plain", "lang": "de"})
        check("unit page: unreferenced key says so",
              "no reference found in the game" in body)
        # the entity picture rides the same payload (snap-3xa)
        st, hd, body = get(port, "/unit", {"key": "Rat_Gender", "lang": "de"})
        has_img = '<img src="/sprite?kind=Rat"' in body
        try:
            from PIL import Image  # noqa: F401
            want_img = True
        except ImportError:
            want_img = False
        check("unit page shows the entity picture", has_img == want_img, has_img)
        if has_img:
            import urllib.request as _u
            with _u.urlopen(f"http://127.0.0.1:{port}/sprite?kind=Rat", timeout=10) as r:
                raw = r.read()
                check("sprite endpoint serves a 16x16 PNG", raw[:4] == b"\x89PNG"
                      and Image.open(io.BytesIO(raw)).size == (16, 16))
            # the idle frame (index 1), not frame 0
            px = Image.open(io.BytesIO(raw)).convert("RGBA").getpixel((4, 3))
            check("sprite is the idle frame of the sheet", px[:3] == (255, 0, 0), px)
        st, _, body = get(port, "/sprite?kind=NoSuch")
        check("unknown entity has no picture", st == 404)
        # ---- in-game pictures (snap-4bq): index in, files served, text outlined
        def _shots_payload(lang, orient, shots):
            return _b64.b64encode(_gz.compress(json.dumps(
                {"commit": head, "lang": lang, "orient": orient,
                 "shots": shots}).encode())).decode()
        fake_png = b"\x89PNG\r\n\x1a\n" + b"0" * 16
        for orient in ("landscape", "portrait"):
            os.makedirs(os.path.join(tmp, "shots", "de", orient), exist_ok=True)
            os.makedirs(os.path.join(tmp, "shots", "en", orient), exist_ok=True)
        with open(os.path.join(tmp, "shots", "de", "portrait", "WndQuest.png"), "wb") as f:
            f.write(fake_png)
        de_shots = [{"wnd": "WndQuest", "w": 200, "h": 100, "overflow": "Text sticks out",
                     "keys": [{"key": "AC_Kick", "text": "Kick", "x": 20, "y": 10,
                               "w": 50, "h": 10, "maxWidth": 60,
                               "natural_width": 80, "lines": 2, "scale": 0.8},
                              {"key": "AC_Kick", "text": "Kick", "x": 30, "y": 60,
                               "w": 50, "h": 10},
                              {"key": "Rat_Name", "text": "rat", "x": 0, "y": 0,
                               "w": 9, "h": 9}]}]
        en_shots = [{"wnd": "../evil", "w": 10, "h": 10,
                     "keys": [{"key": "AC_Kick", "text": "Kick", "x": 1, "y": 1,
                               "w": 5, "h": 5}]}]
        st, _, body = get(port, "/api/shots_sync", {"payload": "nope", "token": vetted_token})
        check("shots sync needs maintainer", st == 403, (st, body[:80]))
        st, _, body = get(port, "/api/shots_sync", {"payload": _shots_payload(
            "de", "portrait", de_shots), "token": maint_token})
        ss = json.loads(body)
        check("shots sync by maintainer",
              st == 200 and ss.get("shots") == 1 and ss.get("texts") == 3, (st, body[:200]))
        st, _, body = get(port, "/api/shots_sync", {"payload": _shots_payload(
            "en", "portrait", en_shots), "token": maint_token})
        st, _, body = get(port, "/api/unit", {"key": "AC_Kick", "lang": "en"})
        en_files = [x["file"] for x in json.loads(body)["shots"]]
        check("shots sync: an unsafe window name is sanitised",
              st == 200 and en_files == ["shots/en/portrait/evil.png"]
              and not os.path.exists(os.path.join(tmp, "shots", "en", "evil.png")),
              (st, en_files))
        st, _, body = get(port, "/api/shots_sync", {"payload": "!!!not-base64!!!",
                                                    "token": maint_token})
        check("shots sync refuses a bad payload",
              st == 400 and json.loads(body).get("error") == "bad_payload", (st, body[:120]))
        st, _, body = get(port, "/api/unit", {"key": "AC_Kick", "lang": "de"})
        sh = json.loads(body)["shots"]
        check("/api/unit lists the picture with its rect",
              sh and sh[0]["file"] == "shots/de/portrait/WndQuest.png"
              and sh[0]["rect"] == [20, 10, 50, 10] and sh[0]["overflow"] == "Text sticks out"
              and sh[0].get("max_width") == 60
              and sh[0].get("natural_width") == 80
              and sh[0].get("lines") == 2 and sh[0].get("scale") == 0.8,
              json.dumps(sh)[:240])
        st, hd, body = get(port, "/unit", {"key": "AC_Kick", "lang": "de"})
        check("unit page shows the picture with the text outlined",
              'src="/shots/de/portrait/WndQuest.png"' in body
              and 'style="left:10.00%;top:10.00%;width:25.00%;height:10.00%"' in body
              and body.count('class=hl') == 2 and "Text sticks out" in body, body[:100])
        st, hd, body = get(port, "/unit", {"key": "AC_Kick", "lang": "en"})
        check("unit page: a language with no capture yet is honest",
              'src="/shots/en/' not in body and 'class=hl' not in body)

        # three pictures at most on a unit page
        many = [{"wnd": f"W{i}", "w": 100, "h": 50,
                 "keys": [{"key": "Sample_Plain", "text": "x", "x": 1, "y": 1,
                           "w": 5, "h": 5}]} for i in range(5)]
        for i in range(5):
            with open(os.path.join(tmp, "shots", "de", "portrait", f"W{i}.png"), "wb") as f:
                f.write(fake_png)
        get(port, "/api/shots_sync", {"payload": _shots_payload("de", "portrait", many),
                                      "token": maint_token})
        st, _, body = get(port, "/unit", {"key": "Sample_Plain", "lang": "de"})
        check("unit page shows at most three pictures",
              body.count("<figure class=shot>") == 3, body.count("<figure class=shot>"))
        with urllib.request.urlopen(
                f"http://127.0.0.1:{port}/shots/de/portrait/WndQuest.png", timeout=10) as r:
            served, ctype = r.read(), r.headers.get("Content-Type")
        check("picture boxes are placed against a definite-width picture",
              "figure.shot img{display:block;width:22em;max-width:100%" in body
              and '<span class=pic><img' in body, body[:60])
        check("the picture file is served",
              served == fake_png and ctype == "image/png", (ctype, served[:8]))
        st, _, body = get(port, "/shots/de/portrait/../site.py")
        check("no path through the shots dir", st == 404, st)
        st, _, body = get(port, "/shots/de/portrait/Missing.png")
        check("a picture not deployed yet is a 404", st == 404, st)
        # a real index is ~180 KB gzipped - too big for one request line: it
        # travels in slices by key (full wipes, last writes the event)
        def _usage_slice(rows, sprites=None, flags=()):
            return _b64.b64encode(_gz.compress(json.dumps(dict(
                {"commit": head, "stats": {}, "rows": rows,
                 "sprites": sprites or {}}, **{f: True for f in flags})).encode())).decode()
        st, _, body = get(port, "/api/usage_sync", {"token": maint_token, "payload": _usage_slice(
            [("Sample_Plain", "A.java", 7, "TXT(R.string.Sample_Plain);", "java", None)],
            flags=("full",))})
        check("usage slice 1 (full) wipes and stores",
              st == 200 and json.loads(body).get("full"), (st, body[:160]))
        st, _, body = get(port, "/api/usage_sync", {"token": maint_token, "payload": _usage_slice(
            [("AC_Kick", "B.java", 9, "TXT(R.string.AC_Kick);", "java", None)],
            flags=("last",))})
        st, _, body = get(port, "/api/unit", {"key": "AC_Kick", "lang": "de"})
        use = json.loads(body)["usage"]
        check("slice 2 lands beside slice 1",
              len(use) == 1 and use[0]["file"] == "B.java", json.dumps(use)[:200])
        st, _, body = get(port, "/api/unit", {"key": "Sample_Plain", "lang": "de"})
        check("a full sync drops keys no slice carries",
              json.loads(body)["usage"] and json.loads(body)["usage"][0]["file"] == "A.java")
        st, _, body = get(port, "/api/unit", {"key": "Rat_Gender", "lang": "de"})
        check("a full sync drops the old rows and sprites",
              all(x.get("kind") == "derived" for x in json.loads(body)["usage"])
              and '<img src="/sprite?kind=Rat"' not in body)
        # ---- language requests: ask, vote, toggle, maintainer state ----
        st, _, body = get(port, "/api/lang_requests")
        check("lang requests start empty", st == 200 and json.loads(body)["requests"] == [])
        st, _, body = get(port, "/api/lang_request", {"code": "sv", "name": "Svenska",
                                                       "note": "Sweden plays", "token": pending_token})
        lr = json.loads(body)
        check("a pending identity may ask for a language",
              st == 200 and lr["requested"] and lr["request"]["votes"] == 1
              and lr["request"]["status"] == "open", (st, body[:200]))
        st, _, body = get(port, "/api/lang_request", {"code": "sv", "token": vetted_token})
        check("asking again says it exists", st == 200 and json.loads(body)["exists"], (st, body[:120]))
        st, _, body = get(port, "/api/lang_request", {"code": "de", "token": vetted_token})
        check("a shipped locale cannot be requested",
              st == 400 and json.loads(body)["error"] == "locale_exists", (st, body[:120]))
        st, _, body = get(port, "/api/lang_request", {"code": "not a code", "token": vetted_token})
        check("a language code is validated", st == 400 and json.loads(body)["error"] == "bad_code")
        st, _, body = get(port, "/api/lang_request", {"code": "fi"})
        check("requesting needs an identity", st == 401, st)
        st, _, body = get(port, "/api/lang_request_vote", {"code": "sv", "token": vetted_token})
        v1 = json.loads(body)
        st, _, body = get(port, "/api/lang_request", {"code": "pt_BR", "name": "",
                                                       "token": vetted_token})
        check("a code normalises to the site's spelling (pt-rBR)",
              st == 200 and json.loads(body)["requested"]
              and json.loads(body)["request"]["code"] == "pt-rBR"
              and json.loads(body)["request"]["votes"] == 1, (st, body[:200]))
        st, _, body = get(port, "/api/lang_request_vote", {"code": "sv", "token": vetted_token})
        v2 = json.loads(body)
        check("voting again takes the vote back",
              v1["voted"] and v1["request"]["votes"] == 2 and v1["request"]["vetted"] == 1
              and not v2["voted"] and v2["request"]["votes"] == 1 and v2["request"]["vetted"] == 0,
              (json.dumps(v1)[:160], json.dumps(v2)[:160]))
        st, _, body = get(port, "/api/lang_request_vote", {"code": "xx", "token": vetted_token})
        check("voting on an unrequested language is a 404", st == 404, st)
        st, _, body = get(port, "/api/lang_requests", {"token": pending_token})
        reqs = {r["code"]: r for r in json.loads(body)["requests"]}
        check("requests list by votes and mark mine",
              sorted(reqs) == ["pt-rBR", "sv"] and reqs["sv"]["mine"] and not reqs["pt-rBR"]["mine"]
              and reqs["sv"]["note"] == "Sweden plays", json.dumps(reqs)[:220])
        st, _, body = get(port, "/api/lang_request_status", {"code": "sv", "status": "planned",
                                                              "token": vetted_token})
        check("a request's state is a maintainer decision",
              st == 403 and json.loads(body)["error"] == "not_maintainer", (st, body[:120]))
        st, _, body = get(port, "/api/lang_request_status", {"code": "sv", "status": "planned",
                                                              "token": maint_token})
        check("maintainer marks a request planned",
              st == 200 and json.loads(body)["request"]["status"] == "planned", (st, body[:160]))
        st, _, body = get(port, "/api/lang_request_status", {"code": "sv", "status": "bogus",
                                                              "token": maint_token})
        check("a bad state is refused", st == 400 and json.loads(body)["error"] == "bad_status")
        st, _, body = get(port, "/languages")
        check("the languages page lists requests with votes and the form",
              st == 200 and "Svenska" in body and "<code>sv</code>" in body
              and 'name=action value=request' in body and 'pattern="[a-zA-Z]{2,3}' in body
              and "planned" in body and "already in the game" not in body,
              [x for x in ("Svenska", "<code>sv</code>", "name=action value=request",
                           'pattern="[a-zA-Z]{2,3}', "planned") if x not in body])
        st, _, body = get(port, "/languages", {"token": pending_token})
        check("a voter sees their own vote marked",
              'title="take your vote back"' in body and "▼ 1" in body
              and 'title="vote for it"' in body, body[:100])
        st, _, body = get(port, "/languages")
        check("signed out, the vote buttons lead to the identity page",
              'href="/identity" title="sign in to vote"' in body
              and "take your vote back" not in body and 'name=token' in body)
        # the human form: POST a request and a vote the way the page does
        st, hd_, _ = post_form(port, "/languages", urllib.parse.urlencode(
            {"action": "request", "code": "ca", "name": "Català", "note": "",
             "token": vetted_token}))
        loc_ = hd_.get("Location", "")
        st2, _, body = get(port, "/api/lang_requests")
        ca = [r for r in json.loads(body)["requests"] if r["code"] == "ca"]
        check("the page form files a request", st == 303 and loc_.startswith("/languages?requested=ca")
              and ca and ca[0]["votes"] == 1, (st, loc_, json.dumps(ca)[:120]))
        st, hd_, _ = post_form(port, "/languages", urllib.parse.urlencode(
            {"action": "vote", "code": "ca", "token": pending_token}))
        loc_ = hd_.get("Location", "")
        st2, _, body = get(port, "/api/lang_requests")
        ca = [r for r in json.loads(body)["requests"] if r["code"] == "ca"]
        check("the page form votes", st == 303 and loc_.startswith("/languages")
              and ca and ca[0]["votes"] == 2, (st, loc_))
        st, hd_, _ = post_form(port, "/languages", urllib.parse.urlencode(
            {"action": "request", "code": "sv", "name": "", "note": "", "token": vetted_token}))
        loc_ = hd_.get("Location", "")
        check("the page form sends a repeat back with a message",
              st == 303 and "err=" in loc_ and "already+requested" in loc_, (st, loc_))
        st, hd_, _ = post_form(port, "/languages", urllib.parse.urlencode(
            {"action": "vote", "code": "ca"}))
        check("the page form without an identity is refused with a message",
              st == 303 and "err=" in hd_.get("Location", ""), (st, hd_.get("Location", "")))
        st, _, body = get(port, "/api/usage_sync", {"payload": "!!!not-base64!!!",
                                                    "token": maint_token})
        check("usage sync refuses a bad payload",
              st == 400 and json.loads(body).get("error") == "bad_payload", (st, body[:120]))

        st, _, body = get(port, "/unit", {"key": "Char_Hit", "lang": "de", "ref": "ru"})
        check("unit page html", st == 200 and "trifft" in body)
        st, _, body = get(port, "/")
        check("index page", st == 200 and "locales" in body)
        st, _, body = get(port, "/llms.txt")
        check("llms.txt", st == 200 and "dry_run" in body)
        st, _, body = get(port, "/openapi.json")
        check("openapi", st == 200 and "propose" in body)

        # ---- identities ----
        st, _, body = get(port, "/api/identity", {"name": "tester", "request_id": "i1"})
        r = json.loads(body)
        check("identity claim", st == 200 and r.get("token"))
        tok = r.get("token", "")
        st, _, body = get(port, "/api/identity", {"name": "tester"})
        check("name taken", st == 409 or json.loads(body).get("error") == "name_taken")

        # pending identity: proposal goes to the queue
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "de", "text": "Ein einfacher Satz.",
            "request_id": "r-pend-1", "token": pending_token})
        r = json.loads(body)
        check("pending propose stored", st == 200 and r.get("stored") and
              not r.get("errors"))
        st, _, body = get(port, "/api/unit", {"key": "Sample_Plain", "lang": "de"})
        u2 = json.loads(body)
        prop = next((v for v in u2["variants"] if v["author"] == "newcomer"), None)
        check("pending proposal is proposed", prop and prop["status"] == "proposed")
        check("pending proposal report attached", prop and prop["report"] is not None)

        # idempotency: same request_id returns the same variant
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "de", "text": "Ein einfacher Satz.",
            "request_id": "r-pend-1", "token": pending_token})
        r2 = json.loads(body)
        check("idempotent retry", r2.get("variant") == r.get("variant"))

        # dry_run never stores
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "de", "text": "Anders.",
            "dry_run": "1", "token": vetted_token})
        r = json.loads(body)
        check("dry_run not stored", r.get("dry_run") is True and r.get("stored") is False)

        # refusal: template -> printf
        st, _, body = get(port, "/api/propose", {
            "key": "Char_Hit", "lang": "de", "text": "%1$s trifft %2$s",
            "token": vetted_token})
        r = json.loads(body)
        check("printf conversion refused", r.get("verdict") == "refused")

        # vetted edit adopting the pending suggestion word for word:
        # accepted at once, the suggestion's author is credited
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "de", "text": "Ein einfacher Satz.",
            "kind": "edit", "request_id": "e1", "token": vetted_token})
        r = json.loads(body)
        check("vetted edit adopts suggestion", st == 200 and r.get("stored") and
              r.get("adopted") is True, body[:300])
        st, _, body = get(port, "/api/unit", {"key": "Sample_Plain", "lang": "de"})
        u3 = json.loads(body)
        check("adopted variant accepted", u3["status"] == "accepted" and
              u3["accepted"]["text"] == "Ein einfacher Satz.", u3["status"])

        # karma: newcomer earned plain+1 through the adoption
        st, _, body = get(port, "/ledger", {"identity": "newcomer"})
        check("karma +1 ledger to suggestion author", st == 200 and "+1" in body)
        # hermes edits directly: a clean edit by a vetted identity lands at once
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "de", "text": "Ein schlichter Satz.",
            "kind": "edit", "request_id": "e2", "token": vetted_token})
        r = json.loads(body)
        check("vetted own edit accepted", r.get("status") == "accepted", body[:200])
        st, _, body = get(port, "/ledger", {"identity": "hermes"})
        check("hermes karma from own edit", st == 200 and "+1" in body)

        # challenger rule: two upvotes elect a challenger
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "de", "text": "Ein simpler Satz.",
            "request_id": "c1", "token": pending_token})
        chal = json.loads(body)["variant"]
        for tok_ in (maint_token, vetted_token):
            get(port, "/api/vote", {"key": "Sample_Plain", "lang": "de",
                                    "variant": chal, "dir": "up", "token": tok_})
        st, _, body = get(port, "/api/unit", {"key": "Sample_Plain", "lang": "de"})
        u4 = json.loads(body)
        check("challenge won", u4["accepted"]["text"] == "Ein simpler Satz.",
              u4["accepted"]["text"])
        st, _, body = get(port, "/api/unit", {"key": "Sample_Plain", "lang": "de"})
        u4b = json.loads(body)
        ch = next(v for v in u4b["variants"] if v["hash"] == chal)
        check("accepted variant score", ch["score"] == 2)

        # a downvote contests the accepted text
        st, _, body = get(port, "/api/vote", {
            "key": "Sample_Plain", "lang": "de", "variant": chal,
            "dir": "down", "token": maint_token})
        r = json.loads(body)
        check("contested flagged", r.get("contested") or
              json.loads(get(port, "/api/unit", {"key": "Sample_Plain", "lang": "de"})[2])["status"] == "contested")

        # a gender token is a dictionary seed a translator may override
        # (Mike ruling 2026-12-26): the three tokens pass, anything else is refused
        st, _, body = get(port, "/api/propose", {
            "key": "Rat_Gender", "lang": "de", "text": "feminine", "token": vetted_token})
        r = json.loads(body)
        check("gender token override accepted", r.get("verdict") != "refused", body[:200])
        st, _, body = get(port, "/api/propose", {
            "key": "Rat_Gender", "lang": "de", "text": "Female", "token": vetted_token})
        r = json.loads(body)
        check("gender token: a non-token refused",
              r.get("verdict") == "refused" and
              any(f_["check"] == "family_rules" for f_ in r.get("report", {}).get("findings", [])),
              body[:200])

        # stored form guided flow
        st, _, body = get(port, "/api/propose", {
            "key": "Rat_Name_Gen", "lang": "ru", "text": "крысы",
            "mode": "stored_form", "kind": "edit", "token": vetted_token})
        r = json.loads(body)
        check("stored form via guided mode", st == 200 and r.get("stored") and
              r.get("verdict") != "refused", body[:300])
        st, _, body = get(port, "/api/propose", {
            "key": "Rat_Name_Gen", "lang": "ru", "text": "крыса",
            "mode": "stored_form", "token": vetted_token})
        check("stored-form noop refused", json.loads(body).get("verdict") == "refused")

        # the role profile (bd mu2f, Mike 2026-12-26): a language that does
        # not store a distinct form for a role does not expose it - the unit
        # is covered and the API refuses; a cased language keeps the no-op rule
        st, _, body = get(port, "/api/propose", {
            "key": "Rat_Name_Objective", "lang": "de", "text": "Ratte",
            "mode": "stored_form", "token": vetted_token, "dry_run": 1})
        r = json.loads(body)
        check("objective not exposed in a language without the case",
              st == 200 and r.get("verdict") == "refused" and
              any(f_["check"] == "stored_form_not_carried"
                  for f_ in r.get("report", {}).get("findings", [])),
              f"st={st} " + body[:300])
        st, _, body = get(port, "/api/propose", {
            "key": "Rat_Name_Objective", "lang": "ru", "text": "крыса",
            "mode": "stored_form", "token": vetted_token, "dry_run": 1})
        check("objective copy refused in a cased language",
              json.loads(body).get("verdict") == "refused", body[:300])
        st, _, body = get(port, "/api/unit", {"key": "Rat_Name_Objective", "lang": "de"})
        uo = json.loads(body)
        check("not-carried unit is covered and out of the queues",
              uo["status"] == "covered", str(uo.get("status")))
        w = json.loads(get(port, "/api/work", {"lang": "de", "status": "missing",
                                               "family": "stored_form"})[2])
        check("work queue hides not-carried forms",
              not any(x["key"] == "Rat_Name_Objective" for x in w["units"]), w["total"])
        st, _, body = get(port, "/unit?key=Rat_Name_Objective&lang=de")
        check("not-carried unit page: no form, says why",
              st == 200 and "nothing to propose" in body and
              'name=preview' not in body and "does not change a name" in body)
        sys.path.insert(0, os.path.dirname(HERE))
        import nlg_keys as _nk
        check("nlg_keys role profile", _nk.stores_role("ru", "Objective")
              and not _nk.stores_role("he", "Objective")
              and _nk.stores_role("de", "Gen")
              and _nk.carries_role("de", "Rat_Name_Gen")
              and not _nk.carries_role("de", "Rat_Name_Objective"))

        # Simplified vs Traditional (bd wrgv): the validator, no server needed
        sys.path.insert(0, HERE)
        import checks as _checks

        def zh(lang, text):
            rep_ = _checks.Report()
            _checks.zh_variant_check(rep_, lang, text)
            return rep_.verdict, [f_["check"] for f_ in rep_.findings]
        check("zh-rTW: Simplified sentence refused",
              zh("zh-rTW", "这是斯巴达")[0] == "refused", zh("zh-rTW", "这是斯巴达"))
        check("zh-rTW: one Simplified character is a warning",
              zh("zh-rTW", "翻译")[0] == "proposed_with_warnings")
        check("zh-rTW: shared Taiwan usage is clean",
              zh("zh-rTW", "吃掉10份食物") == ("clean", []), zh("zh-rTW", "吃掉10份食物"))
        check("zh-rCN: Traditional refused",
              zh("zh-rCN", "瘴氣雲")[0] == "refused", zh("zh-rCN", "瘴氣雲"))
        check("zh-rCN: Simplified clean", zh("zh-rCN", "为什么") == ("clean", []))
        check("zh variant table loaded", len(_checks.ZH_SIMP_ONLY) > 2000)
        # agreement variants: the EN alias (@string/Char_Hit) resolves before
        # the structure and budget checks (bd njhw)
        st, _, body = get(port, "/api/propose", {
            "key": "Char_Hit_m", "lang": "ru", "text": "{0} бьёт {1:obj}",
            "mode": "agreement", "dry_run": "1", "token": vetted_token})
        r = json.loads(body)
        check("agreement alias: slotted proposal clean",
              r.get("verdict") == "clean", body[:400])
        st, _, body = get(port, "/api/propose", {
            "key": "Char_Hit_m", "lang": "ru", "text": "слот потерян",
            "mode": "agreement", "dry_run": "1", "token": vetted_token})
        r = json.loads(body)
        check("agreement alias: slot-less refused", r.get("verdict") == "refused")
        st, _, body = get(port, "/api/unit", {"key": "Char_Hit_m", "lang": "ru"})
        u = json.loads(body)
        check("unit exposes base/role/resolved base text",
              u.get("base") == "Char_Hit" and u.get("role") == "m" and
              u.get("base_text") == "{0} hit {1:obj}" and
              u.get("base_text_lang") == "{0} ударил {1:obj}",
              json.dumps(u.get("base")) + "/" + str(u.get("role")))
        st, _, body = get(port, "/api/propose", {
            "key": "Char_Hit_f", "lang": "ru", "text": "{0} бьёт {1:obj}",
            "mode": "agreement", "dry_run": "1", "token": vetted_token})
        r = json.loads(body)
        check("escaped alias form resolves", r.get("verdict") == "clean",
              body[:300])
        st, _, body = get(port, "/api/unit", {"key": "Char_Hit_f", "lang": "ru"})
        check("escaped alias unit base_text",
              json.loads(body)["base_text"] == "{0} hit {1:obj}")

        # work queue carries real EN text, widths, total and has_more (bd qpju)
        st, _, body = get(port, "/api/work", {"lang": "de", "status": "missing",
                                              "limit": 5})
        w = json.loads(body)
        check("work queue en text and width",
              w["units"] and all(x["en"] and x["en_width"] > 0 for x in w["units"]),
              json.dumps(w)[:200])
        st, _, body = get(port, "/api/work", {"lang": "ru", "status": "missing",
                                              "limit": 1})
        w = json.loads(body)
        check("work queue total/has_more", w["total"] > w["count"] and
              w["has_more"] is True, f"total={w['total']} count={w['count']}")
        st, _, body = get(port, "/api/work", {"lang": "de", "status": "missing",
                                              "ref": "ru"})
        w2 = json.loads(body)
        check("work queue ref pivot fills ref.ru",
              all(x["ref"].get("ru") for x in w2["units"]), json.dumps(w2)[:200])

        # budget checks: EN-also-over is a warning; surface overrides (bd rfm2)
        sys.path.insert(0, HERE)
        import checks
        rep = checks.check_candidate(
            "de", "Fake_Title_Long", "x" * 40, {"Fake_Title_Long": "y" * 40}, {},
            width_fn=lambda t: 10.0 * len(t))
        check("budget EN-also-over warning not error", not rep.errors and
              any(f["check"] == "budget" and f["severity"] == "warning"
                  for f in rep.findings))
        rep_hard = checks.check_candidate(
            "de", "Fake_Title_Long", "x" * 40, {"Fake_Title_Long": "short"}, {},
            width_fn=lambda t: 10.0 * len(t))
        check("budget hard-clip overflow is a warning, never an error",
              not rep_hard.errors and rep_hard.verdict == "proposed_with_warnings"
              and any(f["check"] == "budget" and f["severity"] == "warning"
                      and "clips" in f["message"] for f in rep_hard.findings),
              rep_hard.findings)
        st, _, body = get(port, "/api/propose", {
            "key": "Wnd_Title_Btn", "lang": "de",
            "text": "Ein sehr langer Knopftext, der nicht in den Knopf passt",
            "dry_run": "1", "token": vetted_token})
        r = json.loads(body)
        check("hard-clip over-budget dry run allowed with a warning",
              r.get("verdict") == "proposed_with_warnings"
              and any(f["check"] == "budget" and f["severity"] == "warning"
                      for f in r.get("report", {}).get("findings", [])),
              body[:300])
        rep2 = checks.check_candidate(
            "de", "Fake_Title_Long", "x" * 40, {"Fake_Title_Long": "y" * 40}, {},
            width_fn=lambda t: 10.0 * len(t),
            declared_budget=("description", None, False))
        check("declared surface override reclasses", rep2.surface == "description" and
              rep2.origin == "declared" and not rep2.errors)
        # multiline strings have no single-line width budget (not limited)
        ml_s, ml_l, ml_h, ml_o = checks.budget_for(
            "Sample_Multiline", "First line\\nSecond line")
        check("multiline budget is not limited",
              ml_s == "multiline" and ml_l is None and not ml_h
              and ml_o == "not_limited", (ml_s, ml_l, ml_h, ml_o))
        ml_s2, ml_l2, ml_h2, ml_o2 = checks.budget_for(
            "Sample_Multiline", "First line\\nSecond line",
            ("label", 130, True, "classified"))
        check("stale classified multiline label budget ignored",
              ml_s2 == "multiline" and ml_l2 is None
              and ml_o2 == "not_limited", (ml_s2, ml_l2, ml_o2))
        ml_s3, ml_l3, ml_h3, ml_o3 = checks.budget_for(
            "Sample_Multiline", "First line\\nSecond line",
            ("label", 130, True, "declared"))
        check("explicit declared multiline budget still wins",
              ml_s3 == "label" and ml_l3 == 130 and ml_h3 is True
              and ml_o3 == "declared", (ml_s3, ml_l3, ml_h3, ml_o3))
        rep_ml = checks.check_candidate(
            "de", "Sample_Multiline", "Erste Zeile\\nZweite Zeile",
            {"Sample_Multiline": "First line\\nSecond line"}, {},
            width_fn=lambda t: 10.0 * len(t))
        check("multiline budget check has no budget finding",
              not any(f["check"] == "budget" for f in rep_ml.findings),
              rep_ml.findings)
        import key_class
        rec_ml = key_class.classify_key(
            "Sample_Multiline", "plain", "First line\\nSecond line")
        check("multiline classifier: wrap layout, no limit",
              rec_ml["surface"] == "multiline" and rec_ml["limit"] is None
              and rec_ml["layout"] == "wrap" and not rec_ml["hard"], rec_ml)
        td_key = "Caves_TileDescBookshelf"
        td_en = "Who would need a bookshelf in a cave?"
        td_s, td_l, td_h, td_o = checks.budget_for(td_key, td_en)
        check("tile description is a wrapping surface, not a clipped label",
              td_s == "description" and td_l is None and not td_h,
              (td_s, td_l, td_h, td_o))
        rec_td = key_class.classify_key(td_key, "plain", td_en)
        check("tile description classifier: wrap layout, no limit",
              rec_td["surface"] == "description" and rec_td["limit"] is None
              and rec_td["layout"] == "wrap" and not rec_td["hard"], rec_td)
        for k, en, want in (
            ("town_deco_mud_desc", "Thawed soil in this permafrost area.",
             "description"),
            ("MeleeWeapon_Info4a", "It was balanced to make it faster.",
             "description"),
            ("HealerNPC_Message1", "Free treatment for every adventurer!",
             "log"),
            ("Using_Failed_Because_Blind",
             'You cannot use "{0}" while blinded.', "description"),
            ("Blacksmith_Verify5", "It's a junk, the quality is too poor!",
             "description"),
            ("town_table_fortune_desc",
             "This table is covered with a silk tablecloth.", "description"),
        ):
            rr = key_class.classify_key(k, "plain", en)
            check("text-like heuristic wraps instead of clipping: " + k,
                  rr["surface"] == want and rr["limit"] is None
                  and not rr["hard"] and rr["layout"] == "wrap", rr)
        wf10 = lambda t: 10.0 * len(t)  # noqa: E731
        check("soft wrap compares line count, not natural width",
              not checks.budget_overflows(
                  "abcdefgh ij", "abcdefgh ij", 100, False, "wrap", wf10)
              and checks.budget_overflows(
                  "aaaaaaaaaa bbbbbbbbbb cccccccccc",
                  "aaaaaaaaaa bbbbbbbbbb", 100, False, "wrap", wf10)
              and checks.budget_overflows(
                  "abcdefgh ij", "abcdefgh ij", 100, True, "clip", wf10))
        rep_gt = checks.check_candidate(
            "de", "Rat_Gender", "feminine",
            {"Rat_Gender": "masculine", "Rat_Name": "rat"},
            {"Rat_Name": "rat"},
            width_fn=lambda t: 10.0 * len(t))
        check("gender token: untranslated name warns without crashing",
              any(f["check"] == "gender_of_untranslated_name"
                  for f in rep_gt.findings), rep_gt.findings)
        st, _, body = get(port, "/api/budget", {
            "key": "Wnd_Title_Btn", "surface": "title", "limit": "30",
            "token": maint_token, "request_id": "b1"})
        check("budget override set", json.loads(body).get("surface") == "title" and
              json.loads(body).get("origin") == "declared", body[:200])
        st, _, body = get(port, "/api/unit", {"key": "Wnd_Title_Btn", "lang": "de"})
        check("budget override visible in unit",
              json.loads(body)["budget"]["origin"] == "declared")
        st, _, body = get(port, "/api/work", {"lang": "de", "status": "accepted",
                                              "over_budget": "1"})
        wob = json.loads(body)
        check("over-budget queue: genuine only, en_over split",
              all(not u.get("en_over") for u in wob["units"]) and
              wob.get("en_also_over_count", 0) >= 0, json.dumps(wob)[:200])
        st, _, body = get(port, "/api/budget", {
            "key": "Wnd_Title_Btn", "limit": "20", "token": maint_token,
            "request_id": "b2"})
        st, _, body = get(port, "/api/work", {"lang": "de", "status": "accepted",
                                              "over_budget": "1",
                                              "include": "en_also_over"})
        wob2 = json.loads(body)
        check("over-budget include=en_also_over",
              all(u.get("en_over") for u in wob2["units"]) and
              wob2["en_also_over_count"] >= 1, json.dumps(wob2)[:200])
        st, _, body = get(port, "/api/budget", {
            "key": "Wnd_Title_Btn", "surface": "description", "limit": "30",
            "hard": "0", "token": maint_token, "request_id": "b3"})
        st, _, body = get(port, "/api/work", {
            "lang": "de", "status": "accepted", "over_budget": "1",
            "ref": "de"})
        wob3 = json.loads(body)
        hit = [u for u in wob3["units"] if u["key"] == "Wnd_Title_Btn"]
        check("over-budget wrap surface is genuine with en/ref and lines",
              len(hit) == 1 and not hit[0].get("en_over")
              and hit[0].get("en") == "Press"
              and (hit[0].get("ref") or {}).get("de") == "Drücken"
              and hit[0].get("layout") == "wrap"
              and hit[0].get("lines", 0) > hit[0].get("en_lines", 1),
              json.dumps(wob3)[:300])
        st, _, body = get(port, "/work", {
            "lang": "de", "status": "accepted", "over_budget": "1",
            "ref": "de"})
        check("over-budget page shows English source and line counts",
              st == 200 and "<span class=en>Press</span>" in body
              and "lines / source" in body and "Drücken" in body,
              body[:200])
        st, _, body = get(port, "/api/budget", {
            "key": "Wnd_Title_Btn", "token": pending_token})
        check("budget override needs maintainer",
              json.loads(body).get("error") == "not_maintainer")

        # en suggestion cannot self-accept; en edit refused outright
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "en", "text": "A plain line.",
            "kind": "edit", "token": maint_token})
        check("en edit refused", json.loads(body).get("error") == "en_no_edit")

        # render
        st, _, body = get(port, "/api/render", {"key": "Char_Hit", "lang": "de"})
        r = json.loads(body)
        acc = r["accepted"] or []
        check("render samples", st == 200 and len(acc) >= 2, body[:200])
        st, _, body = get(port, "/api/render", {"key": "Armor_Info4", "lang": "de"})
        ra = json.loads(body)
        aa = ra["accepted"] or []
        check("render: count slots show plural phrases, no leftover slots",
              st == 200 and aa and all(
                  "{0}" not in x["sample"] and "{1" not in x["sample"]
                  and "{2" not in x["sample"] and "unfilled_slot" not in x["finding"]
                  for x in aa), aa[:2])
        check("render: args list mapped values, not the bare label",
              aa and all("the hero ->" not in x["args"] for x in aa)
              and any("1=1 point" in x["args"] and "2=1 strength" in x["args"]
                      for x in aa), aa[:2])
        st, _, body = get(port, "/api/tm", {"q": "ударил", "lang": "ru"})
        tm = json.loads(body)
        check("assist: /api/tm finds accepted translations",
              st == 200 and tm["count"] >= 1
              and any(m["key"] == "Char_Hit" for m in tm["matches"]),
              body[:200])
        st, _, body = get(port, "/api/tm", {"q": "Kick", "lang": "ru"})
        tm_src = json.loads(body)
        check("assist: /api/tm searches the English source too",
              st == 200 and any(m["key"] == "AC_Kick"
                                for m in tm_src["matches"]), body[:200])
        st, _, body = get(port, "/api/tm", {"q": "Пнуь", "lang": "ru",
                                            "fuzzy": "1"})
        tm_fz = json.loads(body)
        check("assist: /api/tm fuzzy=1 tolerates one-character typos",
              st == 200 and tm_fz.get("fuzzy") is True
              and any(m["key"] == "AC_Kick" for m in tm_fz["matches"]),
              body[:200])
        st, _, body = get(port, "/api/suggest", {"key": "Char_Hit", "lang": "de"})
        sg = json.loads(body)
        check("assist: /api/suggest lists references of the same key",
              st == 200 and any(r["lang"] == "ru" for r in sg["references"])
              and any(r["lang"] == "en" for r in sg["references"]),
              json.dumps(sg)[:300])
        check("assist: /api/suggest exposes close-language references",
              isinstance(sg.get("close_languages"), list)
              and isinstance(sg.get("close_references"), list), json.dumps(sg)[:300])
        st, _, body = get(port, "/api/suggest", {"key": "NoSuch_Key_123",
                                                 "lang": "de"})
        check("assist: /api/suggest unknown key is 404 no_key",
              st == 404 and json.loads(body).get("error") == "no_key",
              (st, body[:120]))
        st, _, body = get(port, "/llms.txt")
        check("assist: llms.txt documents tm and suggest",
              "/api/tm" in body and "/api/suggest" in body)
        st, _, body = get(port, "/AGENTS.md")
        check("assist: AGENTS.md documents tm and suggest",
              "/api/tm" in body and "/api/suggest" in body)
        st, _, body = get(port, "/mcp-doc")
        check("docs: /mcp-doc covers ChatGPT/Claude web connectors",
              st == 200 and "ChatGPT / Claude web connectors" in body
              and "2025-06-18" in body and "l10n.nyrds.net/mcp" in body,
              body[:200])
        st, _, body = get(port, "/")
        navpart = body.split("<nav>")[1].split("</nav>")[0]
        check("plumbing: llms.txt is not in the human nav",
              "llms.txt" not in navpart and "href=/llms.txt" in body)
        st, _, body = get(port, "/unit?key=Char_Hit&lang=de")
        check("jargon: the unit form no longer cites the API door",
              "The API door" not in body
              and "name=action value=check" in body)

        # work queue + pivot
        st, _, body = get(port, "/api/work", {"lang": "de", "status": "missing"})
        w = json.loads(body)
        check("work queue", st == 200 and
              any(x["key"] == "Rat_Name_Gen" for x in w["units"]))
        st, _, body = get(port, "/api/work", {"lang": "de", "status": "missing",
                                              "ref": "ru"})
        w2 = json.loads(body)
        check("pivot: present in ru, missing in de",
              all("Sample_Plain" != x["key"] for x in w2["units"]))
        check("work: close-language reference fields",
              isinstance(w.get("close_languages"), list)
              and w.get("suggested_ref")
              and all(isinstance(x.get("close_refs"), dict) for x in w["units"]),
              json.dumps({k: w.get(k) for k in ("suggested_ref", "close_languages")}))

        # comments
        st, _, body = get(port, "/api/comment", {
            "key": "Char_Hit", "lang": "de", "text": "needs dative here?",
            "token": vetted_token, "request_id": "cm1"})
        check("comment stored", json.loads(body).get("commented") is True)

        # source sync: EN change marks translations stale
        files = {"en": {}, "de": {}, "ru": {}}
        # read current en state from the site and change AC_Kick
        st, _, body = get(port, "/api/export", {"lang": "en", "format": "json"})
        en_state = json.loads(body)["strings"]
        en_state["AC_Kick"] = "Kick much harder"
        import gzip, base64
        payload = base64.b64encode(gzip.compress(json.dumps(
            {"commit": "c0ffee", "locales": {"en": en_state}}).encode())).decode()
        st, _, body = get(port, "/api/source_sync", {
            "payload": payload, "request_id": "s1", "token": maint_token})
        r = json.loads(body)
        check("source sync ran", r.get("synced") and r.get("changed_en") == 1, body[:200])
        check("stale marked", r.get("stale_marked", 0) >= 1)
        st, _, body = get(port, "/api/unit", {"key": "AC_Kick", "lang": "de"})
        check("de AC_Kick stale", json.loads(body)["status"] == "stale")

        # no-op: identical to the accepted text -> warning at dry_run,
        # refused on a real submit (bd bw0k)
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "de", "text": "Ein simpler Satz.",
            "dry_run": "1", "token": vetted_token})
        r = json.loads(body)
        check("no-op dry_run not clean", r.get("verdict") != "clean" and
              any(f["check"] == "no_op" for f in r["report"]["findings"]), body[:200])
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "de", "text": "Ein simpler Satz.",
            "token": vetted_token, "request_id": "noop-1"})
        r = json.loads(body)
        check("no-op submit refused", r.get("verdict") == "refused" and
              r.get("stored") is False, body[:200])

        # moderation: maintainer rejects a stored proposal
        st, _, body = get(port, "/api/propose", {
            "key": "Wnd_Title_Btn", "lang": "de", "text": "Klicken",
            "token": pending_token, "request_id": "m1"})
        var = json.loads(body).get("variant")
        check("pending proposal stored for review", var is not None, body[:200])
        st, _, body = get(port, "/api/moderate", {
            "action": "reject", "variant": var, "key": "Wnd_Title_Btn",
            "lang": "de", "token": maint_token})
        check("moderate reject", json.loads(body).get("ok") is True)
        st, _, body = get(port, "/api/moderate", {
            "action": "reject", "variant": var, "key": "Wnd_Title_Btn",
            "lang": "de", "token": pending_token})
        check("moderate needs maintainer", json.loads(body).get("error") == "not_maintainer")

        # review queue
        st, _, body = get(port, "/review", {"token": maint_token})
        check("review page", st == 200 and "newcomer" in body)
        st, _, body = get(port, "/api/review", {"token": maint_token})
        rq = json.loads(body)
        check("review api has pending proposals", "queue" in rq and "pending" in rq)

        # ---- the human write path (bd wmw3 / bd 2128) ----
        # 1. the identity page sets a session cookie on a claim
        req = urllib.request.Request(
            f"http://127.0.0.1:{port}/identity?claim=humanqa")
        with urllib.request.urlopen(req, timeout=10) as r:
            setc = r.headers.get("Set-Cookie", "")
            page = r.read().decode("utf-8")
        check("claim sets session cookie", "l10n_session=" in setc and
              "HttpOnly" in setc and "SameSite=Lax" in setc, setc[:80])
        hq_token = re.search(r"token: <code>([0-9a-f]+)</code>", page)
        check("claim page shows token once", hq_token is not None)
        hq_tok = hq_token.group(1) if hq_token else ""
        hq_rec = re.search(r"recovery token: <code>([0-9a-f]+)</code>", page)
        check("claim page shows the recovery token once", hq_rec is not None)

        # identity recovery (qa report: token shown once, no recovery)
        st, _, body = get(port, "/api/identity_recover", {
            "name": "recoverme", "recovery_token": "wrong"})
        check("recovery: wrong recovery token refused",
              st == 403 and json.loads(body).get("error") == "invalid_recovery",
              (st, body[:120]))
        st, _, body = get(port, "/api/identity_recover", {
            "name": "recoverme", "recovery_token": recover_secret})
        rec = json.loads(body)
        check("recovery: valid recovery token issues a new token pair",
              st == 200 and rec.get("token") and rec.get("recovery_token")
              and rec.get("identity") == "recoverme"
              and rec.get("token") != recover_token, rec)
        st, _, body = get(port, "/api/identity_view", {"token": recover_token})
        check("recovery: the old token stops working",
              json.loads(body).get("identity") is None, body[:120])
        st, _, body = get(port, "/api/identity_view", {"token": rec["token"]})
        check("recovery: the new token works",
              json.loads(body).get("identity", {}).get("name") == "recoverme")
        st, _, body = get(port, "/api/identity_recover", {
            "name": "recoverme", "recovery_token": recover_secret})
        check("recovery: the recovery token rotates after use",
              st == 403, (st, body[:120]))
        st, _, body = get(port, "/identity")
        check("identity page offers the recovery form",
              "recover an identity" in body and "recover_token" in body)

        # 2. the cookie alone carries the identity (no token in the URL)
        st, _, body = get(port, "/identity")
        check("identity page has token entry form", "enter your token" in body)
        cookie_hdr = setc.split(";")[0]
        st, _, body = get_with_cookie(port, "/unit",
                                      {"key": "Sample_Plain", "lang": "de",
                                       "preview": "Ein simplere Satz.", "mode": ""},
                                      cookie_hdr)
        check("cookie identity: submit button appears", "Submit" in body and
              "method=post" in body, "no submit button")
        html_body = body.split("</style>", 1)[-1]
        check("mobile M8: cookie session hides the token password field",
              "type=password" not in html_body, html_body[:200])

        # 3. a passing check renders the POST submit form; a plain POST stores
        post_body = urllib.parse.urlencode({
            "action": "propose", "key": "Sample_Plain", "lang": "de",
            "preview": "Ein postlicher Satz.", "request_id": "post-1",
            "token": ""})
        st, hd, body = post_form(port, "/unit", post_body,
                                 headers={"Cookie": cookie_hdr})
        check("post submit redirects", st == 303 and "/unit?" in
              hd.get("Location", ""), f"{st} {hd.get('Location','')[:80]}")
        loc = hd.get("Location", "")
        st, _, body = get(port, loc if loc.startswith("/") else "/" + loc)
        check("submitted variant appears", "postlicher Satz" in body and
              "stored" in body, body[-300:])

        # 4. a vote through a POST form (cookie identity)
        st, _, body = get_with_cookie(port, "/unit",
                                      {"key": "Sample_Plain", "lang": "de"},
                                      cookie_hdr)
        m = re.search(r'name=variant value="([0-9a-f]+)"', body)
        check("unit page has vote forms", m is not None)
        if m:
            # vote on a variant authored by someone else (self-votes are refused)
            st, _, body = get(port, "/api/unit", {"key": "Sample_Plain", "lang": "de"})
            u = json.loads(body)
            other = next(x for x in u["variants"]
                         if x["author"] not in ("humanqa", "hermes", "r14qa"))
            var_hash = other["hash"]
            before = other["score"]
            post_body = urllib.parse.urlencode({
                "action": "vote", "key": "Sample_Plain", "lang": "de",
                "variant": var_hash, "dir": "up"})
            st, hd, _ = post_form(port, "/unit", post_body,
                                  headers={"Cookie": cookie_hdr})
            check("post vote redirects", st == 303, str(st))
            # every identity's vote counts, including a pending one
            st, _, body = get(port, "/api/unit", {"key": "Sample_Plain", "lang": "de"})
            u = json.loads(body)
            v = next(x for x in u["variants"] if x["hash"] == var_hash)
            check("pending post vote counted on the page", v["score"] == before + 1,
                  f"{v['score']} (was {before})")
            post_body = urllib.parse.urlencode({
                "action": "vote", "key": "Sample_Plain", "lang": "de",
                "variant": var_hash, "dir": "up", "token": q_token})
            st, hd, _ = post_form(port, "/unit", post_body)
            check("second pending post vote redirects", st == 303, str(st))
            st, _, body = get(port, "/api/unit", {"key": "Sample_Plain", "lang": "de"})
            u = json.loads(body)
            v = next(x for x in u["variants"] if x["hash"] == var_hash)
            check("both pending votes counted on the page", v["score"] == before + 2,
                  f"{v['score']} (was {before})")
            post_body = urllib.parse.urlencode({
                "action": "vote", "key": "Sample_Plain", "lang": "de",
                "variant": var_hash, "dir": "up", "token": vetted_token})
            st, hd, _ = post_form(port, "/unit", post_body)
            check("vetted post vote redirects", st == 303, str(st))

        # 5. a comment through the POST form
        post_body = urllib.parse.urlencode({
            "action": "comment", "key": "Sample_Plain", "lang": "de",
            "ctext": "comment via the human form"})
        st, hd, _ = post_form(port, "/unit", post_body,
                              headers={"Cookie": cookie_hdr})
        check("post comment accepted", st == 303, str(st))
        st, _, body = get(port, "/unit", {"key": "Sample_Plain", "lang": "de"})
        check("comment renders", "comment via the human form" in body)

        # 6. a state-changing POST without identity is refused
        post_body = urllib.parse.urlencode({
            "action": "propose", "key": "Sample_Plain", "lang": "de",
            "preview": "Anon text.", "token": ""})
        st, hd, _ = post_form(port, "/unit", post_body)
        check("anon post refused", "err=" in hd.get("Location", "") or st == 303)

        # 7. maintainer accept through the review POST form
        st, _, body = get(port, "/api/review", {"token": maint_token})
        pend = json.loads(body)["pending"]
        target = next((p for p in pend if p["key"] == "Sample_Plain" and
                       p["lang"] == "de" and p["text"] == "Ein postlicher Satz."), None)
        check("pending proposal in review queue", target is not None,
              json.dumps(pend)[:200])
        if target:
            post_body = urllib.parse.urlencode({
                "action": "moderate", "maction": "accept",
                "variant": target["hash"], "key": "Sample_Plain",
                "lang": "de", "token": maint_token})
            st, hd, _ = post_form(port, "/review", post_body)
            check("review post accept redirects", st == 303, str(st))
            st, _, body = get(port, "/api/unit", {"key": "Sample_Plain", "lang": "de"})
            check("moderate accept applied",
                  json.loads(body)["accepted"]["text"] == "Ein postlicher Satz.")

        # 8. export matches the accepted state
        st, _, body = get(port, "/api/export_state", {"token": maint_token})
        es_state = json.loads(body)
        check("export_state carries the missing-key omit list",
              st == 200 and "omit" in es_state
              and "Rat_Name_Gen" in es_state["omit"].get("de", [])
              and "AC_Kick" not in es_state["omit"].get("de", [])
              and es_state.get("omit", {}).get("en") is None,
              json.dumps(es_state.get("omit"))[:300])
        sys.path.insert(0, HERE)
        import exporter as exp_mod
        sample_xml = (b'<?xml version="1.0" encoding="utf-8"?>\n<resources>\n'
                      b'    <string name="Keep">alt &amp; x</string>\n'
                      b'    <string name="Drop">old</string>\n</resources>\n')
        out_xml = exp_mod.splice(sample_xml, {"Keep": "a & b < c", "Drop": None})
        check("exporter: raw value escaped once, not double-escaped",
              b"a &amp; b &lt; c" in out_xml and b"&amp;amp;" not in out_xml,
              out_xml)
        check("exporter: None removes the entry from xml",
              b'name="Drop"' not in out_xml and b'name="Keep"' in out_xml, out_xml)
        utf8_xml = ('<?xml version="1.0" encoding="utf-8"?>\n<resources>\n'
                    '    <string name="Before">Привет — café</string>\n'
                    '    <string name="Change">старое — значение</string>\n'
                    '    <string name="Drop">удалить</string>\n'
                    '    <string name="EmptyRemove"/>\n'
                    '    <string name="EmptyFill"/>\n'
                    '    <string name="After">日本語</string>\n'
                    '</resources>\n').encode("utf-8")
        utf8_out = exp_mod.splice(utf8_xml, {
            "Change": "новое — значение", "Drop": None,
            "EmptyRemove": None, "EmptyFill": "теперь текст"})
        import xml.etree.ElementTree as ET
        try:
            root = ET.fromstring(utf8_out)
            got = {e.get("name"): e.text for e in root.findall("string")}
        except Exception as ex:  # noqa: BLE001
            got = {"__error__": str(ex)}
        check("exporter: utf-8 entries before/after splice stay intact",
              got.get("Before") == "Привет — café"
              and got.get("Change") == "новое — значение"
              and got.get("After") == "日本語"
              and "Drop" not in got and "EmptyRemove" not in got
              and got.get("EmptyFill") == "теперь текст",
              (utf8_out[:300], got))
        st, _, body = get(port, "/api/export", {"lang": "de", "format": "json"})
        ex = json.loads(body)["strings"]
        check("export carries accepted state", ex.get("Sample_Plain") ==
              "Ein postlicher Satz.", ex.get("Sample_Plain"))
        st, hd_jl, body = get(port, "/api/export", {"lang": "de",
                                                     "format": "jsonl"})
        jl_rows = [json.loads(ln) for ln in body.splitlines() if ln.strip()]
        jl_map = {a: b for a, b in jl_rows}
        check("export jsonl is the desktop game's strings_XX.json",
              st == 200 and "ndjson" in hd_jl.get("Content-Type", "")
              and all(len(x) == 2 for x in jl_rows)
              and jl_map.get("Sample_Plain") == ex.get("Sample_Plain"),
              body[:200])

        # 9. rate limits on real writes: 31 proposals hit the cap
        rl_hit = False
        for i in range(31):
            st_, _, body_ = get(port, "/api/propose", {
                "key": "Sample_Plain", "lang": "ru",
                "text": f"вариант номер {i} для лимита",
                "token": hq_tok or pending_token})
            if st_ == 429:
                rl_hit = True
                break
        check("rate limit hits at 31st proposal", rl_hit)

        # 10. request_id idempotency on a real write (vote)
        st, _, body = get(port, "/api/unit", {"key": "AC_Kick", "lang": "de"})
        u = json.loads(body)
        acc_hash = (u["accepted"] or {}).get("hash")
        st, _, body = get(port, "/api/vote", {
            "key": "AC_Kick", "lang": "de", "variant": acc_hash, "dir": "up",
            "token": vetted_token, "request_id": "vote-idem-1"})
        r1 = json.loads(body)
        st, _, body = get(port, "/api/vote", {
            "key": "AC_Kick", "lang": "de", "variant": acc_hash, "dir": "up",
            "token": vetted_token, "request_id": "vote-idem-1"})
        r2 = json.loads(body)
        check("vote request_id idempotent", r1 == r2)

        # mcp door: the bare method alias still works
        st, r = post_json(port, "/mcp", {"jsonrpc": "2.0", "id": 1, "method": "unit",
                                         "params": {"key": "Char_Hit", "lang": "de"}})
        check("mcp unit", st == 200 and r["result"]["accepted"]["text"].startswith("{0} trifft"))
        st, r = post_json(port, "/mcp", {"jsonrpc": "2.0", "id": 2, "method": "propose",
                                         "params": {"key": "Char_Hit", "lang": "de",
                                                    "text": "%s trifft %s",
                                                    "token": vetted_token}})
        check("mcp propose refused", r["result"].get("verdict") == "refused" or
              r.get("error") is not None)

        # real MCP endpoint (bd ggrp): initialize / tools/list / tools/call,
        # spec error codes, request id echoed
        st, r = post_json(port, "/mcp", {"jsonrpc": "2.0", "id": 7, "method": "initialize",
                                         "params": {"protocolVersion": "2024-11-05"}})
        check("mcp initialize", st == 200 and r["result"]["protocolVersion"] and
              "tools" in r["result"]["capabilities"] and
              r["result"]["serverInfo"]["name"], json.dumps(r)[:200])
        st, r = post_json(port, "/mcp", {"jsonrpc": "2.0", "id": 71, "method": "initialize",
                                         "params": {"protocolVersion": "2025-06-18"}})
        check("mcp initialize negotiates 2025-06-18",
              r["result"]["protocolVersion"] == "2025-06-18", json.dumps(r)[:200])
        st, r = post_json(port, "/mcp", {"jsonrpc": "2.0", "id": 72, "method": "initialize",
                                         "params": {"protocolVersion": "1999-01-01"}})
        check("mcp initialize falls back to latest supported version",
              r["result"]["protocolVersion"] == "2025-06-18", json.dumps(r)[:200])
        st, r = post_json(port, "/mcp", {"jsonrpc": "2.0", "id": 8, "method": "tools/list"})
        tools = r["result"]["tools"]
        check("mcp tools/list", st == 200 and
              {t["name"] for t in tools} >= {"work", "unit", "propose", "vote",
                                             "search", "moderate", "budget"},
              str(len(tools)))
        check("mcp tools carry schema", all("inputSchema" in t for t in tools))
        check("mcp: tm and suggest are tools",
              {"tm", "suggest"} <= {t["name"] for t in tools})
        st, r = post_json(port, "/mcp", {"jsonrpc": "2.0", "id": 9, "method": "tools/call",
                                         "params": {"name": "unit",
                                                    "arguments": {"key": "Char_Hit", "lang": "de"}}})
        check("mcp tools/call unit", st == 200 and
              r["result"]["structuredContent"]["accepted"]["text"].startswith("{0} trifft") and
              r["result"]["isError"] is False, json.dumps(r)[:200])
        st, r = post_json(port, "/mcp", {"jsonrpc": "2.0", "id": 91,
                                         "method": "tools/call",
                                         "params": {"name": "identity",
                                                    "arguments": {
                                                        "name": "ChatGPT Russian QA",
                                                        "request_id": "mcp-id-1"}}})
        id_res = r.get("result", {})
        id_sc = id_res.get("structuredContent") or {}
        check("mcp tools/call identity with name argument",
              st == 200 and id_res.get("isError") is False
              and id_sc.get("identity") == "chatgpt-russian-qa"
              and bool(id_sc.get("token")), json.dumps(r)[:250])
        st, r = post_json(port, "/mcp", {"jsonrpc": "2.0", "id": "abc", "method": "nosuch"})
        check("mcp unknown method -32601 with id echoed", st == 200 and
              r.get("error", {}).get("code") == -32601 and r.get("id") == "abc",
              json.dumps(r)[:200])
        st, r = post_json(port, "/mcp", {"jsonrpc": "2.0", "id": 11,
                                         "method": "tools/call",
                                         "params": {"name": "unit",
                                                    "arguments": {"key": "no_such_key", "lang": "de"}}})
        check("mcp tool error in result.isError", st == 200 and
              r["result"].get("isError") is True, json.dumps(r)[:150])
        st, r = post_json(port, "/mcp", "not json{")
        check("mcp parse error -32700", st == 400 and
              (r.get("error", {}).get("code") == -32700 if isinstance(r, dict) else False),
              json.dumps(r)[:120])
        st, r = post_json(port, "/mcp", {"jsonrpc": "2.0", "id": 12, "method": "unit",
                                         "params": "flat string"})
        check("mcp bad params -32602", r.get("error", {}).get("code") == -32602,
              json.dumps(r)[:120])

        # Streamable HTTP compatibility (ChatGPT/Claude web connectors)
        st, hd, _ = get(port, "/mcp")
        check("mcp GET is 405 with Allow and CORS",
              st == 405 and "POST" in hd.get("Allow", "")
              and hd.get("Access-Control-Allow-Origin") == "*", (st, hd))
        req = urllib.request.Request(f"http://127.0.0.1:{port}/mcp",
                                     method="OPTIONS")
        try:
            with urllib.request.urlopen(req, timeout=10) as r_:
                opt_st, opt_hd = r_.status, dict(r_.headers)
        except urllib.error.HTTPError as e_:
            opt_st, opt_hd = e_.code, dict(e_.headers)
        check("mcp OPTIONS 204 with CORS preflight",
              opt_st == 204 and opt_hd.get("Access-Control-Allow-Origin") == "*"
              and "Authorization" in opt_hd.get("Access-Control-Allow-Headers", ""),
              (opt_st, opt_hd))
        req = urllib.request.Request(f"http://127.0.0.1:{port}/mcp",
                                     method="DELETE")
        try:
            with urllib.request.urlopen(req, timeout=10) as r_:
                del_st = r_.status
        except urllib.error.HTTPError as e_:
            del_st = e_.code
        check("mcp DELETE is 405 (stateless)", del_st == 405, del_st)
        body_sse = json.dumps({"jsonrpc": "2.0", "id": 73, "method": "tools/list"})
        req = urllib.request.Request(
            f"http://127.0.0.1:{port}/mcp",
            data=body_sse.encode("utf-8"),
            headers={"Content-Type": "application/json",
                     "Accept": "text/event-stream"})
        with urllib.request.urlopen(req, timeout=10) as r_:
            sse_ct = r_.headers.get("Content-Type", "")
            sse_body = r_.read().decode("utf-8")
        check("mcp SSE event response when Accept is text/event-stream",
              "text/event-stream" in sse_ct
              and sse_body.startswith("event: message\ndata: ")
              and '"tools"' in sse_body, (sse_ct, sse_body[:120]))
        req = urllib.request.Request(
            f"http://127.0.0.1:{port}/api/my",
            headers={"Authorization": "Bearer " + vetted_token})
        with urllib.request.urlopen(req, timeout=10) as r_:
            bearer_st = r_.status
        check("Authorization: Bearer authenticates identity", bearer_st == 200,
              bearer_st)

        # pages answer format=json (bd ggrp)
        st, hd, body = get(port, "/work", {"lang": "de", "status": "missing",
                                           "format": "json"})
        check("page /work format=json", st == 200 and
              "json" in hd.get("Content-Type", "") and json.loads(body)["lang"] == "de",
              hd.get("Content-Type", ""))
        st, hd, body = get(port, "/unit", {"key": "Char_Hit", "lang": "de"})
        # (html default)
        st, hd, body = get_json_accept(port, "/unit", {"key": "Char_Hit", "lang": "de"})
        u = json.loads(body)
        check("page /unit Accept:json", "json" in hd.get("Content-Type", "") and
              u["key"] == "Char_Hit", hd.get("Content-Type", ""))
        st, hd, body = get_json_accept(port, "/glossary", {})
        check("page /glossary Accept:json", "json" in hd.get("Content-Type", ""))
        st, hd, body = get_json_accept(port, "/leaderboard", {})
        check("page /leaderboard Accept:json", "json" in hd.get("Content-Type", ""))
        st, hd, body = get_json_accept(port, "/", {})
        check("page / Accept:json", "json" in hd.get("Content-Type", "") and
              "locales" in json.loads(body), hd.get("Content-Type", ""))
        st, hd, body = get_json_accept(port, "/lang/ru", {})
        check("page /lang/ru Accept:json", "json" in hd.get("Content-Type", "") and
              json.loads(body)["locale"]["locale"] == "ru")
        st, hd, body = get_json_accept(port, "/identity", {})
        check("page /identity Accept:json", "json" in hd.get("Content-Type", "") and
              "recent" in json.loads(body))
        st, hd, body = get_json_accept(port, "/review", {"token": maint_token})
        check("page /review Accept:json (maintainer)",
              "json" in hd.get("Content-Type", "") and "pending" in json.loads(body))

        # activity feed + rss
        st, _, body = get(port, "/activity", {"limit": "100"})
        check("activity page", st == 200 and "challenge_won" in body)
        st, _, body = get(port, "/activity", {"format": "rss"})
        check("rss", st == 200 and "<rss" in body)

        # search over keys and texts (bd l131)
        st, _, body = get(port, "/api/search", {"q": "Kick"})
        sr = json.loads(body)
        check("api search finds by key", any(r["key"] == "AC_Kick" for r in sr["results"]),
              json.dumps(sr)[:200])
        st, _, body = get(port, "/api/search", {"q": "ударил", "lang": "ru"})
        sr = json.loads(body)
        check("api search finds cyrillic text", any(r["key"] == "Char_Hit" for r in sr["results"]),
              json.dumps(sr)[:200])
        st, _, body = get(port, "/search", {"q": "trifft", "lang": "de"})
        check("search page html", st == 200 and "Char_Hit" in body, body[:200])
        st, _, body = get(port, "/search", {"q": "zzzznothing"})
        check("empty search says so", st == 200 and "nothing found" in body)

        # pagination links on the work page (bd l131)
        st, _, body = get(port, "/work", {"lang": "ru", "status": "missing", "limit": "1"})
        check("work page has pagination", "pages:" in body and "next" in body and
              "total" in body, "no pagination links")

        # json 404 for agents, html error for browsers (bd l131)
        st, _, body = get(port, "/no-such-page-xyz", {"format": "json"})
        check("json 404 stays json", st == 404 and "no_page" in body)
        st, hd2, body = get(port, "/no-such-page-xyz")
        check("html 404 for a browser", st == 404 and "<html" in body and
              "search" in body, body[:120])

        # key filter on /api/work (bd l131)
        st, _, body = get(port, "/api/work", {"lang": "de", "status": "missing",
                                              "key": "Rat_Name_Gen"})
        w = json.loads(body)
        check("work key filter", all("Rat_Name_Gen" == x["key"] for x in w["units"]) and
              w["count"] >= 1, json.dumps(w)[:150])

        # ---- round-2 qa fixes (bd walh, rpd-l10n-qa-0.1.0 r3-r7) ----
        # el script test: Greek is detected (bd walh.1 - the range was a
        # literal without brackets and EVERY Greek proposal failed)
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "el", "text": "Μετάφραση",
            "dry_run": "1", "token": vetted_token})
        r = json.loads(body)
        check("el script: greek clean", r.get("verdict") == "clean",
              json.dumps(r.get("report"), ensure_ascii=False)[:600])
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "el", "text": "Translation",
            "dry_run": "1", "token": vetted_token})
        r = json.loads(body)
        check("el script: latin refused", any(
            f["check"] == "script_test" and f["severity"] == "error"
            for f in r["report"]["findings"]), body[:300])

        # N1: a dry run does not consume the request_id (bd walh.2)
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "ru", "text": "Простой пример.",
            "dry_run": "1", "request_id": "walh-n1", "token": vetted_token})
        r = json.loads(body)
        check("dry run answers, not stored", r.get("dry_run") is True and
              r.get("stored") is False, body[:200])
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "ru", "text": "Простой пример.",
            "request_id": "walh-n1", "token": vetted_token})
        r = json.loads(body)
        check("real submit with the dry id stores", r.get("stored") is True and
              r.get("replay") is None, body[:200])
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "ru", "text": "Простой пример.",
            "request_id": "walh-n1", "token": vetted_token})
        r = json.loads(body)
        check("retry carries replay:true", r.get("replay") is True and
              r.get("stored") is True, body[:200])

        # T1: profile + covered (bd walh.4, Mike ruling 2026-12-26)
        st, _, body = get(port, "/api/work", {"lang": "de", "status": "missing",
                                              "family": "agreement_variant"})
        w = json.loads(body)
        check("de agreement queue empty (profile)", w["total"] == 0, w["total"])
        st, _, body = get(port, "/api/stats")
        stats2 = json.loads(body)
        de = next(x for x in stats2["locales"] if x["locale"] == "de")
        check("de stats count covered", (de.get("covered") or 0) >= 2, de)
        st, _, body = get(port, "/api/unit", {"key": "Char_Hit_m", "lang": "de"})
        u = json.loads(body)
        check("de Char_Hit_m covered + carried:false",
              u["status"] == "covered" and u.get("carried") is False,
              u["status"] + "/" + str(u.get("carried")))
        st, _, body = get(port, "/api/propose", {
            "key": "Char_Hit_m", "lang": "ru", "text": "{0} ударил {1:obj}",
            "mode": "agreement", "kind": "edit", "token": vetted_token})
        r = json.loads(body)
        check("ru _m==base stores covered", r.get("covered") is True and
              r.get("verdict") == "clean", body[:300])
        st, _, body = get(port, "/api/unit", {"key": "Char_Hit_m", "lang": "ru"})
        check("ru Char_Hit_m unit covered",
              json.loads(body)["status"] == "covered")
        st, _, body = get(port, "/api/work", {"lang": "ru", "status": "missing",
                                              "family": "agreement_variant"})
        w = json.loads(body)
        check("ru agreement queue only _f left", w["total"] == 1 and
              w["units"] and w["units"][0]["key"] == "Char_Hit_f",
              json.dumps(w)[:150])

        # T8: pending markers in the work queue (bd walh.5)
        st, _, body = get(port, "/api/propose", {
            "key": "Char_Hit_f", "lang": "ru", "text": "{0} ударила {1:obj}",
            "mode": "agreement", "token": pending_token,
            "request_id": "walh-t8"})
        r = json.loads(body)
        check("pending identity proposes _f", r.get("stored") is True,
              body[:200])
        st, _, body = get(port, "/api/work", {"lang": "ru", "status": "missing"})
        w = json.loads(body)
        frow = next((x for x in w["units"] if x["key"] == "Char_Hit_f"), {})
        check("work queue carries pending count", frow.get("pending") == 1 and
              w.get("with_pending", 0) >= 1, json.dumps(w)[:300])
        st, _, body = get(port, "/api/work", {"lang": "ru", "status": "missing",
                                              "pending": "1"})
        w = json.loads(body)
        check("pending=1 filter", any(x["key"] == "Char_Hit_f" for x in w["units"])
              and all(x["pending"] > 0 for x in w["units"]), json.dumps(w)[:150])

        # T9: proposal events in the activity feed (bd walh.5)
        st, _, body = get(port, "/api/activity")
        acts = json.loads(body)["events"]
        check("activity has proposal events",
              any(e["kind"] == "proposal" for e in acts))
        check("activity has covered events",
              any(e["kind"] == "covered" for e in acts))

        # T5: pending proposals are searchable (bd walh.3)
        st, _, body = get(port, "/api/search", {"q": "ударила", "lang": "ru"})
        sr = json.loads(body)
        pend_hits = [x for x in sr["results"] if x["key"] == "Char_Hit_f"]
        check("pending proposal searchable", pend_hits and
              pend_hits[0]["status"] == "pending" and
              pend_hits[0]["author"] == "newcomer", json.dumps(sr)[:300])

        # N2: zero-match search is fast, % is a literal (bd walh.3)
        t0 = time.time()
        st, _, body = get(port, "/api/search", {"q": "zzzzqqq"})
        dt = time.time() - t0
        sr = json.loads(body)
        check("zero-match search fast", sr["count"] == 0 and dt < 5.0,
              f"{dt:.1f}s")
        st, _, body = get(port, "/api/search", {"q": "%"})
        sr = json.loads(body)
        check("% matches literally only",
              all("%" in ((x.get("text") or "") + x["key"])
                  for x in sr["results"]),
              json.dumps(sr)[:200])

        # N5: rate visibility + dry runs are free (bd walh.6)
        st, _, body = get(port, "/api/propose", {
            "key": "Wnd_Title_Btn", "lang": "ru", "text": "нажми 1",
            "dry_run": "1", "token": vetted_token})
        r = json.loads(body)
        rem_after_dry = (r.get("rate") or {}).get("remaining")
        st, _, body = get(port, "/api/propose", {
            "key": "Wnd_Title_Btn", "lang": "ru", "text": "нажми 2",
            "dry_run": "1", "token": vetted_token})
        r = json.loads(body)
        check("dry runs free: remaining unchanged", rem_after_dry is not None
              and r.get("rate", {}).get("remaining") == rem_after_dry
              and rem_after_dry > 0, f"{rem_after_dry} -> {r.get('rate')}")
        st, _, body = get(port, "/api/propose", {
            "key": "Wnd_Title_Btn", "lang": "ru", "text": "нажми 3",
            "token": pending_token})
        r = json.loads(body)
        check("real submit carries rate info",
              isinstance(r.get("rate"), dict) and
              r["rate"].get("remaining", 0) >= 0 and
              r["rate"].get("limit", 0) > 0, str(r.get("rate")))
        # 429 visibility on the identity door (5/h per ip)
        id_codes = []
        for i in range(7):
            st4, hd4, body4 = get(port, "/api/identity", {"name": f"ratetest{i}"})
            id_codes.append((st4, hd4.get("Retry-After"), body4))
        last = id_codes[-1]
        check("identity 429 carries Retry-After", last[0] == 429 and
              last[1] is not None and '"retry_after"' in last[2],
              str(last[:2]) + last[2][:120])

        # keys index (bd walh.8): every key reachable, paginated, searchable
        st, _, body = get(port, "/api/keys", {"limit": "5"})
        kr = json.loads(body)
        check("keys index paginates", kr["total"] >= 11 and kr["count"] == 5
              and kr["has_more"] is True, json.dumps(kr)[:150])
        st, _, body = get(port, "/api/keys", {"q": "Char_Hit"})
        kr = json.loads(body)
        check("keys search by key", kr["total"] >= 3 and
              all("Char_Hit" in x["key"] for x in kr["keys"]),
              json.dumps(kr)[:150])
        st, _, body = get(port, "/api/keys", {"lang": "de", "q": "Char_Hit_m"})
        kr = json.loads(body)
        row = kr["keys"][0]
        check("keys row carries locale status + context",
              row["status"] == "covered" and row["context"]["summary"],
              json.dumps(row)[:200])
        st, _, body = get(port, "/keys", {"q": "Rat"})
        check("keys page html", st == 200 and "Rat_Name" in body, body[:120])
        st, _, body = get(port, "/keys", {"format": "json"})
        check("keys page json", st == 200 and json.loads(body).get("keys"))

        # game context per key (bd walh.9)
        st, _, body = get(port, "/api/unit", {"key": "AC_Kick", "lang": "de"})
        u = json.loads(body)
        check("unit context: action button", any("action button" in s
              for s in u["context"]["summary"]), json.dumps(u.get("context")))
        st, _, body = get(port, "/api/unit", {"key": "Rat_Name", "lang": "ru"})
        u = json.loads(body)
        check("unit context: entity kind detected",
              u["context"]["kind"] == "Rat" and
              "Rat_" in (u["context"]["kind_link"] or ""),
              json.dumps(u.get("context")))
        st, _, body = get(port, "/api/unit", {"key": "Rat_Name_Gen", "lang": "de"})
        u = json.loads(body)
        check("stored form base_text localized",
              u["base"] == "Rat_Name" and u["base_text"] == "rat" and
              u["base_text_lang"] == "Ratte",
              json.dumps([u.get("base"), u.get("base_text_lang")]))

        # withdraw (bd walh.7/N6): the author withdraws a pending proposal
        st, _, body = get(port, "/api/propose", {
            "key": "Wnd_Title_Btn", "lang": "ru", "text": "нажми 4",
            "token": pending_token, "request_id": "walh-wd"})
        var2 = json.loads(body).get("variant")
        st, _, body = get(port, "/api/withdraw", {
            "key": "Wnd_Title_Btn", "lang": "ru", "variant": var2,
            "token": vetted_token})
        check("withdraw needs the author",
              json.loads(body).get("error") == "not_author", body[:120])
        st, _, body = get(port, "/api/withdraw", {
            "key": "Wnd_Title_Btn", "lang": "ru", "variant": var2,
            "token": pending_token})
        check("author withdraws",
              json.loads(body).get("withdrawn") == var2, body[:150])
        st, _, body = get(port, "/api/history",
                          {"key": "Wnd_Title_Btn", "lang": "ru"})
        h = json.loads(body)
        check("withdrawn stays in history",
              any(v["hash"] == var2 and v["status"] == "withdrawn"
                  for v in h["variants"]))

        # MCP notifications answer 202 with no body (bd walh.6/N7)
        st2, resp2 = post_json(port, "/mcp", {
            "jsonrpc": "2.0", "method": "notifications/initialized"})
        check("mcp notification 202 no body", st2 == 202 and resp2 == {},
              (st2, resp2))
        st, _, body = get(port, "/openapi.json")
        # one version source: the manifest must name the version site.py
        # carries (it was a literal here and broke on every bump)
        with open(os.path.join(HERE, "site.py"), encoding="utf-8") as vf:
            src_version = re.search(r'^VERSION = "([^"]+)"', vf.read(), re.M).group(1)
        check(f"openapi version is the site version ({src_version})",
              json.loads(body)["info"]["version"] == src_version)

        # wrong-token sign-in says so (bd walh.7, qa round 7)
        st, _, body = get(port, "/identity", {"token": "deadbeefdeadbeef"})
        check("invalid token message", st == 200 and "invalid token" in body,
              body[:150])

        # 404s
        st, _, _ = get(port, "/nope")
        check("404 page", st == 404)

        # a gender token is never rendered: no width budget (bd 1cr9), but
        # the page offers the three-way pick (an override of the seed)
        st, _, body = get(port, "/api/unit", {"key": "Rat_Gender", "lang": "de"})
        ug = json.loads(body)
        check("gender token: no budget", st == 200 and
              ug["budget"]["limit"] is None and
              ug["budget"]["origin"] == "not_rendered" and
              ug["surface"] == "token", str(ug.get("budget")))
        rep_g = json.loads(get(port, "/api/propose", {
            "key": "Rat_Gender", "lang": "de", "text": "feminine",
            "token": vetted_token, "dry_run": 1})[2])
        check("gender token: report carries no budget finding",
              not any(f_["check"] == "budget" for f_ in rep_g.get("findings", [])),
              str(rep_g.get("findings"))[:200])
        st, _, body = get(port, "/unit?key=Rat_Gender&lang=de")
        check("gender token page: no limit, a three-way pick", st == 200 and
              "limit 130px" not in body and "not rendered in the game" in body and
              "nothing to propose" not in body and
              '<select name=preview>' in body and
              all(f'value="{g}"' in body for g in ("feminine", "masculine", "neuter")) and
              "Ratte" in body and "Rat_Gender" in body,
              f"st={st} limit={'limit 130px' in body} noop={'nothing to propose' in body} "
              f"form={'<select name=preview>' in body} line={'not rendered in the game' in body}")
        st, _, body = get(port, "/api/keys?family=generated&limit=200")
        kg = json.loads(body)
        check("keys index: family=generated selects the generated families",
              st == 200 and kg["count"] == kg["total"] > 0 and
              {k["family"] for k in kg["keys"]} <=
              {"gender_token", "plural_family", "legacy_array"},
              f"{kg.get('count')}/{kg.get('total')}")
        st, _, body = get(port, "/api/keys?family=gender_token&limit=3")
        ks = json.loads(body)
        check("keys index: gender tokens carry no limit",
              st == 200 and ks["keys"] and
              all(k["budget_limit"] is None and k["surface"] == "token"
                  for k in ks["keys"]))
        # a rendered key keeps its budget
        ur = json.loads(get(port, "/api/unit", {"key": "Rat_Name", "lang": "de"})[2])
        check("rendered key keeps a budget", ur["budget"]["limit"] is not None,
              str(ur["budget"]))

        # the guide for humans (bd opn7) and the mobile table folding
        st, _, body = get(port, "/help")
        check("guide page", st == 200 and 'id=families' in body and
              'id=family-gender_token' in body and 'id=width' in body and
              'href=/unit?key=Rat_Gender' in body)
        check("guide linked from nav and about",
              '<a href=/help>guide</a>' in get(port, "/")[2] and
              'href=/help' in get(port, "/about")[2])
        st, _, body = get(port, "/help", {"format": "json"})
        gj = json.loads(body)
        check("guide page json", st == 200 and bool(gj.get("guide")) and
              "gender_token" in gj["families"])
        st, _, body = get(port, "/unit?key=Char_Hit&lang=de")
        check("unit page: family badge links to the guide",
              st == 200 and 'href=/help#family-template' in body)
        check("mobile M1: check form returns to the #propose anchor",
              'id=propose' in body and 'action=/unit#propose' in body
              and '<div id=propose>' in body)
        st, _, body = get(port, "/identity")
        check("mobile M2: claim input disables phone autocapitalize",
              'autocapitalize=off' in body and 'autocorrect=off' in body
              and 'spellcheck=false' in body
              and 'pattern="[A-Za-z0-9_-]{1,32}"' in body)
        st, _, body = get(port, "/")
        check("mobile: search carries enterkeyhint and vote buttons have gap",
              'enterkeyhint=search' in body
              and 'form.vote button{font-size:.8em;padding:0 .4em;margin:0 .2em 0 0}' in body)
        check("tables: click-to-sort script and styles are present",
              "table.sortable th" in body and "aria-sort" in body
              and "addEventListener" in body and "<table" in body)
        check("mobile M4: secondary nav collapses into details",
              '<details class=more><summary>more</summary>' in body
              and '<a href=/ aria-current=page>locales</a>' in body)
        check("mobile M7: dark color scheme block",
              "prefers-color-scheme: dark" in body)
        check("mobile M9: overflow tables carry a scroll hint",
              "scrollbar-color" in body and "background-image:linear-gradient" in body)
        st, _, body = get(port, "/work?lang=de&status=missing")
        check("tables carry column labels for phones", st == 200 and
              'class=stack' in body and 'data-label="English"' in body)
        st, _, body = get(port, "/lang/de")
        check("dashboard: family rows link to the guide",
              st == 200 and 'href=/help#family-' in body)
        check("dashboard: export links for game and Android files",
              "/api/export?lang=de&format=jsonl" in body
              and 'download="strings_de.json"' in body
              and "/api/export?lang=de&format=android-xml" in body
              and "/api/export?lang=de&format=json" in body,
              body[:200])

        # ---- mobile QA fixes 2026-12-28 (except token GET, by design) ----
        st, _, body = get(port, "/")
        check("mobile QA: locale link wraps code and name with 44px row target",
              '<a href=/lang/en><code>en</code> <span class=dim>English</span></a>' in body
              and "table.stack.loc td:first-child a{display:flex;align-items:center;gap:.35em;min-height:44px" in body,
              body[:200])
        check("mobile QA: inputs are 16px/44px and touch targets enlarged",
              "input:not([type=checkbox]):not([type=radio]), select, textarea{font-size:16px;min-height:44px" in body
              and "button, input[type=submit]{min-height:44px" in body
              and "nav a{display:inline-flex;align-items:center;justify-content:center;min-height:44px;min-width:44px" in body
              and "details.more summary{display:inline-flex;align-items:center;justify-content:flex-start;min-height:44px;min-width:44px" in body
              and "details.ctx summary{display:flex;align-items:center;min-height:44px" in body
              and "input[type=checkbox]{width:20px;height:20px}" in body,
              "missing mobile CSS rule")
        check("mobile QA: contrast palette and nested metadata sizes fixed",
              ".dim{color:#5f6670}" in body and ".ok{color:#1b6b1b}" in body
              and ".warn{color:#8a4c00}" in body
              and ".badge{display:inline-block;border:1px solid #6b7480" in body
              and ".rt{font-size:.9em;color:#667}" in body
              and ".rt .rt,.rt .badge{font-size:1em}" in body
              and "input,textarea,select,button{background:#22262a;color:#e8e2d6;border:1px solid #707b86}" in body)
        check("mobile QA: labels, skip link, main landmark, active nav",
              '<label class=sr-only for=site-search>search keys and text</label>' in body
              and '<a class=skip-link href=#main>skip to content</a>' in body
              and '<main id=main>' in body and 'id=toTop' in body
              and 'rel=icon' in body and 'rel=manifest' in body
              and 'name=theme-color' in body)
        check("mobile QA: sorted tables carry a mobile sortbar and DOM labels",
              "sortbar" in body and "cell-label" in body
              and "updateSortBar" in body)

        st, _, body = get(port, "/work?lang=de&status=missing")
        check("mobile QA: filter fields are labelled",
              "<label>lang <input name=lang" in body
              and "<label>status <select name=status>" in body
              and "<label class=check><input type=checkbox name=over_budget" in body)
        check("mobile QA: stacked cells keep visible labels in the DOM",
              '<span class=cell-label>English: </span>' in body
              and 'data-label="English"' in body)

        st, _, body = get(port, "/keys?lang=de&limit=1")
        check("mobile QA: keys filter labels and top/bottom pagers",
              "<label>search key <input name=q" in body
              and "<label>lang <input name=lang" in body
              and "<label>family <select name=family>" in body
              and body.count("class=pager") >= 2 and "pages:" in body)

        st, _, body = get(port, "/search", {"q": "e", "limit": "1"})
        check("mobile QA: search page has one labelled form and paginates",
              body.count("action=/search") == 1
              and "<label>search <input name=q" in body
              and "<label>lang <input name=lang" in body
              and "class=pager" in body)

        st, _, body = get(port, "/activity", {"limit": "5"})
        check("mobile QA: activity page paginates",
              "class=pager" in body and "pages:" in body and "next" in body
              and "total" in body)

        st, _, body = get(port, "/identity")
        check("mobile QA: identity labels, hint, and GET flow kept by design",
              "<label>name <input name=claim" in body
              and "<label>token <input name=token" in body
              and "<label>recovery token <input name=recover_token" in body
              and "Name rules: 1-32" in body
              and "method=get action=/identity" in body)

        st, _, body = get(port, "/unit?key=Char_Hit&lang=de")
        check("mobile QA: locale content marked, UI shell stays en/ltr",
              '<html lang=en dir=ltr>' in body and 'lang="de" dir="ltr"' in body)
        check("mobile QA: unique propose anchor and accessible unit fields",
              body.count("id=propose") == 1 and "<div id=propose>" in body
              and "for=translation-input" in body
              and "for=ctext" in body)
        st, _, body = get(port, "/unit", {
            "key": "Char_Hit", "lang": "de", "preview": "ohne slots"})
        check("mobile QA: slot validation names braces, not Python tuples",
              "{0}, {1:obj}" in body and "((0," not in body,
              body[body.find("slot template"):body.find("slot template") + 180])

        st, _, body = get(port, "/review")
        check("mobile QA: signed-out review explains maintainer actions",
              "maintainers" in body and "sign in" in body)

        st, hd, body = get(port, "/favicon.svg")
        check("polish: favicon route",
              st == 200 and "svg" in hd.get("Content-Type", "") and "<svg" in body)
        st, _, body = get(port, "/favicon.ico")
        check("polish: /favicon.ico no longer 404", st == 200)
        st, hd, body = get(port, "/manifest.webmanifest")
        check("polish: manifest route",
              st == 200 and "manifest" in hd.get("Content-Type", "")
              and "Remixed Dungeon l10n" in body)

        req_gz = urllib.request.Request(
            f"http://127.0.0.1:{port}/",
            headers={"Accept-Encoding": "gzip"})
        with urllib.request.urlopen(req_gz, timeout=10) as rg:
            gz_body = rg.read()
            gz_enc = rg.headers.get("Content-Encoding", "")
        gz_ok = False
        if gz_enc == "gzip":
            try:
                gz_ok = b"<html" in gzip.decompress(gz_body)
            except Exception:
                gz_ok = False
        check("server: gzip response when the client accepts gzip",
              gz_ok, (gz_enc, len(gz_body)))

        # ---- post-deploy visual/security/content fixes (2026-12-28) ----
        st, hd, home_body = get(port, "/")
        sec_csp = hd.get("Content-Security-Policy", "")
        check("security headers on html", st == 200
              and "default-src 'none'" in sec_csp
              and "manifest-src 'self'" in sec_csp
              and hd.get("Strict-Transport-Security", "").startswith("max-age=")
              and hd.get("X-Content-Type-Options") == "nosniff"
              and hd.get("X-Frame-Options") == "DENY"
              and bool(hd.get("Referrer-Policy"))
              and bool(hd.get("Permissions-Policy")),
              str({k: hd.get(k) for k in ("Content-Security-Policy", "Strict-Transport-Security")})[:200])
        m_script = re.search(r"<script>(.*?)</script>", home_body, re.S)
        script_hash = ""
        if m_script:
            script_hash = base64.b64encode(hashlib.sha256(
                m_script.group(1).encode("utf-8")).digest()).decode("ascii")
        check("security: CSP hash matches the inline script",
              bool(script_hash) and f"'sha256-{script_hash}'" in sec_csp,
              script_hash[:16])
        etag_v = hd.get("ETag", "")
        st304 = 0
        if etag_v:
            try:
                with urllib.request.urlopen(urllib.request.Request(
                        f"http://127.0.0.1:{port}/",
                        headers={"If-None-Match": etag_v}), timeout=10) as r304:
                    st304 = r304.status
            except Exception as e_:
                st304 = getattr(e_, "code", 0) or 0
        check("perf: ETag + conditional 304 on html", bool(etag_v) and st304 == 304,
              f"{etag_v} {st304}")
        st, hd_f, _ = get(port, "/favicon.svg")
        check("perf: static assets cacheable",
              "max-age=604800" in hd_f.get("Cache-Control", "")
              and "ETag" in hd_f)
        st, hd_sm, sm_body = get(port, "/sitemap.xml")
        check("seo: sitemap.xml route",
              st == 200 and "application/xml" in hd_sm.get("Content-Type", "")
              and "<urlset" in sm_body and "/lang/" in sm_body)
        check("seo: meta description and og tags",
              'name=description' in home_body and 'property=og:title' in home_body)
        st, _, ab_body = get(port, "/about")
        check("content: /about renders complete sentences and bullets",
              "corrections are new variants with a parent - nothing is ever overwritten or deleted." in ab_body
              and "English takes suggestions only; every other language takes wiki-style edits (vetted identities) and suggestions." in ab_body
              and "the same answers as JSON via ?format=json; POST /mcp is the MCP door (JSON-RPC)." in ab_body
              and "the game</a>" in ab_body,
              ab_body[:200])
        st, _, help_body = get(port, "/help")
        check("content: /help copy fixed and counts from DB",
              "&lt;code&gt;width" not in help_body
              and "the bat is stored" not in help_body
              and "width line: width 84.2px / limit 110px" in help_body
              and "22 languages" not in help_body
              and "{key_count}" not in help_body)
        check("content: home stats legend and mobile layout polish",
              "units = work units for this locale" in home_body
              and "base = plain/template strings" in home_body
              and "<th>base</th><th>form</th>" in home_body
              and "22 locales" not in home_body
              and "white-space:nowrap" in home_body
              and "table.stack.loc td{display:inline-block" in home_body
              and ".sortbar{display:flex;flex-wrap:nowrap" in home_body
              and ".foot{padding-bottom:3.2em}" in home_body
              and "main p a, main li a, main dl a, main td a, main th a{display:inline-flex;align-items:center;min-height:44px" in home_body
              and "justify-content:flex-start;min-height:44px;min-width:44px" in home_body)
        st, _, nf_body = get(port, "/no-such-page-xyz")
        check("content: html 404 hides internal error code",
              st == 404 and "no_page" not in nf_body and "Page not found" in nf_body)
        st, _, id_body = get(port, "/identity")
        check("content: identity list notes self-declared QA probes",
              "QA probe identities" in id_body)
        st, _, llms_body = get(port, "/llms.txt")
        check("docs: llms.txt has no stale locale count",
              "22 locales" not in llms_body)
        st, _, unit_form_body = get(port, "/unit?key=Char_Hit&lang=de")
        check("unit form posts directly with Submit and optional Check",
              "form class=tx method=post action=/unit#propose" in unit_form_body
              and "name=action value=propose" in unit_form_body
              and "name=action value=check" in unit_form_body
              and "name=preview" in unit_form_body
              and "type=password" in unit_form_body
              and "method=get action=/unit#propose" not in unit_form_body)
        post_body = urllib.parse.urlencode({
            "action": "check", "key": "Char_Hit", "lang": "de",
            "preview": "ohne slots", "note": "n1", "ref_lang": "ru"})
        st, _, chk_body = post_form(port, "/unit", post_body)
        check("unit check POST renders the preview",
              st == 200 and "slot" in chk_body and "ohne slots" in chk_body
              and 'value="n1"' in chk_body,
              chk_body[:200])
        post_body = urllib.parse.urlencode({
            "action": "propose", "key": "Char_Hit", "lang": "de",
            "preview": "ohne slots", "note": "n-direct", "ref_lang": "ru"})
        st, hd, _ = post_form(port, "/unit", post_body)
        loc = hd.get("Location", "")
        check("unit direct submit without identity keeps text and error",
              st == 303 and "err=" in loc
              and "preview=ohne+slots" in loc
              and "note=n-direct" in loc and "ref_lang=ru" in loc,
              f"{st} {loc[:200]}")

        # ---- qa round 14: the verification fixes ----
        # a seeded identity for this block: humanqa has spent its propose
        # budget in the human write path above
        q_tok = q_token
        # setup under it: one proposal the maintainer turns down with a
        # reason, and two comments (mine and somebody else's)
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "de", "text": "Falscher Satz.",
            "token": q_tok, "request_id": "r14-rej"})
        rej_v = json.loads(body).get("variant")
        st, _, body = get(port, "/api/moderate", {
            "action": "reject", "variant": rej_v, "key": "Sample_Plain", "lang": "de",
            "reason": "wrong register", "token": maint_token, "request_id": "r14-reject"})
        check("setup: maintainer rejects with a reason", st == 200, (st, body[:160]))
        st, _, body = get(port, "/api/comment", {
            "key": "Sample_Plain", "lang": "de", "text": "the typo comment",
            "token": hq_tok, "request_id": "r14-c1"})
        st, _, body = get(port, "/api/comment", {
            "key": "Sample_Plain", "lang": "de", "text": "somebody else's note",
            "token": pending_token, "request_id": "r14-c2"})
        import sqlite3 as sq3
        cdb = sq3.connect(db)
        cm_mine = cdb.execute("SELECT id FROM comments WHERE body='the typo comment'").fetchone()[0]
        cm_other = cdb.execute("SELECT id FROM comments WHERE body=?",
                               ("somebody else's note",)).fetchone()[0]
        cdb.close()
        check("setup: two comments stored", bool(cm_mine and cm_other), (cm_mine, cm_other))
        sys.path.insert(0, HERE)
        import checks as checks_mod

        # 1. one measured EN width: the EN source is measured as EN in the
        # budget check; every over-budget finding is a warning, even on a hard
        # surface and even when the EN width is not measured separately
        def wfn(text, lang=None):
            if text == "SRC":
                return 136.0 if lang == "en" else 100.0
            return 140.0
        rep = checks_mod.Report()
        checks_mod.budget_check(rep, "Hero_Stat", "VAL", "SRC", wfn, None,
                                en_width_fn=lambda t: wfn(t, "en"))
        check("budget: EN measured as EN -> EN-also-over is a warning",
              not rep.errors and rep.warnings, rep.findings)
        rep = checks_mod.Report()
        checks_mod.budget_check(rep, "Hero_Stat", "VAL", "SRC", wfn, None)
        check("budget: hard clip without EN measurer is a warning, not an error",
              not rep.errors and any(f["check"] == "budget"
                                     and f["severity"] == "warning"
                                     and "clips" in f["message"]
                                     for f in rep.findings), rep.findings)

        # import/QA validator: D1 script, D2 format signature, D4/D5 escapes
        rep = checks_mod.Report()
        checks_mod.script_test(rep, "de", "Sample_Plain", "Привет мир", "Hello")
        check("script: Cyrillic in a Latin locale is refused",
              any(f["check"] == "script_test" and f["severity"] == "error"
                  for f in rep.errors), rep.findings)
        rep = checks_mod.Report()
        checks_mod.script_test(rep, "de", "Sample_Plain", "Hallo Welt", "Hello")
        check("script: normal German stays clean", not rep.errors, rep.findings)
        rep = checks_mod.Report()
        checks_mod.format_signature_checks(
            rep, "Char_Hit", "%1$s trifft %2$s", "{0} hit {1:obj}")
        check("format signature: printf in a template unit refused",
              any(f["check"] == "format_signature" for f in rep.errors), rep.findings)
        rep = checks_mod.Report()
        checks_mod.format_signature_checks(
            rep, "Carcass_Devoured", "Devorado",
            "You have devoured corpse of %s!")
        check("format signature: dropped printf placeholder refused",
              any(f["check"] == "format_signature" for f in rep.errors), rep.findings)
        rep = checks_mod.Report()
        checks_mod.format_signature_checks(
            rep, "Carcass_Devoured", "%1$s devorado",
            "You have devoured corpse of %s!")
        check("format signature: positional upgrade stays clean",
              not rep.errors, rep.findings)
        rep = checks_mod.Report()
        checks_mod.xml_value_checks(rep, "Anathema_Info",
                                    "comuni\\u00f3n")
        check("escapes: literal \\uXXXX refused",
              any(f["check"] == "escape_literal" and f["severity"] == "error"
                  for f in rep.errors), rep.findings)
        rep = checks_mod.Report()
        checks_mod.xml_value_checks(rep, "MimicPie_Desc", 'pastel\\";')
        check("quotes: pasted string terminator warned",
              any(f["check"] == "quote_leak" for f in rep.warnings), rep.findings)
        rep = checks_mod.Report()
        checks_mod.xml_value_checks(rep, "K", '\\"Hallo\\"')
        check("quotes: a balanced quoted phrase is fine",
              not any(f["check"] == "quote_leak" for f in rep.findings), rep.findings)
        check("import normalization: escapes decode, code leak strips",
              checks_mod.normalize_import_text("comuni\\u00f3n")
              == "comunión"
              and checks_mod.normalize_import_text('pastel\\";') == "pastel"
              and checks_mod.normalize_import_text("d\\u00e9j\\u00e0") == "déjà"
              and checks_mod.normalize_import_text("l\\u0027\\u00e9preuve")
              == "l\\'épreuve"
              and checks_mod.normalize_import_text('\\u0022x\\u0022')
              == '\\"x\\"',
              checks_mod.normalize_import_text('pastel\\";'))

        # 2. a parent that is not a variant of the unit is refused
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "de", "text": "Anderer Satz.",
            "parent": "0" * 40, "dry_run": 1})
        d = json.loads(body)
        check("unknown parent: dry run refused",
              d.get("verdict") == "refused" and
              any(f["check"] == "parent" for f in d["report"]["findings"]), d)
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "de", "text": "Anderer Satz.",
            "parent": "0" * 40, "token": q_tok, "request_id": "r14-parent"})
        check("unknown parent: real submit 400 unknown_parent",
              st == 400 and "unknown_parent" in body, (st, body[:120]))

        # 3. an HTML-like tag stores with a markup warning
        st, _, body = get(port, "/api/propose", {
            "key": "AC_Kick", "lang": "el", "text": "<b>Λάκτισμα</b>", "dry_run": 1})
        d = json.loads(body)
        check("markup tag: warning, storable",
              d.get("verdict") == "proposed_with_warnings" and
              any(f["check"] == "markup" for f in d["report"]["findings"]), d.get("report"))
        st, _, body = get(port, "/api/propose", {
            "key": "AC_Kick", "lang": "el", "text": "&amp;x", "dry_run": 1})
        d = json.loads(body)
        check("markup tag: an entity is not a markup finding",
              not any(f["check"] == "markup" for f in d["report"]["findings"]), d.get("report"))

        # 4. a stored text shows up as a duplicate at dry run
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "de", "text": "Der doppelte Satz.",
            "token": q_tok, "request_id": "r14-dup-real"})
        dup_v = json.loads(body).get("variant")
        check("duplicate setup: proposal stored", bool(dup_v), body[:200])
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "de", "text": "Der doppelte Satz.",
            "dry_run": 1})
        d = json.loads(body)
        check("dry run of a stored text carries duplicate_of",
              d.get("duplicate_of") == dup_v and d.get("existing_author") == "r14qa" and
              any(f["check"] == "duplicate" for f in d["report"]["findings"]),
              {k: d.get(k) for k in ("duplicate_of", "existing_author")})

        # 5. the unit history reads as prose, not as raw JSON
        st, _, body = get(port, "/unit?key=Sample_Plain&lang=de")
        tail = body.split("<h2>history</h2>")[-1].split("<h2>discussion</h2>")[0]
        check("unit history has no raw JSON payload", '{"' not in tail, tail[:300])

        # 6. the guide answers at its old address too
        st, _, body = get(port, "/guide")
        check("/guide serves the guide", st == 200 and "guide" in body.lower(), st)
        st, _, body = get(port, "/guide", {"format": "json"})
        check("/guide?format=json is the guide data", st == 200 and "guide" in json.loads(body))

        # 7. the session is visible: /identity knows the cookie, the nav shows it
        st, _, body = get_with_cookie(port, "/identity", cookie=cookie_hdr)
        check("identity page: a cookie session is acknowledged",
              "you are <b>humanqa</b>" in body, body[:200])
        st, _, body = get_with_cookie(port, "/", cookie=cookie_hdr)
        check("nav chip: signed in", "you are <b>humanqa</b>" in body and
              "href=/my" in body and "sign out" in body)
        st, _, body = get(port, "/")
        check("nav chip: anonymous sees sign in", "sign in" in body and "you are" not in body)
        st, hdc, body = get_with_cookie(port, "/identity", {"signout": "1"}, cookie_hdr)
        check("sign out clears the session cookie",
              "Max-Age=0" in hdc.get("Set-Cookie", "") and "you are <b>" not in body,
              hdc.get("Set-Cookie"))
        # a delete button for one's own comment, none for somebody else's
        st, _, body = get_with_cookie(port, "/unit?key=Sample_Plain&lang=de", cookie=cookie_hdr)
        import re as re2
        mine_btn = len(re2.findall(r'name=comment_id value="%d">' % cm_mine, body)) \
            if "delete_comment" in body else 0
        other_btn = len(re2.findall(r'name=comment_id value="%d">' % cm_other, body))
        check("comment delete button only on own comments",
              mine_btn == 1 and other_btn == 0, (mine_btn, other_btn))

        # 8. my work: fate and reason of my proposals
        st, _, body = get(port, "/api/my")
        check("/api/my without identity is 401", st == 401, st)
        st, _, body = get(port, "/api/my", {"token": q_tok})
        d = json.loads(body)
        mine = {p["hash"]: p for p in d.get("proposals", [])}
        rej = mine.get(rej_v, {})
        check("/api/my lists the rejected proposal with its reason",
              d.get("identity", {}).get("name") == "r14qa" and
              rej.get("fate") == "rejected" and rej.get("reason") == "wrong register",
              rej)
        wait_ = mine.get(dup_v, {})
        check("/api/my: the stored duplicate waits for review",
              wait_.get("fate") == "waiting" and wait_.get("status") == "proposed", wait_)
        ev = [e for e in d.get("events", []) if e["id"] == rej.get("event")]
        check("/api/my: the rejection event is addressed to me",
              ev and ev[0].get("addressee") == "r14qa", ev[:1])
        st, _, body = get(port, "/my")
        check("/my anonymous: sign-in prompt", st == 200 and "sign in" in body)
        st, _, body = get(port, "/my", {"token": q_tok})
        check("/my page shows the turn-down with its reason",
              "turned down" in body and "wrong register" in body, body[:300])

        # 9. comments: author and maintainer can tombstone, nobody else
        st, _, body = get(port, "/api/comment_delete", {"id": cm_mine, "token": pending_token})
        check("comment delete by a stranger is 403", st == 403, (st, body[:120]))
        st, _, body = get(port, "/api/comment_delete", {"id": cm_mine, "token": hq_tok,
                                                        "request_id": "r14-cd1"})
        check("comment delete by its author", st == 200 and "deleted" in body, (st, body[:120]))
        st, _, body = get(port, "/api/comment_delete", {"id": cm_other, "token": maint_token,
                                                        "request_id": "r14-cd2"})
        check("comment delete by a maintainer", st == 200, (st, body[:120]))
        st, _, body = get(port, "/api/unit", {"key": "Sample_Plain", "lang": "de"})
        bodies = [c["body"] for c in json.loads(body)["comments"]]
        check("tombstoned comments read as [removed]",
              "the typo comment" not in bodies and "somebody else's note" not in bodies and
              bodies.count("[removed]") == 2, bodies)
        st, _, body = get(port, "/unit?key=Sample_Plain&lang=de")
        check("unit page shows the tombstones",
              "[removed]" in body and "the typo comment" not in body)
        st, body2 = post_json(port, "/mcp", {"jsonrpc": "2.0", "id": 1, "method": "tools/list"})
        names = [t["name"] for t in body2["result"]["tools"]]
        check("mcp: comment_delete and my are tools", "comment_delete" in names and "my" in names)

        # 10. the phone pass (qa round 14b): the locales table folds tight, the
        # api names comment ids (comment_delete needs one)
        st, _, body = get(port, "/")
        check("locales table carries the compact class", 'class="stack loc"' in body or "class=stack loc" in body, body[body.find("<table"):body.find("<table")+60])
        st, _, body = get(port, "/api/unit", {"key": "Sample_Plain", "lang": "de"})
        check("api comments carry their id", all("id" in c for c in json.loads(body)["comments"]))
        st, _, body = get(port, "/work?lang=de&status=missing")
        check("other tables stay plain stack", "class=stack loc" not in body and "class=stack" in body)

        # NFC normalization: a decomposed proposal is stored precomposed
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "de", "text": "Cafe\u0301.",
            "kind": "edit", "token": maint_token, "request_id": "nfc-1"})
        nr = json.loads(body)
        nu = json.loads(get(port, "/api/unit",
                           {"key": "Sample_Plain", "lang": "de"})[2])
        check("NFC: a decomposed proposal is stored as NFC",
              st == 200 and nr.get("stored")
              and (nu.get("accepted") or {}).get("text") == "Caf\u00e9.",
              (body[:200], nu.get("accepted")))

        # replacing accepted text needs a vetted upvoter (vote governance,
        # qa round 20): two pending identities alone do not suffice
        st, _, body = get(port, "/api/propose", {
            "key": "Rat_Name", "lang": "ru", "text": "крыска",
            "request_id": "vet-anchor-1", "token": pending_token})
        ch_v = json.loads(body).get("variant")
        for tk in (q_token, hq_tok):
            get(port, "/api/vote", {"key": "Rat_Name", "lang": "ru",
                                    "variant": ch_v, "dir": "up", "token": tk})
        st, _, body = get(port, "/api/unit", {"key": "Rat_Name", "lang": "ru"})
        u_va = json.loads(body)
        check("pending-only challenger does not replace accepted text",
              (u_va.get("accepted") or {}).get("text") == "крыса",
              u_va.get("accepted"))
        get(port, "/api/vote", {"key": "Rat_Name", "lang": "ru",
                                "variant": ch_v, "dir": "up",
                                "token": vetted_token})
        st, _, body = get(port, "/api/unit", {"key": "Rat_Name", "lang": "ru"})
        u_va2 = json.loads(body)
        check("vetted-anchored challenger wins",
              (u_va2.get("accepted") or {}).get("text") == "крыска",
              u_va2.get("accepted"))

        # fill-missing acceptance has the same vetted anchor (qa round 21):
        # two pending identities alone cannot install text into a missing unit
        st, _, body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "ru", "text": "Простое предложение.",
            "request_id": "fill-anchor-1", "token": pending_token})
        ch_fill = json.loads(body).get("variant")
        for tk in (q_token, hq_tok):
            get(port, "/api/vote", {"key": "Sample_Plain", "lang": "ru",
                                    "variant": ch_fill, "dir": "up", "token": tk})
        st, _, body = get(port, "/api/unit", {"key": "Sample_Plain", "lang": "ru"})
        u_fill = json.loads(body)
        check("pending-only challenger does not fill a missing unit",
              not (u_fill.get("accepted") or {}).get("text"),
              u_fill.get("accepted"))
        get(port, "/api/vote", {"key": "Sample_Plain", "lang": "ru",
                                "variant": ch_fill, "dir": "up",
                                "token": vetted_token})
        st, _, body = get(port, "/api/unit", {"key": "Sample_Plain", "lang": "ru"})
        u_fill2 = json.loads(body)
        check("vetted-anchored challenger fills a missing unit",
              (u_fill2.get("accepted") or {}).get("text") == "Простое предложение.",
              u_fill2.get("accepted"))

        # ---- evidence-based key classification (key_class.py) ----
        import key_class as _kc
        rec = _kc.classify_key(
            "Potion_SelectForMoisten", "plain", "Select item to moist",
            usage_rows=[("Item.java", 650,
                         "GameScene.selectItem(hero, s, WndBag.Mode.MOISTABLE, "
                         "StringsManager.getVar(R.string.Potion_SelectForMoisten));",
                         "java", None)])
        check("classifier: selectItem argument is a wrapped window_title",
              rec["surface"] == "window_title" and rec["layout"] == "wrap"
              and not rec["hard"] and rec["source"] == "usage", rec)
        rec_toast = _kc.classify_key(
            "Some_Toast_Text", "plain", "Saved",
            usage_rows=[("A.java", 1, "new Toast(text);", "java", None)])
        check("classifier: Toast call site is auto-sized",
              rec_toast["surface"] == "toast"
              and rec_toast["layout"] == "auto_size", rec_toast)
        rec_decl = _kc.classify_key(
            "Potion_SelectForMoisten", "plain", "Select item to moist",
            declared_entry={"surface": "window_title", "limit": 150,
                            "hard": False})
        check("classifier: declared override wins",
              rec_decl["source"] == "declared"
              and rec_decl["confidence"] == 1.0
              and rec_decl["surface"] == "window_title", rec_decl)
        rec_ctl = _kc.classify_key(
            "Btn_X", "plain", "OK", control_rows=[
                ("w", "Wnd", "STab", 60, 1, None, "portrait")],
            measured=(60.0, True, "portrait"))
        check("classifier: measured control gives surface/limit/clip",
              rec_ctl["surface"] == "tab" and rec_ctl["limit"] == 60.0
              and rec_ctl["hard"] and rec_ctl["layout"] == "clip"
              and rec_ctl["source"] == "control_metrics", rec_ctl)
        st, _, body = get(port, "/api/keys", {"q": "Rat_Name", "limit": 10})
        kj = json.loads(body)
        check("keys API exposes classification fields",
              st == 200 and kj["keys"]
              and all("layout" in x and "surface_source" in x
                      and "classification" in x for x in kj["keys"]),
              json.dumps(kj["keys"][:1])[:300])

        # ---- qa report 2026-12-28: import validation + quality review queue ----
        import sqlite3 as sq4
        cdb2 = sq4.connect(db)
        acc_h = cdb2.execute(
            "SELECT accepted FROM units WHERE key='Wnd_Title_Btn' AND lang='de'"
        ).fetchone()[0]
        cdb2.execute(
            "UPDATE variants SET report=? WHERE hash=?",
            (json.dumps({"findings": [
                {"check": "script_test", "severity": "error",
                 "message": "synthetic import finding"}],
                "errors": 1, "warnings": 0, "verdict": "refused"}),
             acc_h))
        cdb2.commit()
        cdb2.close()
        st, _, body = get(port, "/api/quality", {"lang": "de"})
        qd = json.loads(body)
        check("quality queue lists accepted import findings",
              st == 200 and any(x["key"] == "Wnd_Title_Btn" and x["lang"] == "de"
                                and x["errors"] == 1 for x in qd["findings"]),
              json.dumps(qd)[:300])
        st, _, body = get(port, "/review", {"token": maint_token})
        check("review page shows the data-quality section",
              st == 200 and "data quality" in body and "Wnd_Title_Btn" in body)

        # build_db runs the submit-tier validator over imported git text
        imp_repo = os.path.join(tmp, "imp_repo")
        imp_res = os.path.join(imp_repo, "RemixedDungeon", "src", "main", "res")
        os.makedirs(os.path.join(imp_res, "values"))
        os.makedirs(os.path.join(imp_res, "values-de"))
        with open(os.path.join(imp_res, "values", "strings_all.xml"), "w",
                  encoding="utf-8") as f:
            f.write('<?xml version="1.0" encoding="utf-8"?>\n<resources>\n'
                    '  <string name="Good_One">Good %s</string>\n'
                    '  <string name="Bad_Escape">Bad %s</string>\n'
                    '  <string name="Bad_Lang">Hello</string>\n'
                    '</resources>\n')
        with open(os.path.join(imp_res, "values-de", "strings_all.xml"), "w",
                  encoding="utf-8") as f:
            f.write('<?xml version="1.0" encoding="utf-8"?>\n<resources>\n'
                    '  <string name="Good_One">Gut %s</string>\n'
                    '  <string name="Bad_Escape">Schlecht %s \\u00f3</string>\n'
                    '  <string name="Bad_Lang">Привет</string>\n'
                    '</resources>\n')
        git(imp_repo, "init", "-q")
        git(imp_repo, "add", ".")
        git(imp_repo, "-c", "user.name=mike", "-c", "user.email=mike@rpd",
            "commit", "-m", "imp init")
        imp_db = os.path.join(tmp, "imp.db")
        out = subprocess.run([sys.executable, os.path.join(HERE, "build_db.py"),
                              imp_repo, imp_db, "--no-usage", "--no-metrics",
                              "--seeds", seeds], capture_output=True, text=True)
        cdb3 = sq4.connect(imp_db)
        cdb3.row_factory = sq4.Row
        bad = cdb3.execute(
            "SELECT v.report, t.body FROM units u"
            " JOIN variants v ON v.hash=u.accepted"
            " JOIN texts t ON t.hash=v.text_hash"
            " WHERE u.key='Bad_Lang' AND u.lang='de'").fetchone()
        esc = cdb3.execute(
            "SELECT v.report, t.body FROM units u"
            " JOIN variants v ON v.hash=u.accepted"
            " JOIN texts t ON t.hash=v.text_hash"
            " WHERE u.key='Bad_Escape' AND u.lang='de'").fetchone()
        good = cdb3.execute(
            "SELECT v.report FROM units u JOIN variants v ON v.hash=u.accepted"
            " WHERE u.key='Good_One' AND u.lang='de'").fetchone()
        cdb3.close()
        rep_bad = json.loads(bad["report"]) if bad and bad["report"] else {}
        check("import validation: bad git text carries a report",
              out.returncode == 0 and
              any(f["check"] == "script_test"
                  for f in rep_bad.get("findings", [])),
              (out.stderr[-300:], rep_bad))
        check("import normalization: \\uXXXX decoded on import",
              esc is not None and esc["body"] == "Schlecht %s ó"
              and esc["report"] is None,
              esc and (esc["body"], esc["report"]))
        check("import validation: clean git text keeps report null",
              good is not None and good["report"] is None, good and good["report"])

        # ---- composite agreement variants: base English as the reference ----
        # an agreement variant's source is the base sentence; English never
        # needs a Char_*_[mfn] row of its own. The unit must survive the
        # removal of that row, show the base English with an explanation,
        # inherit the base key's usage sites, and stale with the base while
        # self-healing when the base returns.
        st, _, body = get(port, "/api/unit", {"key": "Char_Hit_f", "lang": "ru"})
        u0 = json.loads(body)
        if (u0.get("accepted") or {}).get("text") != "{0} ударила {1:obj}":
            st, _, body = get(port, "/api/propose", {
                "key": "Char_Hit_f", "lang": "ru",
                "text": "{0} ударила {1:obj}", "mode": "agreement",
                "kind": "edit", "token": vetted_token})
            check("agreement variant accepted for the source test",
                  st == 200, body[:200])
        # give the base key a call site the variant can borrow
        cdb_use = sq4.connect(db)
        cdb_use.execute(
            "INSERT OR REPLACE INTO usage(key,file,line,snippet,kind,ctx) "
            "VALUES(?,?,?,?,?,?)",
            ("Char_Hit", "RemixedDungeon/src/main/java/Game.java", 4,
             "TXT(R.string.Char_Hit);", "java", None))
        cdb_use.commit()
        cdb_use.close()
        st, _, body = get(port, "/api/unit", {"key": "Char_Hit_f", "lang": "ru"})
        u1 = json.loads(body)
        check("agreement variant shows base English as reference",
              st == 200 and u1["en"]["text"] == "{0} hit {1:obj}"
              and u1["en"].get("derived") is True
              and u1["en"].get("source_key") == "Char_Hit"
              and u1.get("blocked_by_source") is False
              and "gender" in (u1["en"].get("explanation") or "")
              and "Russian" in (u1["en"].get("explanation") or ""),
              json.dumps(u1.get("en"))[:400])
        st, _, body = get(port, "/unit", {"key": "Char_Hit_f", "lang": "ru"})
        check("agreement variant page explains why the form is needed",
              st == 200 and "{0} hit {1:obj}" in body
              and "English marks no gender" in body
              and "the verb agrees with a feminine subject" in body, body[:200])
        check("agreement variant inherits the base key's usage sites",
              u1.get("usage") and all(x.get("via_key") == "Char_Hit"
                                      for x in u1["usage"])
              and u1.get("usage_inherited_from") == "Char_Hit",
              json.dumps(u1.get("usage"))[:300])
        check("agreement variant page shows the inherited call site",
              "assembled at runtime from the base" in body
              and "TXT(R.string.Char_Hit);" in body,
              "no inherited usage note")

        # remove the EN variant rows from a full snapshot (English no longer
        # carries them); the Russian unit stays accepted and unblocked
        st, _, body = get(port, "/api/export", {"lang": "en", "format": "json"})
        en_state = json.loads(body)["strings"]
        en_state.pop("Char_Hit_f", None)
        en_state.pop("Char_Hit_m", None)
        payload = base64.b64encode(gzip.compress(json.dumps(
            {"commit": "c0ffee2", "locales": {"en": en_state},
             "full": True}).encode())).decode()
        st, _, body = get(port, "/api/source_sync", {
            "payload": payload, "request_id": "s-agree-remove",
            "token": maint_token})
        r = json.loads(body)
        check("source sync removes EN variant rows", r.get("synced") is True,
              body[:200])
        st, _, body = get(port, "/api/unit", {"key": "Char_Hit_f", "lang": "ru"})
        u2 = json.loads(body)
        check("variant stays accepted after EN variant row removal",
              u2["status"] == "accepted" and u2.get("blocked_by_source") is False
              and u2["en"]["text"] == "{0} hit {1:obj}",
              json.dumps(u2)[:300])
        st, _, body = get(port, "/api/work", {"lang": "ru", "status": "stale"})
        w_stale = json.loads(body)
        check("removed EN variant row is not a stale entry",
              all(x["key"] != "Char_Hit_f" for x in w_stale["units"]),
              json.dumps(w_stale)[:200])
        # validation still sees the base slots without the EN variant row
        st, _, body = get(port, "/api/propose", {
            "key": "Char_Hit_f", "lang": "ru", "text": "слот потерян",
            "mode": "agreement", "dry_run": "1", "token": vetted_token})
        check("derived base source still enforces the slots",
              json.loads(body).get("verdict") == "refused", body[:200])

        # a change to the BASE sentence stales its variants too; reverting
        # the base self-heals them from the recorded source revision
        en_state["Char_Hit"] = "{0} struck {1:obj}"
        payload = base64.b64encode(gzip.compress(json.dumps(
            {"commit": "c0ffee3", "locales": {"en": en_state},
             "full": True}).encode())).decode()
        st, _, body = get(port, "/api/source_sync", {
            "payload": payload, "request_id": "s-agree-base",
            "token": maint_token})
        rb = json.loads(body)
        check("base EN change stales the agreement variant",
              rb.get("stale_marked", 0) >= 2, body[:200])
        st, _, body = get(port, "/api/unit", {"key": "Char_Hit_f", "lang": "ru"})
        check("variant goes stale with its base",
              json.loads(body)["status"] == "stale")
        st, _, body = get(port, "/api/work", {"lang": "ru", "status": "stale"})
        ws = json.loads(body)
        frow = next((x for x in ws["units"] if x["key"] == "Char_Hit_f"), {})
        check("stale queue shows base English with the explanation",
              frow.get("en") == "{0} struck {1:obj}"
              and frow.get("en_source_key") == "Char_Hit"
              and "gender" in (frow.get("en_explanation") or ""),
              json.dumps(frow)[:300])
        en_state["Char_Hit"] = "{0} hit {1:obj}"
        payload = base64.b64encode(gzip.compress(json.dumps(
            {"commit": "c0ffee4", "locales": {"en": en_state},
             "full": True}).encode())).decode()
        st, _, body = get(port, "/api/source_sync", {
            "payload": payload, "request_id": "s-agree-revert",
            "token": maint_token})
        rr = json.loads(body)
        st, _, body = get(port, "/api/unit", {"key": "Char_Hit_f", "lang": "ru"})
        check("reverting the base self-heals the variant",
              rr.get("stale_cleared", 0) >= 2
              and json.loads(body)["status"] == "accepted", body[:200])

        # ---- mobile quick-translate mode (snap-bhh) ----
        st, _, q_body = get(port, "/work", {"lang": "de", "status": "missing"})
        check("quick: work page links to quick mode with filters",
              st == 200 and "quick=1" in q_body
              and "quick translate short plain strings" in q_body
              and "lang=de" in q_body and "status=missing" in q_body,
              q_body[:200])
        # el still has Sample_Plain missing (plain, 16 chars, no slots)
        st, _, q_card = get(port, "/work", {
            "lang": "el", "status": "missing", "quick": "1",
            "ref": "ru", "key": "Sample_Plain"})
        check("quick: card shows EN, reference, budget and direct POST form",
              st == 200 and "Sample_Plain" in q_card
              and "A plain sentence." in q_card
              and "reference: ru" in q_card
              and 'lang="el" dir="ltr"' in q_card
              and "name=action value=quick_propose" in q_card
              and "name=action value=quick_check" in q_card
              and "type=password" in q_card
              and "id=quick-translation" in q_card
              and "enterkeyhint=done" in q_card
              and "full unit page" in q_card
              and "quick=1" in q_card,
              q_card[:300])
        st, _, q_empty = get(port, "/work", {
            "lang": "el", "status": "missing", "quick": "1",
            "family": "template"})
        check("quick: template family is excluded with an explanation",
              st == 200 and "No short plain strings left" in q_empty
              and "id=quick-translation" not in q_empty, q_empty[:200])
        st, _, q_chk = post_form(port, "/work", urllib.parse.urlencode({
            "action": "quick_check", "lang": "el", "status": "missing",
            "ref": "ru", "unit": "Sample_Plain",
            "preview": "Απλή πρόταση."}))
        check("quick: check POST renders preview and direct Submit button",
              st == 200 and "Απλή πρόταση." in q_chk
              and "passes clean" in q_chk
              and "name=action value=quick_propose" in q_chk
              and "Απλή πρόταση.</textarea>" in q_chk
              and "type=password" in q_chk,
              q_chk[:400])
        st, hd_q, _ = post_form(port, "/work", urllib.parse.urlencode({
            "action": "quick_propose", "lang": "el", "status": "missing",
            "ref": "ru", "unit": "Sample_Plain",
            "preview": "Απλή πρόταση.", "request_id": "quick-1",
            "token": maint_token}))
        loc_q = hd_q.get("Location", "")
        check("quick: POST propose redirects with saved marker",
              st == 303 and loc_q.startswith("/work?") and "quick=1" in loc_q
              and "saved=Sample_Plain" in loc_q and "lang=el" in loc_q,
              f"{st} {loc_q[:160]}")
        st, _, q_after = get(port, loc_q if loc_q.startswith("/") else "/" + loc_q)
        check("quick: saved message shown and next card opens",
              st == 200 and "stored" in q_after and "Sample_Plain" in q_after
              and "id=quick-translation" in q_after, q_after[:200])
        st, _, u_q = get(port, "/api/unit", {
            "key": "Sample_Plain", "lang": "el"})
        uq = json.loads(u_q)
        check("quick: submitted text is a variant of the unit",
              any(v["text"] == "Απλή πρόταση." for v in uq.get("variants", [])),
              json.dumps(uq.get("variants"))[:200])

        # newline normalization: real line breaks are accepted and rendered
        sys.path.insert(0, HERE)
        import checks
        check("normalize_newlines: real line breaks become Android escapes",
              checks.normalize_newlines("a\r\nb\rc\nd") == "a\\nb\\nc\\nd")
        check("normalize_newlines: existing escapes stay untouched",
              checks.normalize_newlines("a\\nb") == "a\\nb")
        rep_newline = checks.check_candidate(
            "de", "Sample_Plain", "first line\nsecond line",
            {"Sample_Plain": "first line\nsecond line"}, {},
            width_fn=lambda t: 10.0 * len(t))
        check("real newlines are accepted, normalized and flagged",
              rep_newline.normalized_value == "first line\\nsecond line"
              and any(f["check"] == "line_breaks_normalized" for f in rep_newline.findings),
              str(rep_newline.normalized_value))
        st, _, nl_store_body = get(port, "/api/propose", {
            "key": "Sample_Plain", "lang": "de",
            "text": "first line\nsecond line", "kind": "edit",
            "token": maint_token, "request_id": "newline-store-1"})
        nl_store = json.loads(nl_store_body)
        st, _, nl_unit_body = get(port, "/api/unit", {
            "key": "Sample_Plain", "lang": "de"})
        nl_unit = json.loads(nl_unit_body)
        check("real newline submit stores the canonical \\n escape",
              st == 200 and nl_store.get("stored") is True
              and any(v["text"] == "first line\\nsecond line"
                      for v in nl_unit.get("variants", [])),
              nl_store_body[:300])
        st, _, unit_nl = get(port, "/unit", {
            "key": "Sample_Plain", "lang": "de",
            "preview": "alpha\nbeta"})
        check("unit page renders line breaks as <br>",
              st == 200 and "alpha<br>beta" in unit_nl,
              unit_nl[:200])
        st, _, jl_nl = get(port, "/api/export", {"lang": "de",
                                                  "format": "jsonl"})
        de_jl = {a: b for a, b in (json.loads(line)
                                   for line in jl_nl.splitlines() if line.strip())}
        check("export jsonl decodes Android \\n escapes for the game",
              de_jl.get("Sample_Plain") == "first line\nsecond line",
              repr(de_jl.get("Sample_Plain")))
        st, _, q_nl = get(port, "/work", {
            "lang": "de", "status": "missing", "quick": "1",
            "unit": "Sample_Plain", "preview": "alpha\nbeta"})
        check("quick card renders line breaks in preview and textarea",
              st == 200 and "alpha<br>beta" in q_nl and "alpha\nbeta" in q_nl,
              q_nl[:200])
        st, _, help_nl = get(port, "/help")
        check("/help documents line breaks",
              "Real line breaks are accepted" in help_nl,
              help_nl[:200])
        st, _, llms_nl = get(port, "/llms.txt")
        check("llms.txt documents line breaks",
              "Real line breaks are accepted" in llms_nl,
              llms_nl[:200])
        st, _, agents_nl = get(port, "/AGENTS.md")
        check("AGENTS.md documents line breaks",
              "Line breaks: a value written with a real line break" in agents_nl,
              agents_nl[:200])

        # a stored-form key with no English row (English carries no stored
        # forms) is work in a locale that carries the role: it must reach
        # the work queue and the guided editor, not blocked_by_source
        import sqlite3 as sq_sf
        c_sf = sq_sf.connect(db)
        c_sf.execute(
            "INSERT OR IGNORE INTO keys(id,family,surface,budget_limit,"
            "budget_hard,budget_origin,base,notes) VALUES(?,?,?,?,?,?,?,?)",
            ("Beetle_Name_Objective", "stored_form", "label", 130.0, 1,
             "derived", "Beetle_Name", ""))
        c_sf.execute(
            "INSERT OR REPLACE INTO units(key,lang,accepted,status,"
            "stale_since,en_source,state_ts) VALUES(?,?,?,?,?,?,?)",
            ("Beetle_Name_Objective", "ru", None, "missing", None, None, 1))
        c_sf.commit()
        c_sf.close()
        st, _, body = get(port, "/api/work", {
            "lang": "ru", "status": "missing", "family": "stored_form"})
        w_sf = json.loads(body)
        check("stored form without EN row stays in the work queue",
              any(u["key"] == "Beetle_Name_Objective" for u in w_sf["units"]),
              body[:200])
        st, _, body = get(port, "/api/unit", {
            "key": "Beetle_Name_Objective", "lang": "ru"})
        usf = json.loads(body)
        check("stored form without EN row is not blocked_by_source",
              st == 200 and usf.get("blocked_by_source") is False,
              body[:200])
        st, _, body = get(port, "/api/propose", {
            "key": "Beetle_Name_Objective", "lang": "ru", "text": "жука",
            "mode": "stored_form", "dry_run": "1", "token": vetted_token})
        rsf = json.loads(body)
        check("stored form without EN row accepts a guided proposal",
              st == 200 and rsf.get("verdict") != "refused", body[:200])
        st, _, body = get(port, "/api/stats")
        rstats = next(x for x in json.loads(body)["locales"]
                      if x["locale"] == "ru")
        check("dashboard stored_form missing count matches the queue",
              rstats["missing_by_family"].get("stored_form") == w_sf["total"],
              (rstats["missing_by_family"].get("stored_form"), w_sf["total"]))

    finally:
        if proc:
            proc.terminate()
        shutil.rmtree(tmp, ignore_errors=True)

    print()
    if FAILURES:
        print(f"{len(FAILURES)} FAILED: " + ", ".join(FAILURES))
        return 1
    print("all l10n site tests passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
