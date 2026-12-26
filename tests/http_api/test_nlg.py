#!/usr/bin/env python3
"""Language aware text sweep: every converted combat message x every named
entity, in every shipped language, through the live renderer (/debug/nlg_sweep).

The harness reads the entity kinds from the default strings (there is no
runtime key enumeration), then for each language switches the game to it
(/debug/set_lang, exactly as the settings dialog does) and asks the server to
render.  The server reports:
  leftover_slot  a slot or printf specifier survived          - always a failure
  no_template    a gender variant is missing                    - always a failure
  uninflected    a role with neither a stored form nor a rule   - "hard" severity
                 fails for the languages listed in COMPLETE, which carry full
                 forms; the rest are reported so the gap stays visible
Sample lines are printed per language for a human (or a vision model) to read.

Needs the headless jar: RPD_HEADLESS_JAR=<path to RemixedDungeon-Headless.jar>.
A throwaway game dir is prepared the way CI does it.
"""
import argparse
import glob
import json
import os
import signal
import subprocess
import sys
import tempfile
import time
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from headless_server import server_command  # noqa: E402

# kinds whose name is an uninflected loanword or model number (тенгу, зомби,
# ДМ-300): no stored case form is the design, the nominative fallback is the
# right text - "uninflected" on them is not a gap (tools/nlg_forms.INVARIABLE,
# docs/nlg-language-aware-text.md)
sys.path.insert(0, os.path.join(REPO, "tools"))
from nlg_forms import INVARIABLE   # noqa: E402

# a hard finding the design accounts for
def by_design(f):
    return f["what"] == "uninflected" and f["kind"].split(":")[0] in INVARIABLE

LANGS_DEFAULT = ["en", "ru", "uk", "pl", "de", "tr", "hu", "ko", "ja", "ar", "he", "fr",
                 "es", "it", "pt_BR", "nl", "el", "vi", "in", "ms", "zh_CN", "zh_TW"]
# languages whose non-object roles are fully stored; "uninflected" fails there
COMPLETE = ["ru", "uk", "pl"]
FOLDER = {"en": "values", "pt_BR": "values-pt-rBR", "zh_CN": "values-zh-rCN", "zh_TW": "values-zh-rTW"}

OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def kinds():
    # en carries no <Kind>_Gender (a genderless language) - ru stands for the
    # kinds that have one
    path = os.path.join(REPO, "RemixedDungeon/src/main/res/values-ru/strings_all.xml")
    names = {e.get("name") for e in ET.parse(path).getroot() if e.get("name")}
    gendered = {k[:-len("_Gender")] for k in names if k.endswith("_Gender")}
    # every being of the game (mobs, npcs): the ones without a <Kind>_Gender
    # string are what the no_gender finding is for (gender languages only)
    mobs = {os.path.splitext(os.path.basename(p))[0] for p in
            glob.glob(os.path.join(REPO, "RemixedDungeon/src/main/assets/mobsDesc", "*.json"))}
    return sorted(gendered | mobs)


def game_dir():
    """Throwaway run directory.  Only en/ru ship in full; the sweep needs every
    locale, so the strings are generated complete beside it (RPD_FULL_LOCALES=1,
    see tools/min_locale.py).  The headless build resolves ../l10ns/ from the
    working directory, the same layout CI uses."""
    d = tempfile.mkdtemp(prefix="rpd_nlg_")
    run = os.path.join(d, "rundir")
    os.makedirs(run)
    for name, target in {"assets": "RemixedDungeon/src/main/assets",
                         "d_assets": "RemixedDungeonDesktop/src/desktop/d_assets"}.items():
        os.symlink(os.path.join(REPO, target), os.path.join(d, name))
    env = dict(os.environ, RPD_FULL_LOCALES="1", RPD_L10N_DIR=os.path.join(d, "l10ns"))
    subprocess.run([sys.executable, "make_json.py"], cwd=os.path.join(REPO, "RemixedDungeonDesktop"),
                   env=env, check=True, stdout=subprocess.DEVNULL)
    return run

