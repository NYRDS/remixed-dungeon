#!/usr/bin/env python3
"""The one entry point of the submit-tier checks (bd 3w6j.4).

The site runs check_candidate() on every propose and every dry_run; the
rules are the rules the repo tools already enforce (insert_translated_string.py,
validate_translations.py, fix_wrong_language_strings.py), ported once so the
site never reimplements a rule. A report is a list of findings:

    {"check": "structure", "severity": "error"|"warning"|"info", "message": str}

severity decides the outcome (docs/l10n-site-design.md, Validation):
  error   - the variant is refused (the report is returned, nothing stored)
  warning - stored as proposed; acceptance needs a maintainer's override
  info    - shown, blocks nothing

Everything here is pure: no git, no files, no network. The caller supplies
the context (en_values, the locale's current texts, the width function).
The spell check (LanguageTool) is NOT part of this module - it is a network
service, the site queues it (see spellcheck_worker.py).
"""

import json
import os
import re
import sys
import unicodedata

# nlg_keys.py sits two levels up from this file in the pinned tools snapshot
# (tools/l10n_site/checks.py -> tools/nlg_keys.py)
sys.path.insert(0, __file__.rsplit("/", 1)[0] + "/..")
import nlg_keys  # noqa: E402

SEV_ERROR, SEV_WARNING, SEV_INFO = "error", "warning", "info"

# ---------------------------------------------------------------- script test
# From fix_wrong_language_strings.py: which script a locale's text must carry.
SCRIPT_TESTS = {
    "ko": re.compile("[가-힣]"),
    "ja": re.compile("[ぁ-ゟ゠-ヿ一-鿿]"),
    "zh-rCN": re.compile("[一-鿿]"),
    "zh-rTW": re.compile("[一-鿿]"),
    "ru": re.compile("[Ѐ-ӿ]"),
    "uk": re.compile("[Ѐ-ӿ]"),
    "ba": re.compile("[Ѐ-ӿ]"),
    "be": re.compile("[Ѐ-ӿ]"),
    "hy": re.compile("[԰-֏]"),
    # Greek and Coptic U+0370-03FF plus Greek Extended U+1F00-1FFF (polytonic;
    # bd walh.1: the range was once written WITHOUT the brackets, which makes
    # it a literal 3-char pattern, and every Greek proposal failed script_test)
    "el": re.compile("[Ͱ-Ͽἀ-῿]"),
    "he": re.compile("[֐-׿]"),
    "ar": re.compile("[؀-ۿ]"),
}
# Latin-script locales: contamination = an Indonesian-looking value
# Simplified / Traditional Chinese: the characters that exist in one script
# only (zh_variants.json, built by zh_variants_build.py from OpenCC). The
# plain script test above accepts Han for both zh locales, so a zh-rTW unit
# took Simplified text clean and the other way round (qa round 9, bd wrgv).
try:
    with open(os.path.join(os.path.dirname(os.path.abspath(__file__)),
                           "zh_variants.json"), encoding="utf-8") as _zf:
        _ZHV = json.load(_zf)
    ZH_SIMP_ONLY = frozenset(_ZHV["simplified_only"])
    ZH_TRAD_ONLY = frozenset(_ZHV["traditional_only"])
    ZH_TO_TRAD = _ZHV["to_traditional"]
    ZH_TO_SIMP = _ZHV["to_simplified"]
except (OSError, ValueError, KeyError):
    ZH_SIMP_ONLY = ZH_TRAD_ONLY = frozenset()
    ZH_TO_TRAD = ZH_TO_SIMP = {}

LATIN_LOCALES = ["de", "es", "fr", "hu", "it", "nl", "pl", "pt-rBR", "tr", "vi",
                 "az", "cs", "es-rMX", "et", "fil", "la", "nb", "pt-rPT", "ro"]
SKIP_LOCALES = ["ms", "in"]  # the Indonesian family itself

INDO_WORDS = re.compile(
    r"\b(yang|dengan|untuk|adalah|akan|tidak|bisa|dari|pada|saat|jika|oleh|lebih|"
    r"sangat|menjadi|memberikan|Kirim|Selamat|harus|Tanpa|dapat|Mereka|permainan|"
    r"kerusakan|serangan|musuh|Petualang|Pembedahan|Meleset|Dukung|Kaustik)\b")

NEUTRAL_TOKEN = re.compile(r"^[A-Z]{1,4}$")
HAS_LETTER = re.compile(r"[^\W\d_]", re.UNICODE)
WHITELIST_RE = re.compile(r"^(AboutScene_Translation_Names|Welcome_Text_\w+|.*_Gender)$")
# script/language detection must not skip the changelog: kotlin/hu/... a
# whole Welcome_Text batch was once filled with Russian text.
SCRIPT_WHITELIST_RE = re.compile(r"^(AboutScene_Translation_Names|.*_Gender)$")
# whole-value alias/reference strings are literal, not translatable prose.
# Both spellings exist in git (bd njhw): a bare `@string/X` (aapt resolves it)
# and an escaped `\@string/X` (the escaped-at form) - an alias either way.
ALIAS_VALUE_RE = re.compile(r"^\\?@(?:string|array)/[A-Za-z0-9_.]+$")


