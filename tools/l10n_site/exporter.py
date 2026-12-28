#!/usr/bin/env python3
"""The site -> git exporter (bd 3w6j.7).

Pulls the accepted state from the site (/api/export_state), regenerates each
changed values-XX/strings_all.xml with an expat-span writer that leaves every
untouched entry byte-identical, runs the export-tier gates in a worktree and,
on green, commits `l10n(site): <lang> +N ~M` with a Site-Export trailer and
pushes. On a red batch gate, bisects to the offending variant, demotes it on
the site (--auto-demote), and exports the rest - one bad variant never holds
a locale hostage.

The staged switch (docs/l10n-site-design.md, Living with git): the exporter
runs DRY (the default) for a week - it prints exactly the commit it would
make - then goes live, and only then do the l10n loops stop committing
strings directly.

Usage (on a host with the repo checkout and push rights):
    python3 exporter.py --repo . --site https://l10n.nyrds.net --token T --push
    python3 exporter.py ... --langs ru,de            (dry: prints the would-be commit)
"""

import argparse
import json
import os
import re
import subprocess
import sys
import time
import urllib.parse
import urllib.request
import xml.parsers.expat

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import nlg_keys  # noqa: E402


def _kind_of(key):
    """The <Kind> of a <Kind>_Gender / <Kind>_Name_<Role> id, '' otherwise."""
    m = nlg_keys.STORED_FORM.match(key)
    return m.group("kind") if m else key[:-len("_Gender")]

RES = "RemixedDungeon/src/main/res"
ENTRY_RE = re.compile(
    r'^(?P<indent>[ \t]*)<string name="(?P<name>[^"]+)">(?P<body>.*)</string>[ \t]*$')


def log(*a):
    print(*a, file=sys.stderr, flush=True)


def site_get(base, path, params, token=None):
    qs = dict(params or {})
    if token:
        qs["token"] = token
    url = base.rstrip("/") + path + "?" + urllib.parse.urlencode(qs)
    req = urllib.request.Request(url, headers={"Accept": "application/json"})
    with urllib.request.urlopen(req, timeout=120) as r:
        return json.loads(r.read().decode("utf-8"))


# ---------------------------------------------------------------- xml splice
def parse_spans(xml_bytes):
    """{name: (start_byte, end_byte_exclusive)} of every <string> entry, via
    expat - the beta backfill lesson: self-closing/multi-line entries break
    regex parsing."""
    spans = {}
    state = {"start": None, "name": None}

    def s_start(name, attrs):
        if name == "string":
            state["name"] = attrs.get("name")
            state["start"] = p.CurrentByteIndex

    def s_end(name):
        if name == "string" and state["name"] is not None:
            # expat's EndElementHandler index is unreliable for a
            # self-closing <string name="X"/> (no </string> exists); find
            # the real end from the raw bytes instead.
            s = state["start"]
            gt = xml_bytes.find(b">", s)
            if gt < 0:
                gt = len(xml_bytes) - 1
            if xml_bytes[s:gt + 1].rstrip().endswith(b"/>"):
                end = gt + 1
            else:
                close = xml_bytes.find(b"</string>", gt)
                end = (close + len(b"</string>")) if close >= 0 else gt + 1
            spans[state["name"]] = (s, min(end, len(xml_bytes)))
            state["name"] = None

    p = xml.parsers.expat.ParserCreate()
    p.StartElementHandler = s_start
    p.EndElementHandler = s_end
    p.Parse(xml_bytes, True)
    return spans


def parse_entries(xml_bytes):
    """{name: text} with multi-line entries handled (expat, like the site's
    importer; the line regex only ever saw single-line entries)."""
    out = {}
    state = {"name": None, "parts": []}

    def s_start(name, attrs):
        if name == "string":
            state["name"] = attrs.get("name")
            state["parts"] = []

    def s_end(name):
        if name == "string" and state["name"] is not None:
            out[state["name"]] = "".join(state["parts"])
            state["name"] = None

    def s_data(data):
        if state["name"] is not None:
            state["parts"].append(data)

    p = xml.parsers.expat.ParserCreate()
    p.StartElementHandler = s_start
    p.EndElementHandler = s_end
    p.CharacterDataHandler = s_data
    p.Parse(xml_bytes, True)
    return out


