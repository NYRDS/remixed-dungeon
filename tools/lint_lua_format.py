#!/usr/bin/env python3
"""Lint lua call sites that format translated strings with raw string.format.

Background (beta.23 crash, 2026-12-01): translated strings carry positional
printf specs (%1$d, %2$s — required by Android/aapt for multi-substitution
resources). Java's String.format handles %n$ natively, but LuaJ's format does
NOT — a raw `textById(...):format(x, y)` on a positional string dies with
"invalid option '%$' to 'format'". Lua side must go through RPD.format
(commonClasses.lua — rewrites %n$ and strips quote artifacts) or
RPD.JavaUtils:format (java-side).

Rules (lua call sites):
  E7  `luajava.createProxy(...)` — unavailable on every platform (no
      java.lang.reflect.Proxy under TeaVM); use luajava.newInstance on an
      @LuaInterface bridge class (LuaWndBagListener takes the closure).
  E1  `RPD.textById(...):format(...)` / `textById(...):format(...)` /
      `StringsManager:maybeId(...):format(...)` — raw format on a text lookup.
  E2  `string.format(RPD.textById(...), ...)` — same via string.format.
  E8  sentence assembly in lua: `string.format` / `:format` whose format
      argument is a variable holding an RPD.format / textById / maybeId /
      JavaUtils:format result, and `..` concatenation where an operand is a
      `:name()` / `:getName()` / `.name` call and another operand is
      sentence text (a literal with a space and a letter). "\n" paragraph
      joins, id construction, label + number shapes stay allowed.
  E9  `RPD.format` / `RPD.glog*` / `:say` / `:yell` given a `:name()` /
      `:getName()` / `.name` / `:toString()` argument while the message id is
      a slot template ({n}) — the entity itself is the argument (the slot
      resolves the grammatical role), never the plain name.
  E6  java FQN string literal matching no class in any source set — the
      wrong-package disease (12-19 QA: wndSettings.lua bound com.nyrds
      WndPlayerId/WndTranslationLoad while the classes live in com.watabou;
      headless/desktop classForName swallows the CNFE into an Object.class
      fallback and the failure surfaces later as an unrelated coercion
      error). BuildConfig/R are allow-listed (flavor-generated).
  W1  `:format(...)` where the receiver is a bare identifier (variable) —
      manual review: make sure the variable can never hold translated text.

Rules (string resources — the plain run also scans values*/strings_all.xml):
  E3  invalid printf spec — a bare %1 marker with no $ and no conversion
      (the mangled-translation shape, beta.25 crash 2026-12-04: fr BishopQuest
      "%1 sur %2" reached LuaJ as width-1 + junk -> "invalid option '% '")
      in a string id that scripts/ references — that id is formatted with
      args on some path, so the spec WILL be parsed.
  E4  same invalid spec in an id whose values/ (en) variant carries proper
      %n$ positional specs — the en variant proves the string is formatted
      with args on java paths (GLog.i / Utils.format), and uiLanguage()
      defaults to the SYSTEM locale, so vi/ar/he/nl players hit these
      strings from first boot: GLog's format guard drops the args and
      fallbackFormat appends "[a, b]" — garbled combat log for every
      missed hit / defeat / death screen (2026-12-14 QA round, 51 pairs).
  E5  "space-flag masquerader": %<digits><space><conv> with no $ ("%1 dari"
      family — "%1 dari" parses as VALID printf (index 1, space flag, d
      conversion) and silently eats the " d", garbling the word; "%1 sta"
      with a String arg even throws FormatFlagsConversionMismatchException
      on java). Found 12-14 in values-in/ms BishopQuest_5_1 ("%1 dari %2
      diusir" -> " 1 ari  2 iusir") and values-it Mob_StaHeroPartyStatus.
      Flagged when the en variant formats at all (positional or plain %s).
  W2  invalid spec in an id with no positional en variant AND no script
      reference — display-only today (java text views render raw), fix on
      touch (e.g. tr "%25" Turkish percent style).

Literals like ("%02d"):format(x) are fine (the code owns the format).

Usage:
  python3 tools/lint_lua_format.py [root ...]        # default: scripts/ + res
  python3 tools/lint_lua_format.py --lua-only [root ...]   # skip the res scan
  python3 tools/lint_lua_format.py --report-positionals [res_dir scripts_dir]

Exit 1 on any E-rule hit.
"""
import re
import sys
import glob
import os