# ---------------------------------------------------------------- surfaces
# Derived surfaces by key name; a declared budget overrides these (the site's
# keys.budget_* columns). Limits are px of the 1x UI bitmap font (the metric
# is rendered width, Mike's ruling 2026-12-25). A hard surface clips
# (overflow = error); a soft surface wraps or scrolls (overflow = warning);
# limit None means a ratio of the EN source width (free-flowing surfaces).
SURFACE_RULES = [
    (re.compile(r"(Btn|Button)_|^AC_|^M\._?TXT_.*_Btn", re.I), "button", 110, True),
    # (?!le): a key like town_table_fortune_desc is a description, not a tab
    (re.compile(r"(^|_)(Tab(?!le)\w*|WndTab)", re.I), "tab", 60, True),
    (re.compile(r"(Title|Caption)$|Wnd_\w+_Title|Scene_\w+_Title", re.I), "title", 150, True),
    (re.compile(r"^TXT_|_Label$|_Label_\d+$|_Stat$", re.I), "label", 130, True),
    (re.compile(r"^Log|_Msg\d*$|_Message\d*$|_Killed$|_LastHit$", re.I), "log", None, False),
    (re.compile(r"_(?:Desc|Info|Hint|About|Help|Text|Description|TileDesc)\w*$", re.I),
     "description", None, False),
    (re.compile(r"^(?:AboutScene_|ResultDescriptions_|Dungeon_Tips_|WndInfoItem_|RankingsScene_)"),
     "description", None, False),
]
# the limit/hard pair per surface name (the rules are matched by key, the
# budget properties are looked up by the resulting surface class)
SURFACE_LIMITS = {s: (limit, hard) for _, s, limit, hard in SURFACE_RULES}
# explicit line breaks: rendered on several lines, no single-line width limit
SURFACE_LIMITS["multiline"] = (None, False)
# free-flowing surfaces: a translation may run this much longer than the source
RATIO_LIMIT = 1.6
# no budget data at all for anything the rules do not name -> None

GENDER_VALUES = {"feminine", "masculine", "neuter"}

# Families the game never draws as text: a gender token is read by the grammar
# engine to decline a name, no player sees the string. Such a key has no width
# budget at all - a limit on it would describe a control that does not exist
# (bd 1cr9, Mike 2026-12-26).
NOT_RENDERED = ("gender_token",)
NOT_RENDERED_BUDGET = ("token", None, False, "not_rendered")
MULTILINE_BUDGET = ("multiline", None, False, "not_limited")


def not_rendered(key):
    """True for a key whose value the game never shows (no width budget)."""
    return nlg_keys.classify(key, {}) in NOT_RENDERED


def is_multiline(value):
    """True for a value rendered on several lines: Android \\n escape,
    an escaped carriage return or a literal line break."""
    return bool(value) and ("\\n" in value or "\\r" in value
                            or "\n" in value or "\r" in value)


def surface_of(key, en_value):
    if is_multiline(en_value):
        return "multiline"
    for rx, surface, limit, hard in SURFACE_RULES:
        if rx.search(key):
            return surface
    if en_value:
        text = en_value.strip()
        # an unnamed sentence/description with slots or punctuation wraps;
        # it is not a 130px clipping label just because the key has no
        # conventional suffix
        if (re.search(r"\{\d+(?::[^}]*)?\}", text)
                or re.search(r"[.!?](?:\\?[\"'])?$", text)
                or len(text.split()) >= 4
                or len(text) > 60):
            return "description"
    return "label"


EXPLICIT_BUDGET_ORIGINS = ("declared", "measured")


def explicit_budget(declared):
    """True when `declared` is an explicit budget: a (limit, hard) pair or
    (surface, limit, hard) triple from a maintainer, or a quadruple whose
    origin says declared/measured. A classified quadruple is derived
    evidence, not an instruction."""
    if declared is None:
        return False
    if len(declared) == 4:
        return declared[3] in EXPLICIT_BUDGET_ORIGINS
    return True


def budget_for(key, en_value, declared=None):
    """(surface, limit_px or None, hard, origin). `declared` is an
    override of the derived budget: a (limit, hard) pair, a (surface, limit,
    hard) triple when the surface class itself is overridden (bd rfm2: a
    'Title' key that is really a scene description), or a (surface, limit,
    hard, "measured") quadruple from the text-metrics sweep.
    A key the game never renders has no budget, declared or not."""
    if not_rendered(key):
        return NOT_RENDERED_BUDGET
    # multiline text is wrapped by the game; a derived/clip label guess must
    # not turn it into a 130px limit. Explicit maintainer or measured budgets
    # still win; a stale classified quadruple yields to multiline.
    if is_multiline(en_value) and not explicit_budget(declared):
        return MULTILINE_BUDGET
    surface = surface_of(key, en_value)
    if declared is not None:
        if len(declared) == 4:   # a measured budget names its own origin
            d_surface, d_limit, d_hard, d_origin = declared
            if d_surface:
                surface = d_surface
            return surface, d_limit, bool(d_hard), d_origin
        if len(declared) == 3:
            d_surface, d_limit, d_hard = declared
            if d_surface:
                surface = d_surface
            return surface, d_limit, bool(d_hard), "declared"
        return surface, declared[0], bool(declared[1]), "declared"
    if surface in SURFACE_LIMITS:
        limit, hard = SURFACE_LIMITS[surface]
        return surface, limit, hard, "derived"
    return surface, None, False, "derived"


