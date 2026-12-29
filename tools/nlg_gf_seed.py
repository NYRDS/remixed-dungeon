#!/usr/bin/env python3
"""Seed stored NLG forms with Grammatical Framework (RGL) and fill gaps.

The stored-form locales of the NLG layer (docs/nlg-language-aware-text.md):
  ru, uk, pl  - Objective, Gen
  de          - Indef, Dat
  fr, it, es, pt-rBR, nl, el - Indef

Reads each locale's localized <Kind>_Name / <Kind>_Gender strings, generates a
GF application grammar with one concrete syntax per locale, compiles it with
the RGL and linearizes every stored role.  Writes seed.json / seed-<locale>.xml
/ seed-diffs.json / seed-report.txt to --out and, with --apply, inserts the
seed value for every missing stored-form gap in values-*/strings_all.xml
(existing non-empty translations are never overwritten; only single-word
source names are seeded because multi-word GF smart-paradigm output is too
rough; proper names, plural-only names, invariable kinds and title kinds are
skipped).

Requires GF 3.12 and the RGL .gfo release extracted under --gf-dir:
  <gf-dir>/root/usr/bin/gf        (gf-core 3.12 deb, dpkg-deb -x)
  <gf-dir>/root/usr/lib           (libpgf etc.)
  <gf-dir>/rgl-flat/              (rgl-prebuilt .gfo files in one directory)
  <gf-dir>/root/usr/local/lib/python*/dist-packages/pgf*.egg  (Python binding)
Default --gf-dir is $GF_DIR or /tmp/gigatool/gf.

Usage:
    python3 tools/nlg_gf_seed.py [--gf-dir DIR] [--out DIR] [--apply]
"""
import argparse
import glob
import json
import os
import re
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path
from xml.sax.saxutils import escape as xml_escape

TOOLS = Path(__file__).resolve().parent
ROOT = TOOLS.parent
RES = ROOT / "RemixedDungeon/src/main/res"
MOBS = ROOT / "RemixedDungeon/src/main/assets/mobsDesc"

sys.path.insert(0, str(TOOLS))
import nlg_keys  # noqa: E402
import nlg_forms  # noqa: E402

# locale -> concrete suffix, resource dir, role function -> stored key suffix
LOCALES = {
    "ru": ("Rus", "values-ru", {"AccForm": "Objective", "GenForm": "Gen"}),
    "uk": ("Ukr", "values-uk", {"AccForm": "Objective", "GenForm": "Gen"}),
    "pl": ("Pol", "values-pl", {"AccForm": "Objective", "GenForm": "Gen"}),
    "de": ("Ger", "values-de", {"IndefForm": "Indef", "DatForm": "Dat"}),
    "fr": ("Fre", "values-fr", {"IndefForm": "Indef"}),
    "it": ("Ita", "values-it", {"IndefForm": "Indef"}),
    "es": ("Spa", "values-es", {"IndefForm": "Indef"}),
    "pt-rBR": ("Por", "values-pt-rBR", {"IndefForm": "Indef"}),
    "nl": ("Dut", "values-nl", {"IndefForm": "Indef"}),
    "el": ("Gre", "values-el", {"IndefForm": "Indef"}),
}

DUMMY_EXPR = {
    "ru": 'mkCN (ParadigmsRus.mkN "слово" Neut Inanimate)',
    "uk": 'ParadigmsUkr.mkN "слово"',
    "pl": 'mkCN (ParadigmsPol.mkN "słowo" Neut)',
    "de": 'mkCN (ParadigmsGer.mkN "Ding" Neutr)',
    "fr": 'mkCN (ParadigmsFre.mkN "chose" Fem)',
    "it": 'mkCN (ParadigmsIta.mkN "cosa" Fem)',
    "es": 'mkCN (ParadigmsSpa.mkN "cosa" Fem)',
    "pt-rBR": 'mkCN (ParadigmsPor.mkN "coisa" Fem)',
    "nl": 'mkCN (ParadigmsDut.mkN "ding" Neutr)',
    "el": '"x"',
}

# Kinds whose form must stay the bare name: titles, proper names, plural-only
# and invariable names (the same sets the NLG tooling/rulings use).
TITLE_SKIP = {"Hero", "BellaNPC", "BlackSkull", "HeartOfDarkness", "Goo"}