TEXT_LOOKUP = re.compile(r'(?:RPD\.)?textById\s*\(|StringsManager\s*:\s*maybeId\s*\(|(?:RPD\.)?maybeId\s*\(')

# E6: java FQN string literals - broad shape (the wrong-package disease hits
# through `local W = "com.x.Y"` indirection as well as direct bindClass, so
# every FQN-shaped literal is checked, not just call-site arguments)
JAVA_FQN = re.compile(r'"((?:com|org)\.[A-Za-z0-9_$]+(?:\.[A-Za-z0-9_$]+)+)"')
CREATE_PROXY = re.compile(r'\bluajava\s*\.\s*createProxy\b')
GENERATED_OK = re.compile(r'(?:^|\.)(?:BuildConfig|R)$')

CLASS_INDEX_EXCLUDE = {'build', '.git', '.gradle', '.idea', 'node_modules', '.opencode', '.zcode', 'wiki-data'}
_class_index = None
_repo_root = None


def java_class_index(repo_root):
    """fqn -> .java file path, dotted-inner-class form pointing at the base
    file; indexed once per run."""
    global _class_index, _repo_root
    if _class_index is not None and _repo_root == repo_root:
        return _class_index
    names = {}
    for dirpath, dirnames, files in os.walk(repo_root):
        dirnames[:] = [d for d in dirnames if d not in CLASS_INDEX_EXCLUDE]
        for f in files:
            if f.endswith('.java'):
                parts = os.path.relpath(os.path.join(dirpath, f[:-5]), repo_root).split(os.sep)
                if 'java' not in parts:
                    continue                  # not under a java source root
                fqn = '.'.join(parts[parts.index('java') + 1:])
                names[fqn] = os.path.join(dirpath, f)
                if '$' in fqn:
                    names[fqn.replace('$', '.')] = os.path.join(dirpath, f)
    _class_index, _repo_root = names, repo_root
    return names


REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

_inner_class_cache = {}


def inner_class_exists(fqn):
    """Is com.x.Outer$Inner declared inside Outer.java? Only reachable by
    scanning the base file's content (inner classes share their file)."""
    base, inner = fqn.rsplit('$', 1)
    base_path = java_class_index(REPO_ROOT).get(base)
    if base_path is None:
        return False
    cached = _inner_class_cache.get(base_path)
    if cached is None:
        try:
            cached = open(base_path, encoding='utf8', errors='replace').read()
        except OSError:
            cached = ''
        _inner_class_cache[base_path] = cached
    return re.search(r'\b(?:class|enum|interface|record)\s+(?:[A-Za-z0-9_$]+\s+)*' + re.escape(inner) + r'\b',
                     cached) is not None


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


# ---- E8/E9: sentence assembly in lua (bd qhje) ----

NAME_CALL = re.compile(r'(?::\s*(?:get_?[Nn]ame|name|toString)\s*\(\s*\)|(?<!\.)\.\s*name\b(?!\s*[_.\w]))')
# a sentence-ish literal: a space and a run of two or more letters (prose,
# not an id/label token like "x " or a bare identifier)
PROSE_LITERAL = re.compile(r'"[^"\\\n]*\s[A-Za-zÀ-ÿа-яА-ЯёЁ]{2,}[^"\\\n]*"')
SLOT_TEMPLATE = re.compile(r'\{\d+(?::[^}]+)?\}')

# debug / example scaffolding is out of scope for the sentence rules
DEBUG_FILE = re.compile(r'(?:^|/)(?:Test[A-Za-z0-9_]*|.*Example[A-Za-z0-9_]*|.*Probe[A-Za-z0-9_]*)\.lua$|(?:^|/)test/')

_slot_ids_cache = None


def slot_template_ids(res_dir):
    """id -> set of slot positions that carry a grammatical role ({n:role}).
    A bare {n} slot takes already-formed text, so a plain name is fine there;
    only a role slot demands the entity (it resolves the grammatical form)."""
    global _slot_ids_cache
    if _slot_ids_cache is not None:
        return _slot_ids_cache
    ids = {}
    entry = re.compile(r'<string name="([^"]+)"[^>]*>(.*?)</string>', re.S)
    slot = re.compile(r'\{(\d+)(?::([A-Za-z_#0-9]+))?\}')
    for name in ('strings_all.xml', 'strings_not_translate.xml'):
        f = os.path.join(res_dir, 'values', name)
        if not os.path.isfile(f):
            continue
        for m in entry.finditer(open(f, encoding='utf8', errors='replace').read()):
            for sm in slot.finditer(m.group(2)):
                if sm.group(2) and not sm.group(2).startswith('#'):
                    ids.setdefault(m.group(1), set()).add(int(sm.group(1)))
    _slot_ids_cache = ids
    return ids