def alias_target(value):
    """The key a whole-value alias points at ('\@string/Char_Hit' ->
    'Char_Hit'), or None."""
    v = (value or "").strip()
    if v.startswith("\\"):
        v = v[1:]
    m = ALIAS_VALUE_RE.match(v)
    if m:
        return v[len("@string/"):]
    return None


def resolve_alias(en_value, en_values):
    """An EN value that is a whole-value alias (`@string/Char_Hit`, the
    agreement-variant mechanism) resolves to the target's EN text before any
    structure or budget check (bd njhw): the alias is the mechanism, not the
    sentence a translator sees."""
    if not en_value or not en_values:
        return en_value
    target = alias_target(en_value)
    if target is not None:
        resolved = en_values.get(target)
        if resolved is not None:
            return resolved
    return en_value


# ---------------------------------------------------------------- report
class Report:
    def __init__(self):
        self.findings = []

    def add(self, check, severity, message):
        self.findings.append({"check": check, "severity": severity, "message": message})

    def error(self, check, message):
        self.add(check, SEV_ERROR, message)

    def warning(self, check, message):
        self.add(check, SEV_WARNING, message)

    def info(self, check, message):
        self.add(check, SEV_INFO, message)

    @property
    def errors(self):
        return [f for f in self.findings if f["severity"] == SEV_ERROR]

    @property
    def warnings(self):
        return [f for f in self.findings if f["severity"] == SEV_WARNING]

    @property
    def verdict(self):
        return "refused" if self.errors else \
               ("proposed_with_warnings" if self.warnings else "clean")

    def to_json(self):
        return {"findings": self.findings, "errors": len(self.errors),
                "warnings": len(self.warnings),
                "verdict": self.verdict}


# ---------------------------------------------------------------- xml values
_AMP_RE = re.compile(r"&(?![a-zA-Z]+;|#[0-9]+;|#x[0-9a-fA-F]+;)")


def normalize_import_text(value):
    """Normalize JSON-style escape leaks in a git-imported value (qa D4/D5):
    decode \\uXXXX / \\xXX into real characters, drop unnecessary backslashes
    before punctuation, strip a stray pasted string terminator, and remove an
    unbalanced escaped quote. Leaves legitimate Android escapes (\\', \\\" in
    balanced pairs, \\n, \\t, \\@, \\?) alone."""
    if not value:
        return value
    v = re.sub(r"\\u([0-9A-Fa-f]{4})",
               lambda m: chr(int(m.group(1), 16)), value)
    v = re.sub(r"\\x([0-9A-Fa-f]{2})",
               lambda m: chr(int(m.group(1), 16)), v)
    v = re.sub(r"\\([!.:,;])", r"\1", v)
    v = re.sub(r"\\([’‘“”])", r"\1", v)
    # a pasted JSON terminator: \";  \".;  or a trailing \"
    v = re.sub(r'\\"[.;,]*\s*$', "", v)
    if len(re.findall(r'\\"', v)) % 2 == 1:
        v = v.replace('\\"', "")
    # a decoded apostrophe/quote/newline is still an Android escape rule:
    # \u0027 must become \' (and \u0022 -> \", control chars -> \n/\r/\t)
    v = re.sub(r"(?<!\\)'", r"\\'", v)
    v = re.sub(r'(?<!\\)"', r'\\"', v)
    v = v.replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
    return v


def normalize_newlines(value):
    """Convert literal line breaks pasted from a multi-line editor into
    Android's \\n escapes. Existing \\n escapes are left untouched."""
    if not value:
        return value
    return (value.replace("\r\n", "\\n").replace("\r", "\\n")
                .replace("\n", "\\n"))