def entry_text(name, body, indent="    "):
    body = body.replace("&", "&amp;").replace("<", "&lt;")
    return f'{indent}<string name="{name}">{body}</string>'


def xml_unescape(body):
    return body.replace("&lt;", "<").replace("&quot;", '"').replace("&amp;", "&")


def splice(xml_bytes, changes):
    """Apply {name: new_text | None(remove)} to the xml; every untouched
    entry stays byte-identical. New keys go in sorted position with the
    file's own indent. Expat spans are BYTE offsets, so all splicing is done
    on bytes; decoding a multi-byte file and slicing it by byte offsets
    corrupts every entry after the first non-ASCII character."""
    spans = parse_spans(xml_bytes)
    data = xml_bytes
    ops = []
    for name, body in changes.items():
        if name in spans:
            ops.append((spans[name], name, body))
    ops.sort(key=lambda o: o[0][0], reverse=True)
    for (s, e), name, body in ops:
        if body is None:
            ls = data.rfind(b"\n", 0, s)
            data = data[:ls] + data[e:]
        else:
            # data[:s] keeps the line's original indent byte-identical
            data = (data[:s] + entry_text(name, body, "").encode("utf-8")
                    + data[e:])
    inserts = sorted((n, b) for n, b in changes.items()
                     if b is not None and n not in spans)
    if inserts:
        text = data.decode("utf-8")
        lines = text.split("\n")
        line_of = {}
        indent = "    "
        for i, ln in enumerate(lines):
            m = ENTRY_RE.match(ln)
            if m:
                line_of.setdefault(m.group("name"), i)
                indent = m.group("indent")
        names_sorted = sorted(spans, key=lambda n: spans[n][0])
        all_names = sorted(set(names_sorted) | {n for n, _ in inserts})
        for n, b in inserts:
            idx = all_names.index(n)
            after = all_names[idx + 1] if idx + 1 < len(all_names) else None
            if after and after in line_of:
                at = line_of[after]
            elif names_sorted and names_sorted[-1] in line_of:
                at = line_of[names_sorted[-1]] + 1
            else:
                at = max(len(lines) - 1, 0)
            lines.insert(at, entry_text(n, b, indent))
            # re-index after every insert (positions shift)
            line_of = {}
            for i, ln in enumerate(lines):
                m = ENTRY_RE.match(ln)
                if m:
                    line_of.setdefault(m.group("name"), i)
        data = "\n".join(lines).encode("utf-8")
    return data


# ---------------------------------------------------------------- gates
GATES = [
    ("validate_translations", [sys.executable, "tools/validate_translations.py", "."]),
    ("nlg_migrate_check", [sys.executable, "tools/nlg_migrate_templates.py", ".", "--check"]),
    ("nlg_forms_check", [sys.executable, "tools/nlg_forms.py", "--check", "."]),
]


def shutil_which(x):
    for d in os.environ.get("PATH", "").split(os.pathsep):
        p = os.path.join(d, x)
        if os.path.isfile(p) and os.access(p, os.X_OK):
            return p
    return None


def run_gates(worktree, with_java=True):
    results = []
    for name, cmd in GATES:
        log(f"gate {name}...")
        r = subprocess.run(cmd, cwd=worktree, capture_output=True, text=True)
        results.append((name, r.returncode, (r.stdout + r.stderr)[-4000:]))
    if with_java and shutil_which("java") and shutil_which("javac"):
        cls = os.path.join(worktree, ".l10n_smoke_cls")
        r1 = subprocess.run(["javac", "-d", cls, "tools/l10n_smoke/L10nSmoke.java"],
                            cwd=worktree, capture_output=True, text=True)
        if r1.returncode == 0:
            r2 = subprocess.run(["java", "-cp", cls, "L10nSmoke", RES],
                                cwd=worktree, capture_output=True, text=True)
            results.append(("L10nSmoke", r2.returncode, (r2.stdout + r2.stderr)[-4000:]))
    return results


def failing_keys(gate_out):
    """Key names the batch gates name, for the bisect/demote loop."""
    keys = set()
    for m in re.finditer(r"'([A-Za-z0-9_.]{3,80})'", gate_out):
        keys.add(m.group(1))
    for m in re.finditer(r'<string name="([^"]+)"', gate_out):
        keys.add(m.group(1))
    return keys