def split_args(src, open_idx):
    """Top-level comma-separated argument strings of the call opening at src[open_idx]."""
    close_idx = match_paren(src, open_idx)
    if close_idx < 0:
        return None, []
    body = src[open_idx + 1: close_idx]
    args, depth, start = [], 0, 0
    in_str = None
    for i, c in enumerate(body):
        if in_str:
            if c == in_str and (i == 0 or body[i - 1] != '\\'):
                in_str = None
            continue
        if c in '"\'':
            in_str = c
        elif c in '({[':
            depth += 1
        elif c in ')}]':
            depth -= 1
        elif c == ',' and depth == 0:
            args.append(body[start:i])
            start = i + 1
    args.append(body[start:])
    return close_idx, [a.strip() for a in args if a.strip()]


def lint_sentences(path, src, slot_ids):
    """E8 + E9 over one lua source."""
    errors = []
    bare = re.sub(r'--.*$', '', src, flags=re.M)   # comments out

    # E8a: string.format / :format over a variable that holds an NLG result
    nlg_vars = set()
    for m in re.finditer(r'local\s+([A-Za-z_]\w*)\s*=\s*(?:.*?\b(?:RPD\s*\.\s*)?format\s*\(|'
                         r'.*?(?:RPD\s*\.\s*)?textById\s*\(|.*?StringsManager\s*:\s*maybeId\s*\(|'
                         r'.*?JavaUtils\s*:\s*format\s*\()', bare):
        nlg_vars.add(m.group(1))
    for m in re.finditer(r'string\s*\.\s*format\s*\(\s*([A-Za-z_]\w*)\b', bare):
        if m.group(1) in nlg_vars:
            errors.append((line_of(bare, m.start()), path,
                           'E8 string.format over an NLG result variable "' + m.group(1)
                           + '" - render through RPD.format / one slot template'))
    for m in re.finditer(r'([A-Za-z_]\w*)\s*:\s*format\s*\(', bare):
        if m.group(1) in nlg_vars:
            errors.append((line_of(bare, m.start()), path,
                           'E8 raw :format over an NLG result variable "' + m.group(1)
                           + '" - render through RPD.format / one slot template'))

    # E8b: sentence concatenation - a name call inside a .. chain that also
    # carries sentence text ("\n" joins, id building and label+number are
    # letter-free on their other side and stay allowed)
    for line_match in re.finditer(r'[^\n]*\.\.[^\n]*', bare):
        line = line_match.group(0)
        if '..' not in line or not NAME_CALL.search(line):
            continue
        if PROSE_LITERAL.search(line):
            errors.append((line_of(bare, line_match.start()), path,
                           'E8 sentence built by concatenation with a name (use one slot template '
                           'with the entity): ' + line.strip()[:80]))

    # E9: a plain name passed into a ROLE slot of a slot template (a bare
    # {n} takes already-formed text and a plain name is fine there)
    for m in re.finditer(r'(?:RPD\s*\.\s*)?(?:format|glog\w*|plog\w*)\s*\(|:\s*(?:say|yell)\s*\(', bare):
        open_p = bare.index('(', m.start())
        _, args = split_args(bare, open_p)
        if not args:
            continue
        first = args[0]
        id_match = re.search(r'"([A-Za-z0-9_]+)"', first)
        if not id_match or id_match.group(1) not in slot_ids:
            continue
        roles = slot_ids[id_match.group(1)]
        for pos, arg in enumerate(args[1:]):
            if pos not in roles:
                continue
            if NAME_CALL.search(arg) and 'indefinite' not in arg:
                slot_desc = '{' + str(pos) + ':role}'
                errors.append((line_of(bare, open_p), path,
                               'E9 plain name into a role slot ' + slot_desc + ' of "'
                               + id_match.group(1) + '" - pass the entity (RPD.format("'
                               + id_match.group(1) + '", item)) so the role resolves: ' + arg[:60]))
    return errors