def xml_value_checks(rep, key, value):
    """Android XML string-content rules (validate_special_characters +
    validate_android_specific_formatting + validate_string_formatting)."""
    if value.startswith('"') and value.endswith('"') and len(value) >= 2:
        rep.error("xml_escape", "the whole value is wrapped in quotes - "
                  "Android strips them; escape inner quotes with \\\" instead")
    if re.search(r'(?<!\\)"', value):
        rep.error("xml_escape", "unescaped quote - use \\\" instead")
    if re.search(r"(?<!\\)'", value):
        rep.error("xml_escape", "unescaped apostrophe - use \\' instead")
    if "&quot;" in value:
        rep.error("xml_escape", "escaped quote as &quot; - use \\\" instead")
    if _AMP_RE.search(value):
        rep.error("xml_escape", "unescaped ampersand - use &amp; instead")
    if not ALIAS_VALUE_RE.match(value) and re.search(r"(?<!\\)@", value):
        rep.error("xml_escape", "unescaped @ - use \\@ instead (a whole-value "
                  "@string/... alias is the one exception)")
    if value.startswith("?"):
        rep.error("xml_escape", "unescaped leading ? - use \\? instead")
    if "\\u" in value:
        for m in re.finditer(r"\\u([0-9A-Fa-f]{0,3})(?![0-9A-Fa-f])", value):
            rep.error("xml_escape", "improper \\u escape - use \\uXXXX")
            break
    # D4 (qa report 2026-12-28): literal JSON-style escapes pasted into a
    # translation. Android's aapt may decode \\uXXXX, but the site and the
    # desktop/TeaVM loader render them verbatim - store the real character.
    if re.search(r"\\u[0-9A-Fa-f]{4}", value):
        rep.error("escape_literal",
                  "literal \\uXXXX escape in the text - paste the decoded "
                  "character instead (e.g. 'ó', not '\\u00f3')")
    if re.search(r"\\x[0-9A-Fa-f]{2}", value):
        rep.error("escape_literal",
                  "literal \\xXX escape in the text - paste the decoded "
                  "character instead")
    bad_esc = sorted(set(re.findall(r"\\([!.:,;])", value)))
    if bad_esc:
        rep.warning("escape_literal",
                    f"unnecessary backslash escape(s) {bad_esc} - the game "
                    f"does not need the backslash before punctuation")
    # D5: a stray escaped quote / pasted JSON string terminator (a balanced
    # pair of quotes is legitimate prose).
    if len(re.findall(r'\\"', value)) % 2 == 1:
        rep.warning("quote_leak",
                    "unbalanced escaped quote (\\\") - likely a pasted code "
                    "fragment; check the quotation marks")
    if re.search(r'\\"[.;,]+\s*$', value):
        rep.warning("quote_leak",
                    "stray code punctuation after a quote at the end - "
                    "remove the pasted string terminator")
    # HTML-ish tags must be balanced; the game draws no html subset (no
    # locale string and no renderer carries one - qa round 14, F2), so a
    # tag that survives here is a warning: it stores, it prints as plain
    # characters in the game
    opened = []
    for m in re.finditer(r"<(/?)(\w+)[^>]*>", value):
        tag = m.group(2).lower()
        if m.group(1):
            if opened and opened[-1] == tag:
                opened.pop()
            else:
                rep.error("html_tags", f"unbalanced closing tag </{tag}>")
                break
        elif tag not in ("br", "img"):
            opened.append(tag)
    else:
        if opened:
            rep.error("html_tags", f"unclosed tag(s) {opened}")
    if not opened and re.search(r"<\w+[^>]*>", value):
        rep.warning("markup", "HTML-like tag(s) in the value - the game draws "
                   "tags as plain characters, it renders no html")


_PRINTF_SIMPLE = re.compile(r"%(?!\d|%)[sdf]")
_PRINTF_ANY = re.compile(r"%(?:\d+\$)?[@sdfegxX]")
_PRINTF_SPEC_RE = re.compile(r"%(?:(\d+)\$)?([@sdfegxX])")


def _printf_specs(text):
    """[(index or None, conversion char)] for every printf placeholder."""
    return [(int(m.group(1)) if m.group(1) else None, m.group(2))
            for m in _PRINTF_SPEC_RE.finditer(text or "")]


def _fmt_printf(specs):
    return ", ".join((f"%{i}${t}" if i is not None else f"%{t}")
                     for i, t in specs) or "-"


def _fmt_slots(sig):
    return ", ".join("{" + str(i) + (":" + r if r else "") + "}"
                     for i, r in sig) or "-"


def format_signature_checks(rep, key, value, en_value):
    """The format-signature comparison vs EN (D2): printf vs slot template
    and placeholder loss/type drift are independent of timestamps, so an
    imported stale-blind string is caught at import and in the QA queue."""
    if en_value is None:
        return
    src_tpl, new_tpl = nlg_keys.is_template(en_value), nlg_keys.is_template(value)
    src_pf, new_pf = _printf_specs(en_value), _printf_specs(value)
    if src_tpl and new_pf:
        rep.error("format_signature",
                  f"'{key}' is a slot template in the source, but the value "
                  f"carries printf placeholder(s) {_fmt_printf(new_pf)} - keep "
                  f"the source template slots {_fmt_slots(nlg_keys.slot_signature(en_value))}")
        return
    if new_tpl and src_pf:
        rep.error("format_signature",
                  f"'{key}' uses printf placeholder(s) {_fmt_printf(src_pf)} "
                  f"in the source - do not convert it to a slot template")
        return
    if not src_pf and not new_pf:
        return
    if src_pf and not new_pf:
        rep.error("format_signature",
                  f"source printf placeholder(s) {_fmt_printf(src_pf)} were "
                  f"dropped - keep every placeholder")
        return
    if new_pf and not src_pf:
        rep.error("format_signature",
                  f"the value adds printf placeholder(s) {_fmt_printf(new_pf)} "
                  f"that are not in the source")
        return
    src_pos = {i: t for i, t in src_pf if i is not None}
    new_pos = {i: t for i, t in new_pf if i is not None}
    if src_pos and new_pos:
        if src_pos != new_pos:
            rep.error("format_signature",
                      f"printf signature mismatch: source {_fmt_printf(src_pf)}, "
                      f"value {_fmt_printf(new_pf)}")
    elif sorted(t for _, t in src_pf) != sorted(t for _, t in new_pf):
        rep.error("format_signature",
                  f"printf placeholder types differ: source "
                  f"{_fmt_printf(src_pf)}, value {_fmt_printf(new_pf)}")


