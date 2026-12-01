#!/usr/bin/env python3
"""Lint lua call sites that format translated strings with raw string.format.

Background (beta.23 crash, 2026-12-01): translated strings carry positional
printf specs (%1$d, %2$s — required by Android/aapt for multi-substitution
resources). Java's String.format handles %n$ natively, but LuaJ's format does
NOT — a raw `textById(...):format(x, y)` on a positional string dies with
"invalid option '%$' to 'format'". Lua side must go through RPD.format
(commonClasses.lua — rewrites %n$ and strips quote artifacts) or
RPD.JavaUtils:format (java-side).

Rules:
  E1  `RPD.textById(...):format(...)` / `textById(...):format(...)` /
      `StringsManager:maybeId(...):format(...)` — raw format on a text lookup.
  E2  `string.format(RPD.textById(...), ...)` — same via string.format.
  W1  `:format(...)` where the receiver is a bare identifier (variable) —
      manual review: make sure the variable can never hold translated text.

Literals like ("%02d"):format(x) are fine (the code owns the format).

Usage:
  python3 tools/lint_lua_format.py [root ...]        # default: scripts/
  python3 tools/lint_lua_format.py --report-positionals [res_dir scripts_dir]

Exit 1 on any E-rule hit.
"""
import re
import sys
import glob
import os

TEXT_LOOKUP = re.compile(r'(?:RPD\.)?textById\s*\(|StringsManager\s*:\s*maybeId\s*\(|(?:RPD\.)?maybeId\s*\(')


def match_paren(src, open_idx):
    """Index of the paren closing src[open_idx]=='('."""
    depth = 0
    for i in range(open_idx, len(src)):
        c = src[i]
        if c == '(':
            depth += 1
        elif c == ')':
            depth -= 1
            if depth == 0:
                return i
    return -1


def line_of(src, idx):
    return src.count('\n', 0, idx) + 1


def lint_file(path):
    errors, warnings = [], []
    src = open(path, encoding='utf8', errors='replace').read()

    # E1: text lookup result directly formatted
    for m in TEXT_LOOKUP.finditer(src):
        open_p = src.index('(', m.start())
        close_p = match_paren(src, open_p)
        if close_p < 0:
            continue
        tail = re.match(r'\s*[:.]?\s*format\s*\(', src[close_p + 1: close_p + 30])
        if tail:
            errors.append((line_of(src, close_p + 1), path,
                           'E1 raw format on a text lookup result (use RPD.format / JavaUtils:format): '
                           + src[m.start():close_p + 1][:80]))

    # E2: string.format(RPD.textById(...), ...)
    for m in re.finditer(r'string\s*\.\s*format\s*\(', src):
        open_p = src.index('(', m.start())
        first_arg = re.match(r'\s*(?:RPD\.)?textById\s*\(|\s*(?:RPD\.)?maybeId\s*\(|\s*StringsManager\s*:\s*maybeId\s*\(',
                             src[open_p + 1: open_p + 60])
        if first_arg:
            errors.append((line_of(src, m.start()), path,
                           'E2 string.format over a text lookup result (use RPD.format): '
                           + src[m.start():m.start() + 60]))

    # W1: :format( on a non-literal receiver
    for m in re.finditer(r':\s*format\s*\(', src):
        i = m.start()
        j = i - 1
        while j >= 0 and (src[j].isalnum() or src[j] in '_.$%"\']'):
            j -= 1
        receiver = src[j + 1:i]
        receiver = receiver[:-1] if receiver.endswith('.') else receiver
        core = receiver.lstrip('.')
        if not core:
            continue
        if core.startswith('"') or core.startswith("'"):
            continue                      # literal format owned by this code
        if core.endswith(')'):
            continue                      # call result; E1 covers text lookups
        if core in ('RPD.JavaUtils', 'JavaUtils'):
            continue                      # java String.format: %n$-safe by definition
        warnings.append((line_of(src, i), path, 'W1 format on variable receiver: ' + receiver[:60]))

    return errors, warnings


def lint_roots(roots):
    all_errors, all_warnings = [], []
    for root in roots:
        files = sorted(glob.glob(os.path.join(root, '**', '*.lua'), recursive=True))
        for f in files:
            e, w = lint_file(f)
            all_errors += e
            all_warnings += w
    return all_errors, all_warnings


def report_positionals(res_dir, scripts_dir):
    """Info report: which string ids carry %n$ specs and where scripts/ references them."""
    import collections
    pos = re.compile(r'%\d+\$')
    entry = re.compile(r'<string name="([^"]+)"[^>]*>(.*?)</string>', re.S)
    ids = collections.defaultdict(set)
    for f in glob.glob(os.path.join(res_dir, 'values*', 'strings_all.xml')):
        locale = os.path.basename(os.path.dirname(f))
        for m in entry.finditer(open(f, encoding='utf8', errors='replace').read()):
            if pos.search(m.group(2)):
                ids[m.group(1)].add(locale)
    print(f"positional-spec string ids: {len(ids)} across locales")
    for i in sorted(ids):
        refs = []
        for f in glob.glob(os.path.join(scripts_dir, '**', '*.lua'), recursive=True):
            src = open(f, encoding='utf8', errors='replace').read()
            if f'"{i}"' in src:
                refs.append(os.path.relpath(f, scripts_dir))
        tag = ' <-- referenced in scripts/' if refs else ''
        print(f"  {i} [{len(ids[i])} locales]{tag}")
        for r in refs:
            print(f"      {r}")


def main():
    args = sys.argv[1:]
    if args and args[0] == '--report-positionals':
        res_dir = args[1] if len(args) > 1 else 'RemixedDungeon/src/main/res'
        scripts_dir = args[2] if len(args) > 2 else 'scripts'
        report_positionals(res_dir, scripts_dir)
        return 0
    roots = args if args else ['scripts']
    errors, warnings = lint_roots(roots)
    for ln, f, msg in errors:
        print(f"ERROR {f}:{ln}: {msg}")
    for ln, f, msg in warnings:
        print(f"warn  {f}:{ln}: {msg}")
    print(f"\n{len(errors)} errors, {len(warnings)} warnings (scan: {', '.join(roots)})")
    return 1 if errors else 0


if __name__ == '__main__':
    sys.exit(main())
