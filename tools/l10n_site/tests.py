#!/usr/bin/env python3
"""Selftest suite for the l10n site (the flatboard shape).

Builds a scratch git repo (a tiny res tree), imports it with build_db.py,
boots site.py on a loopback port and exercises the whole flow: identity
claim, dry_run, propose, vetted edit acceptance, votes and the challenger
rules, moderation, source sync staleness, work queue, render, idempotency,
the MCP door and the html pages.

No network, no repo state touched. Wired into python-tests.yml.
"""

import hashlib
import json
import os
import shutil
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
    <string name="Rat_Name">rat</string>
    <string name="Rat_Name_Gen">of the rat</string>
    <string name="Rat_Gender">masculine</string>
    <string name="Wnd_Title_Btn">Press</string>
    <string name="Sample_Plain">A plain sentence.</string>
    <string name="Nlg_Points_one">{0} point</string>
    <string name="Nlg_Points_other">{0} points</string>
</resources>
""")
    subprocess.run(["git", "init", "-q", repo], check=True)
    git(repo, "add", ".")
    git(repo, "-c", "user.name=mike", "-c", "user.email=mike@rpd", "commit", "-m", "en init")
    for lang, body in (
        ("de", ('<string name="Char_Hit">{0} trifft {1:obj}</string>\n'
                '<string name="Rat_Name">Ratte</string>\n'
                '<string name="AC_Kick">Treten</string>\n'
                '<string name="Wnd_Title_Btn">Drücken</string>\n')),
        ("ru", ('<string name="Char_Hit">{0} ударил {1:obj}</string>\n'
                '<string name="Rat_Name">крыса</string>\n'
                '<string name="AC_Kick">Пнуть</string>\n')),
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
    <string name="Rat_Name">rat</string>
    <string name="Rat_Name_Gen">of the rat</string>
    <string name="Rat_Gender">masculine</string>
    <string name="Wnd_Title_Btn">Press</string>
    <string name="Sample_Plain">A plain sentence.</string>
    <string name="Nlg_Points_one">{0} point</string>
    <string name="Nlg_Points_other">{0} points</string>
</resources>
""")
    git(repo, "add", ".")
    git(repo, "-c", "user.name=mike", "-c", "user.email=mike@rpd", "commit", "-m", "en tweak")
    # usage: a java file and a lua file referencing keys
    src = os.path.join(repo, "RemixedDungeon", "src", "main", "java")
    os.makedirs(src, exist_ok=True)
    with open(os.path.join(src, "Game.java"), "w") as f:
        f.write("public class Game { void x() { TXT(R.string.AC_Kick); } }\n")
    scripts = os.path.join(repo, "scripts")
    os.makedirs(scripts, exist_ok=True)
    with open(os.path.join(scripts, "item.lua"), "w") as f:
        f.write('local K = "Rat_Name"\n')
    return repo


def repo_init(repo):
    return ["init", "-q", repo]


def build_db(repo, db, seeds):
    out = subprocess.run([sys.executable, os.path.join(HERE, "build_db.py"),
                          repo, db, "--no-usage", "--seeds", seeds],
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


def post_json(port, path, payload):
    req = urllib.request.Request(f"http://127.0.0.1:{port}{path}",
                                 data=json.dumps(payload).encode("utf-8"),
                                 headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            return r.status, json.loads(r.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read().decode("utf-8"))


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
        with open(seeds, "w") as f:
            json.dump({"identities": {
                "mike": {"standing": "vetted", "note": "maintainer",
                         "token_hash": token_hash(maint_token)},
                "hermes": {"standing": "vetted",
                           "token_hash": token_hash(vetted_token)},
                "newcomer": {"standing": "pending",
                             "token_hash": token_hash(pending_token)},
            }}, f)
        db = os.path.join(tmp, "l10n.db")
        build_db(repo, db, seeds)

        proc = subprocess.Popen([sys.executable, os.path.join(HERE, "site.py"),
                                 "--host", "127.0.0.1", "--port", str(port),
                                 "--db", db],
                                stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
        if not wait_port(port):
            print("server did not boot")
            return 1

        # ---- read surfaces ----
        st, hd, body = get(port, "/api/stats")
        stats = json.loads(body)
        check("stats 3 locales", st == 200 and len(stats["locales"]) == 3)
        ru = next(x for x in stats["locales"] if x["locale"] == "ru")
        check("ru accepted >= 3", ru["accepted"] >= 3, ru)

        st, hd, body = get(port, "/api/unit", {"key": "Char_Hit", "lang": "de"})
        u = json.loads(body)
        check("unit accepted text", u["accepted"]["text"] == "{0} trifft {1:obj}")
        check("unit family template", u["family"] == "template")
        check("unit en source", u["en"]["text"] == "{0} hit {1:obj}")
        check("unit budget", u["budget"]["limit"] is not None)
        check("unit usage from git history", u["history"]["variants"] >= 1)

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

        # pending identity: proposal goes to the queue, vote not counted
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

        # challenger rule: two vetted upvotes elect a challenger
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

        # generated family refused
        st, _, body = get(port, "/api/propose", {
            "key": "Rat_Gender", "lang": "de", "text": "feminine", "token": vetted_token})
        check("gender token refused", json.loads(body).get("verdict") == "refused")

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
        rep2 = checks.check_candidate(
            "de", "Fake_Title_Long", "x" * 40, {"Fake_Title_Long": "y" * 40}, {},
            width_fn=lambda t: 10.0 * len(t),
            declared_budget=("description", None, False))
        check("declared surface override reclasses", rep2.surface == "description" and
              rep2.origin == "declared" and not rep2.errors)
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

        # mcp door
        st, r = post_json(port, "/mcp", {"jsonrpc": "2.0", "id": 1, "method": "unit",
                                         "params": {"key": "Char_Hit", "lang": "de"}})
        check("mcp unit", st == 200 and r["result"]["accepted"]["text"].startswith("{0} trifft"))
        st, r = post_json(port, "/mcp", {"jsonrpc": "2.0", "id": 2, "method": "propose",
                                         "params": {"key": "Char_Hit", "lang": "de",
                                                    "text": "%s trifft %s",
                                                    "token": vetted_token}})
        check("mcp propose refused", r["result"].get("verdict") == "refused" or
              r.get("error") is not None)

        # activity feed + rss
        st, _, body = get(port, "/activity")
        check("activity page", st == 200 and "challenge_won" in body)
        st, _, body = get(port, "/activity", {"format": "rss"})
        check("rss", st == 200 and "<rss" in body)

        # 404s
        st, _, _ = get(port, "/nope")
        check("404 page", st == 404)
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