def printf_checks(rep, key, value, en_value):
    """Positional printf rules: >1 non-positional spec is a build break;
    a positional set must be dense from 1 (a bot poisoning %2$s without
    %1$s once crashed players)."""
    if "%" not in value:
        return
    simple = _PRINTF_SIMPLE.findall(value)
    if len(simple) > 1:
        rep.error("printf_positional",
                  f"multiple non-positional placeholders {simple} - Android "
                  f"requires positional specs (%1$s, %2$s) for multi-arg strings")
    positional = re.findall(r"%(\d+)\$[@sdf]", value)
    if positional:
        idx = sorted({int(p) for p in positional})
        if idx != list(range(1, len(idx) + 1)):
            rep.error("printf_positional",
                      f"positional specs {idx} are not dense from 1 - the "
                      f"game's String.format drops or mismatches arguments")
    en_positional = re.findall(r"%(\d+)\$[@sdf]", en_value or "")
    if en_positional and not positional:
        rep.error("printf_positional",
                  f"the source carries positional specs {sorted({int(p) for p in en_positional})} "
                  f"but the value has none - keep %n$ indices")
    if "{str}" in value:
        rep.error("printf_positional", "invalid '{str}' sequence")


# ---------------------------------------------------------------- family rules
def family_gates(rep, lang, key, value, en_values, guided_forms, guided_agreement, texts=None):
    """The accept/refuse matrix of insert_translated_string.py."""
    family = nlg_keys.classify(key, en_values)

    if family == "plural_family":
        m = re.match(r"^Nlg_[A-Za-z0-9]+_([a-z]+)$", key)
        if m and m.group(1) not in nlg_keys.locale_categories(lang):
            rep.error("family_rules",
                      f"the '{m.group(1)}' category is never selected in {lang} "
                      f"(categories: {', '.join(sorted(nlg_keys.locale_categories(lang)))})")
        rep.error("family_rules",
                  "plural families are GENERATED keys - run "
                  "`python3 tools/nlg_migrate_templates.py .`; the site "
                  "lists them read-only")

    elif family == "legacy_array":
        rep.error("family_rules",
                  "legacy gender array members (_0/_1/_2) ship in the default "
                  "strings only; localized variants are <base>_m/_f/_n "
                  "(the agreement path)")

    elif family == "gender_token":
        # the gender of <Kind>_Name in THIS locale: seeded from the
        # dictionary by tools/nlg_forms.py, and a translator may override the
        # seed here (Mike ruling 2026-12-26)
        if value.strip() not in GENDER_VALUES:
            rep.error("family_rules",
                      f"invalid gender value - allowed: feminine, masculine, "
                      f"neuter (lowercase only)")
        elif not nlg_keys.uses_gender(lang):
            rep.error("family_rules",
                      f"this language's grammar does not read a gender - it "
                      f"carries no gender tokens (English neither)")
        else:
            kind = key[:-len("_Gender")]
            local_name = (texts or {}).get(kind + "_Name")
            if not local_name:
                rep.error("family_rules",
                          f"no {kind}_Name in this locale yet - translate "
                          f"the name first, its gender follows the local word")
            elif local_name == en_values.get(kind + "_Name") and value != en_values.get(key):
                rep.warning("gender_of_untranslated_name",
                            f"the name here is still the English "
                            f"{local_name!r}: this gender is for the "
                            f"translated word - set it when the name is")

    elif family == "stored_form" and not guided_forms:
        rep.error("family_rules",
                  "a stored grammatical form is never machine-translated - "
                  "submit through the site's guided stored-form editor "
                  "(mode=stored_form), which shows the kind's name, gender "
                  "and role")

    elif family == "agreement_variant" and not guided_agreement:
        rep.error("family_rules",
                  "an agreement variant is a different sentence for another "
                  "person/gender - submit through the guided agreement editor "
                  "(mode=agreement), keeping the base's slots")
    elif family == "alias":
        rep.error("family_rules",
                  "aliases (@string/...) resolve at build time - read-only")
    return family


def structure_checks(rep, key, value, en_value):
    """Slot structure (validate_structure + validate_nlg_structure)."""
    if en_value is None:
        return
    src_tpl, new_tpl = nlg_keys.is_template(en_value), nlg_keys.is_template(value)
    if src_tpl and not new_tpl:
        rep.error("structure",
                  f"'{key}' is a slot template in the source; the value has no "
                  f"slots. Keep the template slots {_fmt_slots(nlg_keys.slot_signature(en_value))} "
                  f"(slot ORDER is free, roles are not translated)")
    elif new_tpl and not src_tpl:
        rep.error("structure",
                  f"'{key}' is plain text (or printf) in the source - do not "
                  f"convert it into a slot template; templates are a mechanism "
                  f"decision, not a translation choice")
    elif src_tpl and new_tpl:
        if nlg_keys.slot_indices(value) != nlg_keys.slot_indices(en_value):
            rep.error("structure",
                      f"slot arity mismatch: source has slots "
                      f"{nlg_keys.slot_indices(en_value)}, the value has "
                      f"{nlg_keys.slot_indices(value)}")
        if nlg_keys.slot_families(value) != nlg_keys.slot_families(en_value):
            rep.error("structure",
                      f"plural family mismatch: source has "
                      f"{nlg_keys.slot_families(en_value)}, the value has "
                      f"{nlg_keys.slot_families(value)} - a count slot keeps "
                      f"its family name verbatim")
        unknown = nlg_keys.slot_roles(value)
        if unknown:
            rep.error("structure",
                      f"unknown slot role(s) {unknown} - known roles: "
                      f"{', '.join(sorted(nlg_keys.KNOWN_ROLES))}")