def parse_args(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--gf-dir", default=os.environ.get("GF_DIR", "/tmp/gigatool/gf"))
    ap.add_argument("--out", default=os.environ.get(
        "NLG_GF_SEED_OUT", str(Path(tempfile.gettempdir()) / "nlg_gf_seed")))
    ap.add_argument("--apply", action="store_true",
                    help="insert seed values for missing stored-form gaps")
    ap.add_argument("--inner-env", action="store_true", help=argparse.SUPPRESS)
    return ap.parse_args(argv)


def ensure_pgf_env(args):
    """Re-exec with LD_LIBRARY_PATH/PYTHONPATH so importing pgf works."""
    if args.inner_env:
        return
    gf = Path(args.gf_dir)
    env = os.environ.copy()
    lib = str(gf / "root/usr/lib")
    env["LD_LIBRARY_PATH"] = lib + (":" + env["LD_LIBRARY_PATH"]
                                    if env.get("LD_LIBRARY_PATH") else "")
    eggs = sorted(glob.glob(str(gf / "root/usr/local/lib/python*/dist-packages/pgf*.egg")))
    if eggs:
        pp = env.get("PYTHONPATH")
        env["PYTHONPATH"] = ":".join(eggs + ([pp] if pp else []))
    env["NLG_GF_SEED_INNER"] = "1"
    argv = [sys.executable, str(Path(__file__).resolve()), *sys.argv[1:], "--inner-env"]
    os.execvpe(sys.executable, argv, env)


def strings(locale_dir):
    path = RES / locale_dir / "strings_all.xml"
    return {e.get("name"): "".join(e.itertext())
            for e in ET.parse(path).getroot() if e.get("name")}


def gf_string(s):
    return '"' + s.replace("\\", "\\\\").replace('"', '\\"') + '"'


def clean_name(s):
    return " ".join((s or "").split())


def gender_of(texts, kind):
    return (texts.get(kind + "_Gender") or "").strip().lower()


def greek_gender(texts, kind, name):
    indef = texts.get(kind + "_Name_Indef") or ""
    first = indef.strip().split()[0] if indef.strip() else ""
    if first in ("μια", "μία"):
        return "Fem"
    if first == "ένας":
        return "Masc"
    if first == "ένα":
        return "Neut"
    word = name.split()[-1].lower()
    if word.endswith(("η", "α", "ή")):
        return "Fem"
    if word.endswith(("ο", "ι", "μα", "ό")):
        return "Neut"
    return "Masc"


def gender_expr(locale, texts, kind, name, beings):
    tok = gender_of(texts, kind)
    if locale == "ru":
        base = {"masculine": "Masc", "feminine": "Fem", "neuter": "Neut"}.get(tok, "Masc")
        return base + (" Animate" if kind in beings else " Inanimate")
    if locale == "pl":
        if tok == "feminine":
            return "Fem"
        if tok == "neuter":
            return "Neut"
        return "Masc Animate" if kind in beings else "Masc Inanimate"
    if locale == "de":
        return {"masculine": "Masc", "feminine": "Fem", "neuter": "Neutr"}.get(tok, "Masc")
    if locale in ("fr", "it", "es", "pt-rBR"):
        return "Fem" if tok == "feminine" else "Masc"
    if locale == "nl":
        return "Neutr" if tok == "neuter" else "Utr"
    if locale == "el":
        return greek_gender(texts, kind, name)
    if locale == "uk":
        return None
    raise AssertionError(locale)


def concrete_source(locale, concr, texts, kinds, beings, gf_ids, skips=()):
    """A concrete syntax module for one locale."""
    module = "NlgSeed" + concr
    lang_mod = {"ru": "Rus", "uk": "Ukr", "pl": "Pol", "de": "Ger", "fr": "Fre",
                "it": "Ita", "es": "Spa", "pt-rBR": "Por", "nl": "Dut", "el": "Gre"}[locale]
    lines = []
    if locale == "uk":
        opens = "CatUkr, ParadigmsUkr, ResUkr, ParamX, Prelude"
    elif locale == "ru":
        opens = "SyntaxRus, ParadigmsRus, ResRus, Prelude"
    elif locale == "pl":
        opens = "SyntaxPol, ParadigmsPol, ResPol, Prelude"
    elif locale == "de":
        opens = "SyntaxGer, ParadigmsGer, ResGer, Prelude"
    elif locale in ("fr", "it", "es", "pt-rBR"):
        opens = f"Syntax{lang_mod}, Paradigms{lang_mod}, Res{lang_mod}, CommonRomance, Prelude"
    elif locale == "nl":
        opens = "SyntaxDut, ParadigmsDut, ResDut, ConstructorsDut, Prelude"
    elif locale == "el":
        opens = "Prelude"
    else:
        raise AssertionError(locale)

    lines.append(f"concrete {module} of NlgSeed = open {opens} in {{")
    lines.append("  lincat")
    kind_lincat = "N" if locale == "uk" else ("Str" if locale == "el" else "CN")
    lines.append("    Kind = " + kind_lincat + " ;")
    lines.append("    Form = Str ;")
    lines.append("  lin")

    el_articles = None
    if locale == "el":
        counts = {}
        for k2 in kinds:
            ind = (texts.get(k2 + "_Name_Indef") or "").strip()
            if not ind:
                continue
            first = ind.split()[0]
            g2 = {"μια": "Fem", "μία": "Fem", "ένας": "Masc", "ένα": "Neut"}.get(first)
            if g2:
                counts.setdefault(g2, {})
                counts[g2][first] = counts[g2].get(first, 0) + 1
        el_articles = {g2: max(c, key=c.get) for g2, c in counts.items()}
        for g2, default in (("Masc", "ένας"), ("Fem", "μία"), ("Neut", "ένα")):
            el_articles.setdefault(g2, default)

    for kind in kinds:
        name = clean_name(texts[kind + "_Name"])
        g = gender_expr(locale, texts, kind, name, beings)
        if (locale, kind) in skips:
            expr = DUMMY_EXPR[locale]
        elif locale == "el":
            expr = gf_string(el_articles[g] + " " + name)
        elif locale == "uk":
            # ParadigmsUkr has no paradigm for Latin/digit names (DM-300):
            # transliterate the known Latin letters just for the inflection
            safe = re.sub(r"[A-Za-z]",
                          lambda m: {"D": "Д", "M": "М"}.get(m.group(0), m.group(0)),
                          name) if re.search(r"[A-Za-z]", name) else name
            expr = f"ParadigmsUkr.mkN {gf_string(safe)}"
        else:
            expr = f"mkCN (Paradigms{lang_mod}.mkN {gf_string(name)} {g})"
            if locale == "pl":
                expr = f"mkCN (ParadigmsPol.mkN {gf_string(name)} ({g}))"
        lines.append(f"    {gf_ids[kind]} = {expr} ;")

    if locale == "ru":
        lines += [
            "    AccForm k = k.s ! Sg ! Acc ;",
            "    GenForm k = k.s ! Sg ! Gen ;",
            "    DatForm k = k.s ! Sg ! Dat ;",
            "    IndefForm k = k.s ! Sg ! Nom ;",
        ]
    elif locale == "uk":
        lines += [
            "    AccForm k = k.s ! Acc ! Sg ;",
            "    GenForm k = k.s ! Gen ! Sg ;",
            "    DatForm k = k.s ! Dat ! Sg ;",
            "    IndefForm k = k.s ! Nom ! Sg ;",
        ]
    elif locale == "pl":
        lines += [
            "    AccForm k = k.s ! Sg ! Acc ;",
            "    GenForm k = k.s ! Sg ! Gen ;",
            "    DatForm k = k.s ! Sg ! Dat ;",
            "    IndefForm k = k.s ! Sg ! Nom ;",
        ]
    elif locale == "de":
        lines += [
            "    AccForm k = k.s ! Strong ! Sg ! Acc ;",
            "    GenForm k = k.s ! Strong ! Sg ! Gen ;",
            "    DatForm k = let np = mkNP a_Det k in np.s ! False ! Dat ;",
            "    IndefForm k = let np = mkNP a_Det k in np.s ! False ! Acc ;",
        ]
    elif locale in ("fr", "it", "es", "pt-rBR"):
        lines += [
            "    AccForm k = k.s ! Sg ;",
            "    GenForm k = k.s ! Sg ;",
            "    DatForm k = k.s ! Sg ;",
            "    IndefForm k = let np = mkNP a_Det k in (np.s ! Acc).comp ;",
        ]
    elif locale == "nl":
        lines += [
            '    AccForm _ = "" ;',
            '    GenForm _ = "" ;',
            '    DatForm _ = "" ;',
            "    IndefForm k = let np = ConstructorsDut.mkNP a_Det k in np.s ! NPNom ;",
        ]
    elif locale == "el":
        lines += [
            '    AccForm _ = "" ;',
            '    GenForm _ = "" ;',
            '    DatForm _ = "" ;',
            "    IndefForm k = k ;",
        ]
    lines.append("}")
    return "\n".join(lines) + "\n"


def compile_and_linearize(args):
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    gf = Path(args.gf_dir)
    texts_by_locale = {loc: strings(d) for loc, (_, d, _) in LOCALES.items()}
    beings = {p.stem for p in MOBS.glob("*.json")}

    ru = texts_by_locale["ru"]
    universe = sorted(k[:-7] for k in ru if k.endswith("_Gender"))
    kinds, skipped = [], []
    for kind in universe:
        names = [texts_by_locale[loc].get(kind + "_Name") for loc in LOCALES]
        if any(n is None or "%" in n or not clean_name(n) or re.search(r"\d", n)
               for n in names):
            skipped.append(kind)
        else:
            kinds.append(kind)
    print(f"kinds: {len(kinds)} usable, {len(skipped)} skipped: {skipped[:10]}")

    gf_ids = {kind: "K_" + "".join(ch if ch.isalnum() else "_" for ch in kind)
              for kind in kinds}
    ab = ["abstract NlgSeed = {", "  cat Kind ;", "  cat Form ;", "  fun"]
    ab.append("    " + " , ".join(gf_ids[k] for k in kinds) + " : Kind ;")
    ab += ["    AccForm , GenForm , DatForm , IndefForm : Kind -> Form ;", "}"]
    (out / "NlgSeed.gf").write_text("\n".join(ab) + "\n", encoding="utf-8")

    expr_to_kind = {v: k for k, v in gf_ids.items()}
    concr_to_loc = {c: l for l, (c, _, _) in LOCALES.items()}
    skips = set()
    env = dict(os.environ,
               LD_LIBRARY_PATH=str(gf / "root/usr/lib"),
               GF_LIB_PATH=str(gf / "rgl-flat"))
    for attempt in range(20):
        concretes = []
        for loc, (concr, _, _) in LOCALES.items():
            path = out / f"NlgSeed{concr}.gf"
            src = concrete_source(loc, concr, texts_by_locale[loc], kinds, beings,
                                  gf_ids, skips)
            path.write_text(src, encoding="utf-8")
            concretes.append(str(path))
        for stale in out.glob("NlgSeed*.gfo"):
            stale.unlink()
        cmd = [str(gf / "root/usr/bin/gf"), "--gfo", "--make",
               "--output-dir", str(out), *concretes]
        print(f"compiling {len(concretes)} concrete syntaxes (attempt {attempt + 1})...")
        proc = subprocess.run(cmd, capture_output=True, text=True, env=env)
        if proc.returncode == 0:
            break
        text = re.sub(r"\x1b\[[0-9;]*m", "", proc.stdout + "\n" + proc.stderr)
        current, added = None, []
        for line in text.splitlines():
            m = re.search(r"NlgSeed([A-Za-z]+)\.gf", line)
            if m and m.group(1) in concr_to_loc:
                current = concr_to_loc[m.group(1)]
            for pat in (r"Happened in linearization of (K_\w+)", r"\bIn (K_\w+):"):
                km = re.search(pat, line)
                if km and current:
                    kind = expr_to_kind.get(km.group(1))
                    if kind and (current, kind) not in skips:
                        skips.add((current, kind))
                        added.append((current, kind))
        if not added:
            print(text[-4000:])
            sys.exit("GF compilation failed")
        print("  GF smart-paradigm failures, skipping:", added)
    else:
        sys.exit("GF compilation did not converge")
    print("skipped (locale, kind) due to GF errors:", sorted(skips))

    import pgf
    gr = pgf.readPGF(str(out / "NlgSeed.pgf"))
    print("languages in pgf:", sorted(gr.languages))

    seed, diffs, report = {}, {}, []
    for loc, (concr, _, roles) in LOCALES.items():
        con = gr.languages["NlgSeed" + concr]
        texts = texts_by_locale[loc]
        locale_seed, locale_diffs = {}, {}
        stats = {r: [0, 0, 0, 0] for r in roles}
        for kind in kinds:
            if (loc, kind) in skips:
                continue
            name = clean_name(texts[kind + "_Name"])
            for fn, suffix in roles.items():
                val = con.linearize(pgf.readExpr(f"{fn} {gf_ids[kind]}"))
                val = " ".join((val or "").split())
                stored = texts.get(f"{kind}_Name_{suffix}")
                st = stats[fn]
                if not val or val == name:
                    continue
                st[0] += 1
                locale_seed.setdefault(kind, {})[suffix] = val
                if stored is None:
                    st[3] += 1
                elif stored.strip() == val:
                    st[1] += 1
                else:
                    st[2] += 1
                    locale_diffs.setdefault(kind, {})[suffix] = {
                        "stored": stored, "gf": val}
        seed[loc] = locale_seed
        diffs[loc] = locale_diffs
        for fn, suffix in roles.items():
            g, m, d, miss = stats[fn]
            report.append(f"{loc:7} {suffix:9} generated={g:3} match={m:3} "
                          f"diff={d:3} not_stored={miss:3}")
        frag = [f"<!-- GF seed forms for values-{loc} -->"]
        for kind in kinds:
            for suffix, val in locale_seed.get(kind, {}).items():
                frag.append(f'    <string name="{xml_escape(kind + "_Name_" + suffix)}">'
                            f'{xml_escape(val)}</string>')
        (out / f"seed-{loc}.xml").write_text("\n".join(frag) + "\n", encoding="utf-8")

    (out / "seed.json").write_text(json.dumps(seed, ensure_ascii=False, indent=1),
                                   encoding="utf-8")
    (out / "seed-diffs.json").write_text(json.dumps(diffs, ensure_ascii=False, indent=1),
                                         encoding="utf-8")
    (out / "seed-report.txt").write_text("\n".join(report) + "\n", encoding="utf-8")
    print("\n".join(report))
    total_diff = sum(len(v) for d in diffs.values() for v in d.values())
    print(f"kinds per locale: {len(kinds)}; generated forms: "
          f"{sum(len(v) for v in seed.values())}; diffs: {total_diff}")
    return seed, texts_by_locale


def android_escape(value):
    s = xml_escape(value)
    return re.sub(r"(?<!\\)'", r"\\'", s)


def insert_form(raw, texts, kind, key, escaped_value):
    """Insert or replace one <string> right after the kind's <Kind>_Name>."""
    if key in texts:
        return re.sub(r'<string name="%s">[^<]*</string>' % re.escape(key),
                      f'<string name="{key}">{escaped_value}</string>', raw, count=1)
    line = f'    <string name="{key}">{escaped_value}</string>\n'
    m = re.search(r'[ \t]*<string name="%s_Name">[^\n]*\n' % re.escape(kind), raw)
    if m:
        return raw[:m.end()] + line + raw[m.end():]
    return raw.replace("</resources>", line + "</resources>")


def apply_gaps(seed, texts_by_locale):
    """Insert seed values for missing stored-form gaps (never overwrites)."""
    total = 0
    for loc, (_, dirname, _) in LOCALES.items():
        texts = texts_by_locale[loc]
        changes = []
        for kind in sorted(seed.get(loc, {})):
            if kind in TITLE_SKIP or kind in nlg_forms.INDEF_PROPER \
                    or kind in nlg_forms.INDEF_PLURAL or kind in nlg_forms.INVARIABLE:
                continue
            name = clean_name(texts.get(kind + "_Name"))
            if not name or re.search(r"\s", name):
                continue   # single-word forms only: phrases need human review
            for suffix, val in sorted(seed[loc][kind].items()):
                if not nlg_keys.stores_role(loc, suffix):
                    continue
                if loc == "it" and suffix == "Indef" and kind in nlg_forms.INDEF_IT_SKIP:
                    continue
                key = f"{kind}_Name_{suffix}"
                have = texts.get(key)
                if have is not None and have.strip() != name.strip():
                    continue
                if val.strip() == name.strip():
                    continue
                changes.append((kind, key, val))
        if not changes:
            continue
        path = RES / dirname / "strings_all.xml"
        raw = path.read_text(encoding="utf-8")
        for kind, key, val in changes:
            raw = insert_form(raw, texts, kind, key, android_escape(val))
            texts[key] = val
        ET.fromstring(raw)
        path.write_text(raw, encoding="utf-8")
        print(f"{loc:7} filled {len(changes)} stored forms")
        total += len(changes)
    print(f"stored-form gaps filled: {total}")
    return total


def fill_variant_genders():
    """Copy missing es-rMX gender tokens from es (same Spanish grammar)."""
    mx_dir, es_dir = RES / "values-es-rMX", RES / "values-es"
    if not (mx_dir / "strings_all.xml").exists():
        return 0
    mx = strings("values-es-rMX")
    es = strings("values-es")
    path = mx_dir / "strings_all.xml"
    raw = path.read_text(encoding="utf-8")
    added = []
    for key, token in sorted(es.items()):
        if not key.endswith("_Gender") or not token.strip():
            continue
        kind = key[:-len("_Gender")]
        if kind + "_Name" not in mx or key in mx:
            continue
        raw = insert_form(raw, mx, kind, key, android_escape(token.strip()))
        mx[key] = token
        added.append(key)
    if not added:
        return 0
    ET.fromstring(raw)
    path.write_text(raw, encoding="utf-8")
    print(f"es-rMX filled {len(added)} gender tokens: {added}")
    return len(added)


def main():
    args = parse_args()
    ensure_pgf_env(args)
    seed, texts_by_locale = compile_and_linearize(args)
    if args.apply:
        apply_gaps(seed, texts_by_locale)
        fill_variant_genders()


if __name__ == "__main__":
    main()