def lint_file(path, slot_ids=frozenset()):
    errors, warnings = [], []
    src = open(path, encoding='utf8', errors='replace').read()

    # E6: java class-name string that resolves to no real class in any source
    # set - the wrong-package disease (com.nyrds WndPlayerId/WndTranslationLoad
    # vs the real com.watabou ones, 2026-12-19 QA round): headless/desktop
    # classForName swallows the CNFE into an Object.class fallback and the
    # failure only surfaces later as an unrelated coercion error
    class_idx = java_class_index(REPO_ROOT)
    for m in JAVA_FQN.finditer(src):
        name = m.group(1)
        if GENERATED_OK.search(name):
            continue                      # flavor-generated (BuildConfig, R)
        if name in class_idx or name.replace('$', '.') in class_idx:
            continue
        if '$' in name and inner_class_exists(name):
            continue                      # inner class: declared inside the base .java
        errors.append((line_of(src, m.start()), path,
                       'E6 java class not found in any source set: ' + name))

    # E7: luajava.createProxy - unavailable on EVERY platform (2026-12-20
    # ruling: no java.lang.reflect.Proxy under TeaVM, so the JVM-only shim was
    # removed too); calling it is a nil-call LuaError. Comments are skipped.
    for m in CREATE_PROXY.finditer(re.sub(r'--.*$', '', src, flags=re.M)):
        errors.append((line_of(src, m.start()), path,
                       'E7 luajava.createProxy does not exist on any platform - '
                       'wrap the closure with luajava.newInstance(LuaWndBagListener, fn) '
                       'or another @LuaInterface bridge class'))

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

    # E9: getName_objective bypasses the NLG case rules (bd bd9t) - it returns
    # the stored <Kind>_Name_Objective verbatim and never reaches Nlg.inflect,
    # so tr/hu/ko render the nominative in an object position. Pass the
    # entity into a role slot: RPD.format("X", me, enemy).
    for m in re.finditer(r'getName_objective\s*\(', re.sub(r'--.*$', '', src, flags=re.M)):
        errors.append((line_of(src, m.start()), path,
                       'E9 getName_objective bypasses the NLG case rules - pass the entity '
                       'into a role slot (RPD.format("Id", me, enemy))'))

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

    # E8/E9: sentence assembly - skipped for the debug / example scaffolding
    if not DEBUG_FILE.search(path.replace(os.sep, '/')):
        errors += lint_sentences(path, src, slot_ids)

    return errors, warnings


def lint_roots(roots, slot_ids=frozenset()):
    all_errors, all_warnings = [], []
    for root in roots:
        files = sorted(glob.glob(os.path.join(root, '**', '*.lua'), recursive=True))
        for f in files:
            e, w = lint_file(f, slot_ids)
            all_errors += e
            all_warnings += w
    return all_errors, all_warnings


def _bad_printf_specs(text):
    """(argnum, junk) pairs for %<digits> markers that cannot parse as a
    printf spec: digits not followed by $ / flags / . / conversion letter.
    Also flags a lone %%-escape lookalike... no: plain '%' + junk with no
    digits is prose (e.g. "50% in più") and is NOT flagged here."""
    conv = set('doxXfeEgGaAs')
    flags = '-+ #0'
    out = []
    i, n = 0, len(text)
    while i < n:
        if text[i] != '%':
            i += 1
            continue
        if text.startswith('%%', i):
            i += 2
            continue
        j = i + 1
        k = j
        while k < n and text[k].isdigit():
            k += 1
        digits = text[j:k]
        if digits and k < n and text[k] == '$':
            i = k + 1                      # proper positional %n$
            continue
        if k < n and text[k] == '.':
            k += 1
            while k < n and text[k].isdigit():
                k += 1
        junk = None
        if k >= n:
            if digits:
                junk = '<end>'
        elif text[k] in conv:
            i = k + 1
            continue                       # conversion (width) — valid
        elif text[k] in flags:
            k2 = k
            while k2 < n and (text[k2] in flags or text[k2].isdigit() or text[k2] == '.'):
                k2 += 1
            if k2 < n and text[k2] in conv:
                i = k2 + 1
                continue                   # flags+width+conversion — valid
            if digits:
                junk = text[k2] if k2 < n else '<end>'
                k = k2
            # no digits: '%' + flags + junk is prose artifact territory, skip
        elif digits:
            junk = text[k]
        if junk is not None:
            out.append((digits, junk))
            i = k + 1
        else:
            i += 1
    return out