def stored_form_checks(rep, lang, key, value, en_values, texts):
    m = nlg_keys.STORED_FORM.match(key)
    if not m:
        return
    kind, role = m.group("kind"), m.group("role")
    name = texts.get(kind + "_Name") or en_values.get(kind + "_Name") or ""
    if value.strip() != name.strip() or not name:
        return
    if not nlg_keys.stores_role(lang, role):
        # the language's profile (nlg_keys.ROLE_PROFILE, Mike 2026-12-26):
        # it does not change the name in this role, so the unit is not work
        # and is not exposed; the copy itself, where the data needs it to
        # block the cross-locale fallback, is the generator's job (bd mu2f)
        rep.error("stored_form_not_carried",
                  f"{lang} does not change the name in the {role} role - the "
                  f"unit is covered by the name and is not work in {lang}")
        return
    rep.error("stored_form_noop",
              f"the {role} form equals the nominative name - {lang} inflects "
              f"this role, and the runtime treats a stored form equal to the "
              f"name as absent; store the real inflected shape")


def agreement_checks(rep, lang, key, value, en_values, texts):
    base = nlg_keys.agreement_base(key)
    suffix = nlg_keys.agreement_suffix(key)
    base_value = texts.get(base) or en_values.get(base) or ""
    if not nlg_keys.applicable(lang, key):
        rep.error("agreement_applicability",
                  f"{lang}'s grammar does not mark the {'/'.join(suffix)} shape - "
                  f"the base sentence covers this unit (it is marked covered "
                  f"and is not work in {lang})")
        return
    base_src = en_values.get(base) or ""
    if nlg_keys.slot_families(value) != (nlg_keys.slot_families(base_value)
                                         if base_value else nlg_keys.slot_families(base_src)):
        rep.error("agreement_slots",
                  "the variant must keep the base's count slots")
    unknown = nlg_keys.slot_roles(value)
    if unknown:
        rep.error("agreement_slots",
                  f"unknown slot role(s) {unknown} - known roles: "
                  f"{', '.join(sorted(nlg_keys.KNOWN_ROLES))}")
    if value.strip() == base_value.strip() and base_value:
        # the collapse mechanism (bd walh.4, qa T1): a form that coincides
        # with the base is the legitimate resolution, not drift to manufacture
        rep.info("covered_by_base",
                 "the natural form equals the base text - it stores as a "
                 "covered variant (the runtime falls back to the base); no "
                 "wording drift needed")


# ---------------------------------------------------------------- language
def _is_latin_letter(ch):
    try:
        return unicodedata.name(ch).startswith("LATIN")
    except ValueError:
        return False


def script_test(rep, lang, key, value, en_value):
    """Wrong-language script test (fix_wrong_language_strings.py): a ko/ru/...
    value with no Hangul/Cyrillic/... is the bot-poison family; a Latin value
    full of Indonesian function words is the ko/zh-fill family. A Latin
    locale written in Cyrillic/other script (qa D1) is refused too."""
    if lang in SKIP_LOCALES or SCRIPT_WHITELIST_RE.match(key) \
            or ALIAS_VALUE_RE.match(value):
        return
    if not HAS_LETTER.search(_strip_markup(value)):
        return  # format-only / neutral tokens carry no language
    script = SCRIPT_TESTS.get(lang)
    if script is not None:
        plain = _strip_markup(value)
        if plain and not script.search(plain):
            rep.error("script_test",
                      f"the value carries no {lang} script - a wrong-language "
                      f"fill (check you are writing {lang})")
            return
        if lang in ("zh-rCN", "zh-rTW"):
            zh_variant_check(rep, lang, plain)
            return
    elif lang in LATIN_LOCALES:
        plain = _strip_markup(value)
        letters = [c for c in plain if c.isalpha()]
        latin = sum(1 for c in letters if _is_latin_letter(c))
        non_latin = len(letters) - latin
        if letters and latin == 0:
            rep.error("script_test",
                      f"the value carries no {lang} script - a wrong-language "
                      f"fill (check you are writing {lang})")
            return
        if non_latin >= 3 and non_latin > latin:
            rep.error("script_test",
                      f"the value is mostly non-Latin script ({non_latin} of "
                      f"{len(letters)} letters) - a wrong-language fill "
                      f"(check you are writing {lang})")
            return
        m = INDO_WORDS.search(value)
        if m and en_value and value.strip() != (en_value or "").strip():
            rep.warning("script_test",
                        f"Indonesian function word '{m.group(1)}' in a {lang} "
                        f"value - the ko/zh contamination family was exactly "
                        f"this shape; check the language")


