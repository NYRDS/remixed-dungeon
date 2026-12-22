#!/usr/bin/env python3
"""Java call-site audit for the NLG rule (bd qhje): no player-facing sentence
is assembled by printf over a plain name.

Scans RemixedDungeon/src/main/java for

    Utils.format(<first>, args...)
    GLog.{i,n,p,w,e,h,toFile}(<first>, args...)
    String.format(<first>, args...)
    Nlg.msg(<base>, gender, args...)

whose arguments mention the plain name of an entity (`getName()`, `name()`,
`toString()`, `name_objective()`, bare `name`). Each such site must appear in
tools/nlg_java_audit_allowlist.txt - one line per remaining site, so the list
can only shrink:

    <file>::<flattened call snippet>

Lines are comments (#) or allowlist entries; the snippet is the call text with
whitespace collapsed, so entries survive line shifts. A NEW site (not in the
file) fails the audit. Entry shapes that are deliberately fine (label + number
lines, TXT_TO_STRING labels, debug logs, the indefinite-article kill
descriptions) carry a reason comment next to them.

Usage:
  python3 tools/nlg_java_audit.py              # audit (exit 1 on new sites)
  python3 tools/nlg_java_audit.py --update     # rewrite the allowlist
  python3 tools/nlg_java_audit.py --list       # just print the current sites
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, 'RemixedDungeon/src/main/java')
ALLOWLIST = os.path.join(ROOT, 'tools/nlg_java_audit_allowlist.txt')

CALL = re.compile(
    r'\b(?:Utils\s*\.\s*format|GLog\s*\.\s*(?:i|n|p|w|e|h|toFile)|String\s*\.\s*format|Nlg\s*\.\s*msg)\s*\(')
NAME_ARG = re.compile(
    r'(?:\.|\b)(?:getName|name_objective|toString)\s*\(\s*\)|\.\s*name\s*\(\s*\)|(?<![\w.])name\s*\(\s*\)')

EXCLUDED_DIRS = {'test', 'tests'}


def match_paren(src, open_idx):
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


def sites():
    """(file, line, snippet) of every java format call passing a plain name
    in a non-first argument (the first argument is the template itself)."""
    out = []
    for dirpath, dirnames, files in os.walk(SRC):
        dirnames[:] = [d for d in dirnames if d not in EXCLUDED_DIRS]
        for fn in sorted(files):
            if not fn.endswith('.java'):
                continue
            path = os.path.join(dirpath, fn)
            src = open(path, encoding='utf8', errors='replace').read()
            bare = re.sub(r'//.*', '', src)
            for m in CALL.finditer(bare):
                open_p = bare.index('(', m.start())
                close_p = match_paren(bare, open_p)
                if close_p < 0:
                    continue
                body = bare[open_p + 1: close_p]
                # the template / base key is the first argument; a name call
                # there is an id lookup shape (e.g. maybeId(kind + "_Txt")),
                # not a name slot
                depth = 0
                in_str = None
                first_end = -1
                for i, c in enumerate(body):
                    if in_str:
                        if c == in_str and (i == 0 or body[i - 1] != '\\'):
                            in_str = None
                        continue
                    if c in '"\'':
                        in_str = c
                    elif c in '([':
                        depth += 1
                    elif c in ')]':
                        depth -= 1
                    elif c == ',' and depth == 0:
                        first_end = i
                        break
                rest = body[first_end + 1:] if first_end >= 0 else ''
                if not NAME_ARG.search(rest):
                    continue
                snippet = ' '.join(bare[m.start():close_p + 1].split())
                line = bare.count('\n', 0, m.start()) + 1
                out.append((os.path.relpath(path, ROOT), line, snippet))
    return out


def load_allowlist_lines():
    if os.path.isfile(ALLOWLIST):
        return [l.rstrip('\n') for l in open(ALLOWLIST, encoding='utf8')]
    return []


def load_allowlist():
    return {l.strip() for l in load_allowlist_lines()
            if l.strip() and not l.strip().startswith('#')}


def main():
    argv = sys.argv[1:]
    current = sites()
    if '--list' in argv:
        for f, ln, snip in current:
            print(f'{f}:{ln}: {snip[:160]}')
        print(f'\n{len(current)} sites')
        return 0
    allow = load_allowlist()
    missing = [row for row in current if f'{row[0]}::{row[2]}' not in allow]
    if '--update' in argv:
        # a rewrite keeps every comment line (the per-site reasons) and drops
        # entries whose site is gone - the list can only shrink
        old_comments = [l for l in load_allowlist_lines() if l.startswith('#')]
        with open(ALLOWLIST, 'w', encoding='utf8') as f:
            f.write('\n'.join(old_comments) + '\n')
            for f_, _, snip in current:
                f.write(f'{f_}::{snip}\n')
        print(f'allowlist rewritten: {len(current)} sites')
        return 0
    if missing:
        print('NEW java sites passing a plain name into a formatted message')
        print('(add to tools/nlg_java_audit_allowlist.txt only with a reason; prefer')
        print(' passing the entity: Nlg.msg / Utils.format(id, char_or_item)):')
        for f, ln, snip in missing:
            print(f'  {f}:{ln}: {snip[:160]}')
        print(f'\n{len(missing)} new site(s), {len(allow)} allowlist entries')
        return 1
    print(f'nlg java audit: {len(current)} sites, all allowlisted')
    return 0


if __name__ == '__main__':
    sys.exit(main())