def api(base, path, timeout=90):
    with OPENER.open(base + path, timeout=timeout) as r:
        return json.loads(r.read().decode())


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", default="11007")
    ap.add_argument("--langs", default="")
    ap.add_argument("--out", default="/tmp/nlg_sweep")
    args = ap.parse_args()
    langs = args.langs.split(",") if args.langs else LANGS_DEFAULT
    base = f"http://127.0.0.1:{args.port}"

    if not os.environ.get("RPD_GAME_DIR"):
        os.environ["RPD_GAME_DIR"] = game_dir()
    cmd, workdir = server_command(args.port)
    log = open(os.path.join(args.out if os.path.isdir(args.out) else tempfile.gettempdir(),
                            "nlg_sweep_game.log"), "w")
    proc = subprocess.Popen(cmd, cwd=workdir, stdout=log, stderr=subprocess.STDOUT,
                            start_new_session=True)
    try:
        t0 = time.time()
        while True:
            try:
                with OPENER.open(base + "/ready", timeout=2) as r:
                    if b"true" in r.read():
                        break
            except Exception:
                pass
            if time.time() - t0 > 180:
                sys.exit("game did not come up")
            time.sleep(2)

        kind_list = kinds()
        query = urllib.parse.urlencode({"kinds": ",".join(kind_list)})
        failed = False
        report = {}
        print("%-6s %6s %5s %5s  %s" % ("lang", "checked", "hard", "soft", "samples"))
        for lang in langs:
            r = api(base, f"/debug/set_lang?lang={lang}")
            if not r.get("success") or r.get("lang") != lang:
                print("%-6s LANGUAGE SWITCH FAILED %s" % (lang, json.dumps(r)[:120]))
                failed = True
                continue
            time.sleep(1.5)   # the strings reload on the UI thread
            rep = api(base, "/debug/nlg_sweep?" + query)
            if "error" in rep:
                print("%-6s SWEEP ERROR %s" % (lang, rep["error"]))
                failed = True
                continue
            report[lang] = rep
            hard = [f for f in rep["failures"] if f["severity"] == "hard" and not by_design(f)]
            if hard and lang in COMPLETE:
                failed = True
            print("%-6s %6d %5d %5d  %s" % (lang, rep["checked"], rep["hard"], rep["soft"],
                                           " | ".join(rep["samples"][:3])))
            seen = set()
            for f in hard[:6]:
                key = (f["message"], f["what"])
                if key not in seen:
                    seen.add(key)
                    print("        hard: %s %s %s" % (f["message"], f["what"], f["kind"]))
            for line in rep.get("countSamples", [])[:3]:
                print("        count:", line.replace("\n", " ")[:150])
            soft = {}
            for f in rep["failures"]:
                if f["severity"] == "soft":
                    soft[f["what"]] = soft.get(f["what"], 0) + 1
            if soft:
                print("        soft:", ", ".join("%s x%d" % kv for kv in sorted(soft.items())))
            if rep.get("agreement"):
                print("        agree:", "; ".join(str(x)[:110] for x in rep["agreement"][:2]))
            if rep.get("roleProbes"):
                print("        roles:", ", ".join(str(x) for x in rep["roleProbes"]))
        # the script side must render through the same layer: entities created
        # in Lua take their forms, counts pluralize, printf strings still work
        lua_cases = {
            "return RPD.format(\"{0} x {1}\", RPD.Nlg:formed(\"гядрослизь\", \"f\"), \"b\")": "гядрослизь x b",
            "return RPD.format(\"{0} x {1}\", \"a\", \"b\")": "a x b",
            "return RPD.format(\"Char_Stole\", RPD.Dungeon.hero, "
            "RPD.ItemFactory:itemByName(\"WandOfMagicMissile\"), RPD.MobFactory:mobByName(\"Rat\"))":
                "украл предмет Палочку Волшебных Зарядов у сумчатой крысы!",
            "return RPD.format(\"MeleeWeapon_Info2a\", 3)": "Средний урон 3 единицы за удар.",
            "return RPD.format(\"%1$s и %2$s\", \"а\", \"б\")": "а и б",
        }
        r = api(base, "/debug/set_lang?lang=ru")
        time.sleep(1.5)
        for code, expected in lua_cases.items():
            res = api(base, "/debug/lua_eval?code=" + urllib.parse.quote(
                'local RPD = require "scripts/lib/commonClasses" ' + code))
            got = res.get("result") if res.get("success") else res.get("error", "")[:120]
            ok = isinstance(got, str) and expected in got
            print("lua %-4s %s" % ("ok" if ok else "FAIL", (got if isinstance(got, str) else str(got))[:90]))
            if not ok:
                failed = True

        os.makedirs(args.out, exist_ok=True)
        with open(os.path.join(args.out, "report.json"), "w", encoding="utf-8") as fh:
            json.dump(report, fh, ensure_ascii=False, indent=1)
        print("report:", os.path.join(args.out, "report.json"), "| kinds:", len(kind_list),
              "| complete langs:", ",".join(COMPLETE))
        return 1 if failed else 0
    finally:
        os.killpg(os.getpgid(proc.pid), signal.SIGTERM)
        try:
            proc.wait(10)
        except subprocess.TimeoutExpired:
            os.killpg(os.getpgid(proc.pid), signal.SIGKILL)


if __name__ == "__main__":
    sys.exit(main())