def zh_variant_check(rep, lang, plain):
    """Simplified vs Traditional: a text with characters of the other script
    only is the other variant (qa round 9, bd wrgv). Two or more distinct
    other-script characters refuse it; one, or a text mixing both scripts,
    is a warning - single shared-looking characters and proper names are
    not worth a refusal."""
    trad = lang == "zh-rCN"
    other = ZH_TRAD_ONLY if trad else ZH_SIMP_ONLY
    own = ZH_SIMP_ONLY if trad else ZH_TRAD_ONLY
    conv = ZH_TO_SIMP if trad else ZH_TO_TRAD
    wrong = list(dict.fromkeys(c for c in plain if c in other))
    if not wrong:
        return
    name = "Traditional" if trad else "Simplified"
    fixes = ", ".join(f"{c} -> {conv.get(c, '?')}" for c in wrong[:6])
    if len(wrong) >= 2 and not any(c in own for c in plain):
        rep.error("zh_variant",
                  f"a {lang} value written in {name} characters ({name} -> "
                  f"{lang} spelling: {fixes}) - the text is the other Chinese "
                  f"variant")
    else:
        rep.warning("zh_variant",
                    f"{name} character(s) in a {lang} value ({fixes}) - check "
                    f"the variant ({lang} writes "
                    f"{'Simplified' if trad else 'Traditional'})")


def cross_locale_identical(rep, lang, key, value, en_value):
    """A value identical to the EN source is usually an untranslated copy."""
    if lang == "en" or en_value is None:
        return
    if WHITELIST_RE.match(key) or ALIAS_VALUE_RE.match(value):
        return
    v, e = value.strip(), en_value.strip()
    if not v or not e:
        return
    if v == e:
        if nlg_keys.classify(key, {key: e}) == "gender_token" or NEUTRAL_TOKEN.match(v) \
                or not HAS_LETTER.search(_strip_markup(v)) or FORMAT_ONLY_FULL.match(v):
            rep.info("cross_locale_identical",
                     "identical to the source - fine for a neutral token")
        else:
            rep.warning("cross_locale_identical",
                        "identical to the EN source - an untranslated copy? "
                        "(a real loanword is fine; say so in the note)")


_MARKUP_RE = re.compile(r'''_(.*?)_(?=$|[^"])|"(.*?)"|\[(#?[a-zA-Z0-9]+):(.*?)?]''')


def _strip_markup(value):
    return _MARKUP_RE.sub("", value).replace("\\n", " ")


FORMAT_ONLY_FULL = re.compile(r"[%\s\d\$\.,:;/()+'\-A-Za-z{}#_\\]*")


# ---------------------------------------------------------------- budget
def budget_check(rep, key, value, en_value, width_fn, declared=None,
                 en_width_fn=None):
    """Width vs the budget of the key's surface. width_fn(text) -> px.
    en_width_fn measures the English source (the game's own measurement
    of a string it has seen answers only for the language it was measured
    in - the EN source must be measured as EN, or the propose path compares
    the translation against an estimate while the unit page shows the
    measured width: qa round 14, three widths for one string); defaults to
    width_fn.
    Every over-budget finding is a warning, never an error: a hard surface
    clips its text but the proposal can still be submitted and a maintainer
    decides. When the English source itself overruns the limit the message
    says the surface budget needs a maintainer override, not a shorter
    translation (bd rfm2)."""
    if width_fn is None:
        return
    surface, limit, hard, origin = budget_for(key, en_value or "", declared)
    if origin in ("not_rendered", "not_limited"):
        return
    if origin == "measured" and not hard and limit:
        # a wrapping control measured live: its limit is the wrap width, and
        # a text wider than that simply takes another line - so the budget
        # is the LINE count against the source, not the natural width
        wrap_check(rep, value, en_value, width_fn, limit, surface)
        return
    w = width_fn(value)
    en_w = (en_width_fn or width_fn)(en_value) if en_value else 0
    info = f"width {w}px vs limit {limit}px ({surface}, {origin})"
    en_over = limit is not None and en_w > limit
    if limit is None:
        if en_w and w > en_w * RATIO_LIMIT:
            rep.warning("budget", f"{w}px is over {RATIO_LIMIT:.1f}x the source "
                        f"width ({en_w}px) on a free-flowing {surface}")
        else:
            rep.info("budget", f"width {w}px (source {en_w}px, {surface}, "
                     f"{origin}, ratio limit {RATIO_LIMIT}x)")
        return
    if w > limit:
        if en_over:
            rep.warning("budget", f"{info} - over the limit, but the English "
                        f"source is over it too ({en_w}px) - the surface "
                        f"budget needs an override (surface is wrong or the "
                        f"source is too long), not a shorter translation")
        elif hard:
            rep.warning("budget", f"{info} - a {surface} clips its text "
                        "(stored with a warning; a maintainer decides)")
        else:
            rep.warning("budget", f"{info} - a {surface} wraps or scrolls")
    else:
        rep.info("budget", info)


MARKUP_RE = re.compile(r'''_(.*?)_(?=$|[^"])|"(.*?)"|\[(#?[a-zA-Z0-9]+):(.*?)?]''')


def plain_for_width(text):
    """A text without the color markup the game strips before layout
    (_violet_, "bronze", [color:text])."""
    if not text:
        return ""
    return MARKUP_RE.sub(lambda m: next(g for g in m.groups() if g is not None), text)