def check_strings(res_dir, scripts_dir):
    """E3/E4/E5/W2: invalid printf specs in values*/strings_all.xml, crossed
    with which ids scripts/ actually reference (E3), which ids the en
    variant formats with positional specs (E4 — the system-locale family)
    and space-flag masqueraders (E5)."""
    entry = re.compile(r'<string name="([^"]+)"[^>]*>(.*?)</string>', re.S)
    pos = re.compile(r'%\d+\$')
    anyspec = re.compile(r'%(?:\d+\$)?[sdfegxX]')
    masq = re.compile(r'%(\d+)\s+[sdfegxX]')
    hits = []                              # (locale, id, specs, body)
    en_positional = set()                  # ids whose en variant carries %n$
    en_formatted = set()                   # ids whose en variant carries any printf spec
    for f in sorted(glob.glob(os.path.join(res_dir, 'values*', 'strings_all.xml'))):
        locale = os.path.basename(os.path.dirname(f))
        for m in entry.finditer(open(f, encoding='utf8', errors='replace').read()):
            if locale == 'values':
                if pos.search(m.group(2)):
                    en_positional.add(m.group(1))
                if anyspec.search(m.group(2)):
                    en_formatted.add(m.group(1))
            bad = _bad_printf_specs(m.group(2))
            if bad:
                hits.append((locale, m.group(1), bad, m.group(2)[:60]))
    refs = {}
    for _, sid, _, _ in hits:
        if sid in refs:
            continue
        found = []
        for f in glob.glob(os.path.join(scripts_dir, '**', '*.lua'), recursive=True):
            if f'"{sid}"' in open(f, encoding='utf8', errors='replace').read():
                found.append(os.path.relpath(f, scripts_dir))
        refs[sid] = found
    errors, warnings = [], []
    for locale, sid, specs, body in hits:
        where = f'{locale}/{sid} {specs} "{body}"'
        if refs[sid]:
            errors.append((0, f'{res_dir}/{locale}', 'E3 invalid %n spec in script-formatted string ('
                           + ', '.join(refs[sid]) + '): ' + where))
        elif sid in en_positional:
            errors.append((0, f'{res_dir}/{locale}', 'E4 invalid %n spec in translated variant of an en-formatted id: ' + where))
        else:
            warnings.append((0, f'{res_dir}/{locale}', 'W2 invalid %n spec, unreferenced: ' + where))
    # E5: space-flag masqueraders — "%1 dari" parses as valid printf and
    # silently eats the word-start after the marker (module docstring has the
    # 12-14 field cases); only worth flagging where the en variant formats
    for f in sorted(glob.glob(os.path.join(res_dir, 'values-*/strings_all.xml'))):
        locale = os.path.basename(os.path.dirname(f)).replace('values-', '')
        for m in entry.finditer(open(f, encoding='utf8', errors='replace').read()):
            sid = m.group(1)
            if sid not in en_formatted:
                continue
            for mm in masq.finditer(m.group(2)):
                errors.append((0, f'{res_dir}/{locale}',
                               f'E5 space-flag masquerader "{mm.group(0)}" in translated variant of an en-formatted id ({sid}): '
                               + m.group(2)[:60]))
    return errors, warnings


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
    lua_only = bool(args) and args[0] == '--lua-only'
    if lua_only:
        args = args[1:]
    roots = args if args else ['scripts']
    res_dir = 'RemixedDungeon/src/main/res'
    # E9 needs the slot-template inventory of the default locale
    slot_ids = slot_template_ids(res_dir) if os.path.isdir(res_dir) else frozenset()
    errors, warnings = lint_roots(roots, slot_ids)
    scanned = list(roots)
    if not lua_only:
        if os.path.isdir(res_dir):
            e, w = check_strings(res_dir, roots[0] if roots else 'scripts')
            errors += e
            warnings += w
            scanned.append(res_dir)
    for ln, f, msg in errors:
        print(f"ERROR {f}:{ln}: {msg}")
    for ln, f, msg in warnings:
        print(f"warn  {f}:{ln}: {msg}")
    print(f"\n{len(errors)} errors, {len(warnings)} warnings (scan: {', '.join(scanned)})")
    return 1 if errors else 0


if __name__ == '__main__':
    sys.exit(main())