# ---------------------------------------------------------------- main
def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--repo", default=".")
    ap.add_argument("--site", default="https://l10n.nyrds.net")
    ap.add_argument("--token", required=True, help="a maintainer identity token")
    ap.add_argument("--langs", default="", help="comma list; default all")
    ap.add_argument("--push", action="store_true",
                    help="commit and push (the default is a dry run)")
    ap.add_argument("--auto-demote", action="store_true",
                    help="on red gates: demote the named variants and export the rest")
    ap.add_argument("--no-java", action="store_true")
    args = ap.parse_args()
    dry = not args.push

    state = site_get(args.site, "/api/export_state", {"langs": args.langs}, args.token)
    export = state["export"]
    omit_state = state.get("omit", {})

    repo = os.path.abspath(args.repo)
    git = ["git", "-C", repo]

    def sh(*cmd, cwd=None):
        r = subprocess.run(git + list(cmd), capture_output=True, text=True, cwd=cwd)
        if r.returncode != 0:
            raise RuntimeError(f"git {cmd}: {r.stderr[-500:]}")
        return r.stdout.strip()

    sh("pull", "--rebase")
    base = sh("rev-parse", "HEAD")
    worktree = os.path.join(repo, f".export-work-{int(time.time())}")
    sh("worktree", "add", "--detach", worktree, base)
    held = []
    staged = []
    try:
        for lang, accepted in sorted(export.items()):
            rel = f"{RES}/values/strings_all.xml" if lang == "en" else \
                  f"{RES}/values-{lang}/strings_all.xml"
            path = os.path.join(worktree, rel)
            if not os.path.exists(path):
                log(f"{lang}: no {rel} in git, skip")
                continue
            with open(path, "rb") as f:
                current = f.read()
            git_state = parse_entries(current)
            changed = {k: v for k, v in accepted.items() if git_state.get(k) != v}
            # bd x2qj: a unit the language does not use (a gender token in a
            # genderless locale, a stored form that copies the nominative or
            # that its roles never read) was pruned from git - an accepted
            # variant left in the database must not write it back
            redundant = {k for k, v in changed.items()
                         if nlg_keys.redundant_nlg(
                             lang, k, v, accepted.get(_kind_of(k) + "_Name"))}
            if redundant:
                changed = {k: v for k, v in changed.items() if k not in redundant}
                log(f"{lang}: {len(redundant)} unused NLG units not exported")
            # D6: keys with no accepted variant are omitted from git instead
            # of being exported as empty <string> entries (an empty value is
            # valid on Android and suppresses the EN fallback).
            omit_keys = [k for k in (omit_state.get(lang) or [])
                         if lang != "en" and k in git_state]
            if not changed and not omit_keys:
                log(f"{lang}: in sync ({len(accepted)} strings)")
                continue
            plus = sum(1 for k in changed if k not in git_state)
            log(f"{lang}: +{plus} ~{len(changed) - plus} -{len(omit_keys)} changed")

            def changes_xml(keys_changed, keys_omit):
                # splice/entry_text escapes XML once; pass the decoded text
                # (the old double escape produced &amp;amp; in git).
                ch = dict(keys_changed)
                for k in keys_omit:
                    ch[k] = None
                return splice(current, ch)

            new_xml = changes_xml(changed, omit_keys)
            with open(path, "wb") as f:
                f.write(new_xml)

            # an overridden <Kind>_Gender re-inflects the name: the stored
            # forms of that kind were built for the old gender
            regendered = sorted(k[:-len("_Gender")] for k, v in changed.items()
                                if k.endswith("_Gender"))
            if regendered and not dry:
                r = subprocess.run(
                    [sys.executable, "tools/nlg_forms.py", "--refresh-forms",
                     ",".join(regendered)], cwd=worktree, capture_output=True, text=True)
                log(f"{lang}: forms re-inflected for {', '.join(regendered)}"
                    + ("" if r.returncode == 0 else f" (refresh exit {r.returncode})"))

            if dry:
                d = subprocess.run(git + ["-C", worktree, "diff", "--stat"],
                                   capture_output=True, text=True)
                log(f"{lang} would change:\n{d.stdout}")
                with open(path, "wb") as f:
                    f.write(current)
                continue

            gates = run_gates(worktree, with_java=not args.no_java)
            red = [g for g in gates if g[1] != 0]
            if red:
                for name, code, out in red:
                    log(f"GATE RED {name} ({lang}): {out[-800:]}")
                bad = set()
                for name, code, out in red:
                    bad |= failing_keys(out)
                bad = {k for k in bad if k in changed}
                if bad and args.auto_demote:
                    for k in bad:
                        u = site_get(args.site, "/api/unit", {"key": k, "lang": lang},
                                     args.token)
                        h = (u.get("accepted") or {}).get("hash")
                        if h:
                            site_get(args.site, "/api/moderate",
                                     {"action": "reject", "key": k, "lang": lang,
                                      "variant": h, "reason": "export gate failure",
                                      "request_id": f"exp-{int(time.time())}-{k}"},
                                     args.token)
                            log(f"demoted {lang}/{k}")
                    with open(path, "wb") as f:
                        f.write(current)
                    changed = {k: v for k, v in changed.items() if k not in bad}
                    new_xml = changes_xml(changed, omit_keys)
                    with open(path, "wb") as f:
                        f.write(new_xml)
                    gates = run_gates(worktree, with_java=not args.no_java)
                    red = [g for g in gates if g[1] != 0]
                    if red:
                        log(f"{lang}: still red after demote - held back")
                        with open(path, "wb") as f:
                            f.write(current)
                        held.append(lang)
                        continue
                else:
                    with open(path, "wb") as f:
                        f.write(current)
                    log(f"{lang}: held back (gates red; re-run with --auto-demote)")
                    held.append(lang)
                    continue
            n_plus = sum(1 for k in changed if k not in git_state)
            green = ", ".join(n for n, c, o in gates if c == 0) or "none"
            staged.append({"lang": lang, "rel": rel, "plus": n_plus,
                           "changed": len(changed), "omitted": len(omit_keys),
                           "green": green})
            log(f"{lang}: prepared +{n_plus} ~{len(changed) - n_plus} "
                f"-{len(omit_keys)} (gates: {green})")

        if dry:
            log("dry run complete - nothing committed, nothing pushed")
            return 0
        if not staged:
            log("all locales in sync - nothing to export")
            if held:
                log(f"HELD BACK (gates red): {', '.join(held)}")
                return 1
            return 0
        rels = [s["rel"] for s in staged]
        subprocess.run(git + ["-C", worktree, "add", *rels],
                       capture_output=True, text=True, check=True)
        total_plus = sum(s["plus"] for s in staged)
        total_changed = sum(s["changed"] for s in staged)
        total_omitted = sum(s["omitted"] for s in staged)
        green = ", ".join(sorted({s["green"] for s in staged if s["green"]})) or "none"
        langs_s = ", ".join(s["lang"] for s in staged)
        msg = (f"l10n(site): export {len(staged)} locale(s) ({langs_s}) "
               f"+{total_plus} ~{total_changed} -{total_omitted}\n\n"
               f"Accepted state of the l10n site exported atomically (one "
               f"commit for every locale so any snapshot is consistent).\n"
               f"Export gates green: {green}.\n"
               f"Site-Export: {int(time.time())}\n")
        subprocess.run(
            git + ["-c", "user.name=l10n-site", "-c", "user.email=l10n@nyrds.net",
                   "-C", worktree, "commit", "-m", msg],
            capture_output=True, text=True, check=True)
        log(f"committed export of {len(staged)} locales: +{total_plus} "
            f"~{total_changed} -{total_omitted}")
        # one worktree commit -> cherry-pick onto the checked-out branch and push
        wcommits = sh("-C", worktree, "rev-list", "--reverse", f"{base}..HEAD")
        for c in wcommits.split():
            subprocess.run(git + ["cherry-pick", c], capture_output=True, text=True)
        if wcommits:
            sh("push")
            log(f"pushed {len(wcommits.split())} export commit(s)")
        if held:
            log(f"HELD BACK (gates red): {', '.join(held)}")
            return 1
        return 0
    finally:
        subprocess.run(git + ["worktree", "remove", "--force", worktree],
                       capture_output=True, text=True)


if __name__ == "__main__":
    sys.exit(main())