def wrap_lines(text, width_fn, limit):
    """The number of lines a text wraps to inside `limit`: the game's own
    rule (SystemTextBase.wrapText) replayed with the site's width function -
    words up to the limit, a wider word (spaceless CJK, a long token) broken
    per character, a newline forces a line."""
    n = 1
    cur = 0.0
    for para in plain_for_width(text).split("\n"):
        if cur > 0:
            n += 1
        cur = 0.0
        for word in re.findall(r"\S+|\s+", para):
            ww = width_fn(word)
            if cur > 0 and cur + ww > limit:
                n += 1
                cur = 0.0
            if ww <= limit:
                cur += ww
                continue
            for ch in word:   # char-level fallback
                cw = width_fn(ch)
                if cur > 0 and cur + cw > limit:
                    n += 1
                    cur = 0.0
                cur += cw
    return n


def wrap_check(rep, value, en_value, width_fn, limit, surface):
    """The budget of a wrapping measured control: the candidate wraps to no
    more lines than the source (bd 2026-12-26). One extra line is a warning -
    the control grows and may push the window over the screen."""
    lines = wrap_lines(value, width_fn, limit)
    en_lines = wrap_lines(en_value, width_fn, limit) if en_value else 1
    info = f"{lines} line(s) in {limit:.0f}px ({surface}, measured)"
    if lines > en_lines:
        rep.warning("budget", f"{info} - the source wraps to {en_lines}; the "
                    f"control grows by {lines - en_lines} line(s)")
    else:
        rep.info("budget", f"{info}, source {en_lines}")


def budget_overflows(value, en_value, limit, hard, layout,
                     width_fn, en_width_fn=None):
    """Whether a fixed budget is really exceeded (the over-budget queue). A
    hard clip compares natural width; a wrapping surface only overflows when
    the text wraps to more lines than its source."""
    if not limit or width_fn(value) <= limit:
        return False
    if hard:
        return True
    if layout == "wrap":
        en_fn = en_width_fn or width_fn
        lines = wrap_lines(value, width_fn, limit)
        en_lines = wrap_lines(en_value, en_fn, limit) if en_value else 1
        return lines > en_lines
    return layout == "clip"


# ---------------------------------------------------------------- entry point
def check_candidate(lang, key, value, en_values, texts, width_fn=None,
                    declared_budget=None, mode=None, accepted_value=None):
    """The submit-tier report for one candidate value.

    lang          target locale ("de"), or "en" for an EN suggestion
    en_values     the EN snapshot {key: value}
    texts         the target locale's current accepted state {key: value}
    width_fn      None or callable(text)->px (the font-metrics table)
    declared_budget None or (limit_px, hard) - a maintainer-set budget
    mode          None|"stored_form"|"agreement" - the guided editors
    accepted_value the unit's current accepted text, when there is one
    """
    rep = Report()
    stripped = value.strip()
    value = normalize_newlines(stripped)
    rep.normalized_value = value
    if value != stripped:
        rep.info("line_breaks_normalized",
                 "literal line breaks normalized to \\n escapes (Android's "
                 "one-line string format)")
    if not value:
        rep.error("empty", "empty value")
        return rep
    if len(value) > 4000:
        rep.error("size", "over 4000 chars - not a game string")

    en_value = en_values.get(key)
    # the alias resolves before structure/printf/budget/cross-locale checks
    # (bd njhw): the base's slots are what an agreement variant must keep
    en_value = resolve_alias(en_value, en_values)
    guided_forms = mode == "stored_form"
    guided_agreement = mode == "agreement"

    family_gates(rep, lang, key, value, en_values, guided_forms, guided_agreement, texts)
    xml_value_checks(rep, key, value)
    printf_checks(rep, key, value, en_value)
    format_signature_checks(rep, key, value, en_value)
    structure_checks(rep, key, value, en_value)
    if guided_forms:
        stored_form_checks(rep, lang, key, value, en_values, texts)
    if guided_agreement:
        agreement_checks(rep, lang, key, value, en_values, texts)
    script_test(rep, lang, key, value, en_value)
    cross_locale_identical(rep, lang, key, value, en_value)
    # a width function that knows the language measures a known string as a
    # whole and calibrates a new one (text_metrics.make_width_fn)
    try:
        takes_lang = width_fn is not None and width_fn.__code__.co_argcount == 2
    except AttributeError:
        takes_lang = False
    en_width_fn = None
    if takes_lang:
        en_width_fn = lambda t: width_fn(t, "en")  # noqa: E731
    budget_check(rep, key, value, en_value,
                 (lambda t: width_fn(t, lang)) if takes_lang else width_fn,
                 declared_budget, en_width_fn)

    if accepted_value is not None and value == accepted_value.strip():
        # a warning, not an info (bd bw0k): an agent obeying "submit only
        # what passes clean" would otherwise submit the identical text;
        # the site refuses it outright on a real submit
        rep.warning("no_op", "identical to the accepted text - a no-op "
                    "proposal: it will be refused (vote on the accepted "
                    "variant or propose a real change instead)")

    if lang == "en":
        rep.info("en_suggestion",
                 "English takes suggestions only - a maintainer accepts "
                 "(Mike's ruling 2026-12-25)")

    family = nlg_keys.classify(key, en_values or {})
    rep.family = family
    rep.surface, _, rep.hard, rep.origin = budget_for(key, en_value or "", declared_budget)
    return rep
