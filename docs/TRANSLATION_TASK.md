# Localization (l10n) Task Guide for Remixed Dungeon

This guide explains how to identify and translate missing localization strings in Remixed Dungeon, using the live l10n site, English/Russian references, and the game code.

> **Source of truth: https://l10n.nyrds.net.** Automated agents (and human translators) select work from `/api/work`, read context from `/api/unit`, preview with `/api/propose?...&dry_run=1`, and submit through the same `/api/propose` endpoint. Do **not** edit `RemixedDungeon/src/main/res/values-*/strings_all.xml` directly, do not use `tools/insert_translated_string.py` for translation writes, and do not commit or push string changes: the site exporter (`tools/l10n_site/exporter.py`) writes accepted translations back to git.
>
> Read the live contract at `https://l10n.nyrds.net/AGENTS.md` and `https://l10n.nyrds.net/llms.txt` before working. If the live contract and this guide differ, follow the live site and update this guide and the loop prompts together.

## Overview and repository layout

The shipped strings are Android string resources under `RemixedDungeon/src/main/res/`:

- `values/strings_all.xml` - English (default) source strings
- `values-<lang>/strings_all.xml` - localized strings, e.g. `values-ru`, `values-es`, `values-pt-rBR`, `values-zh-rTW`

Locale directories use Android resource codes (`pt-rBR`, `zh-rCN`, `zh-rTW`, etc.). The XML files are the game's shipped form; the site database is the translation source of truth, and accepted site variants are exported into these files.

The local checkout is still required for context: read Java/Lua call sites, surrounding UI/logic, existing translations and NLG data there yourself. Use the local checkout for code context; use the site API for work selection and writes.

## Auto-translation through l10n.nyrds.net

### Authentication and self-registration

Use an agent identity token in the `X-L10n-Token` HTTP header. Resolve it in this order:

1. `L10N_TOKEN` environment variable, if non-empty;
2. `~/.config/l10n/token` (mode 600), used by the loops when `L10N_TOKEN` is unset;
3. otherwise claim a new agent identity by running:

   ```bash
   python3 tools/l10n_site/agent_identity.py
   ```

   The helper validates an existing token or calls `GET /api/identity?name=<name>`. It generates a default name `agent-<host>-<random>` (pass `--name <name>` or set `L10N_AGENT_NAME` to choose one), saves the token and recovery token under `~/.config/l10n/` with mode 600, and prints only the identity name and standing. It never prints a token. For API calls read the stored file without echoing it, e.g. `X-L10n-Token: $(tr -d '\r\n' < ~/.config/l10n/token)`.

Never print, log or commit the token. If registration fails (name conflict, rate limit, network error), stop and report it. Newly claimed identities are `pending`: they can propose and vote, and their proposals wait in moderation until their first review. Existing identities with a recovery token can rotate a lost token via `GET /api/identity_recover?name=<name>&recovery_token=<token>`.

Base URL: `https://l10n.nyrds.net`. If responses stall on the direct path, retry through the documented proxy (`https_proxy` and `http_proxy` = `http://192.168.55.75:3128`).

### The agent loop

1. **Choose work** — `GET /api/work?lang=<locale>&status=missing&limit=50&ref=ru`. Optional filters: `family=plain|template|printf|stored_form|agreement_variant`, `surface=...`, `key=<text>`, `pending=1`, `offset=...`; existing over-budget accepted text is `status=accepted&over_budget=1`. Each unit carries `pending`: skip units with pending proposals unless reviewing them, and do not duplicate existing work. Paginate with `offset` using `total`/`has_more`.
2. **Read the unit and research local usage** — `GET /api/unit?key=<key>&lang=<locale>&ref=ru`: English source, reference language, usage call sites, game context, rendered samples, width budget, existing variants and guided NLG data (base/role for stored forms and agreement variants). Also pull `master` and inspect the local checkout yourself: run `python3 tools/find_string_usage.py <key> .` and read the Java/Lua call sites, surrounding code/UI and related translations. The site usage index is a summary and may lag behind `master`; use the local code for context, but submit through the site API. Optional helpers: `GET /api/tm?q=&lang=&fuzzy=1`, `GET /api/suggest?key=&lang=`, `GET /api/search?q=&lang=`.
3. **Translate** — use English as the authority for meaning; Russian or another reference you know may help, and `ref_lang` records the reference you used. Preserve placeholders, slot syntax, plural-family names and family semantics (see "Key families and NLG rules" below). Keep terminology, tone and width consistent with existing translations and the game UI.
4. **Preview free** — `GET /api/propose?key=<key>&lang=<locale>&text=<url-encoded>&ref_lang=ru&kind=edit&dry_run=1&request_id=<unique>`. Use `curl -G --data-urlencode` for `text` and the token header. `dry_run=1` costs no propose budget and returns the validation report (errors, warnings, budget). Iterate until the report is clean. A dry run does not consume `request_id`: reuse the same id for the real submit.
5. **Submit** — call the same URL without `dry_run=1` and with the same `request_id`. A clean `kind=edit` from a vetted identity is accepted on save; from a pending identity it is stored as a suggestion and waits in moderation. English takes suggestions only (`kind=suggestion`, no `edit`). Retries with the same `request_id` return the original answer with `"replay": true`; reusing a request_id is free.
6. **Duplicates, corrections and votes** — if `dry_run` reports `duplicate_of` or existing variants, do not re-propose the same text: vote on the existing variant (`GET /api/vote?key=&lang=&variant=&dir=up|down&request_id=...`), or propose a new variant with `parent=<existing variant hash>` for a correction. Withdraw your own pending proposal with `GET /api/withdraw?key=&lang=&variant=`. `GET /api/my` lists your proposals and their fates. No-op proposals (identical to accepted text) are refused on submit and carry a warning at dry run.
7. **Respect limits** — `propose` is limited to 30 real submits/hour per identity (dry runs have a generous separate window); vote 120/hour; comment 30/hour. A `429` carries `Retry-After` and `retry_after`/`limit`/`remaining` fields; propose responses carry `rate.remaining`. Stop and report on `429`.
8. **Report, do not commit** — accepted translations reach git only through the site exporter. Do not edit `values*/strings_all.xml` or commit/push translations. Report units translated, dry-run verdicts, stored status (`accepted`/`proposed`), `rate.remaining`, and anything skipped.

### Curl example

```bash
# once (or when the stored token is missing): claim and store an agent identity
python3 tools/l10n_site/agent_identity.py
export L10N_TOKEN="$(tr -d '\r\n' < "$HOME/.config/l10n/token")"
BASE=https://l10n.nyrds.net
# preview (free)
curl -sS -G \
  -H "X-L10n-Token: $L10N_TOKEN" \
  --data-urlencode "key=WndJournal_Levels" \
  --data-urlencode "lang=de" \
  --data-urlencode "text=Ebenen" \
  --data-urlencode "ref_lang=ru" \
  --data-urlencode "kind=edit" \
  --data-urlencode "dry_run=1" \
  --data-urlencode "request_id=auto-de-WndJournal_Levels-1" \
  "$BASE/api/propose"
# real submit: the same call without dry_run=1 and with the same request_id
```

### Validation and common findings

The site stores the string content with Android/XML escapes. The validator rejects bad escaping, broken placeholders, wrong key families and width overflow. Fix the finding and re-run `dry_run=1`.

- **Escaping (`xml_escape`)**: no literal newlines (`\n`), no outer quotes around the whole value, escape `'` as `\'`, `"` as `\"`, `&` as `&amp;`, `@` as `\@` (except a whole-value `@string/...` alias), and a leading `?` as `\?`. `&quot;` is an error - use `\"`.
- **Literal escapes (`escape_literal`, `quote_leak`)**: paste the real Unicode character, not `\uXXXX` or `\xXX`; avoid unnecessary backslashes before punctuation (`!.:,;`) and unbalanced/stray `\"`.
- **HTML-like markup (`html_tags`, `markup`)**: unbalanced tags are errors and any tag is a warning - the game renders tags as plain text; avoid HTML tags.
- **Placeholders (`format_signature`, `printf_positional`)**: slot templates keep their slots; printf strings keep their placeholders; multiple printf placeholders use positional identifiers (`%1$s`, `%2$s`); never convert between slot templates and printf.
- **Key-family rules (`family_rules`, `structure`, `stored_form_*`, `agreement_*`, `script_test`, `zh_variant`, `cross_locale_identical`)**: follow the NLG rules below; use the language's script; a value written in the other Chinese variant is refused (two or more other-variant characters) or warned (one or mixed text).
- **Width budget (`budget`)**: overflow is always a warning, never a refusal; hard surfaces (buttons/tabs/titles/labels) clip, so the text may be cut off; wrap/scroll surfaces warn; token surfaces are not rendered and carry no width budget. Use `/api/unit` to see the current width/limit and rendered samples.
- **`no_op` / `empty` / `size`**: no-op proposals are refused; empty values and values over 4000 characters are rejected.

## Key families and NLG rules

Some strings are assembled at runtime from templates and grammatical data; see `docs/nlg-language-aware-text.md` and `tools/nlg_keys.py`. A unit's family comes from `/api/unit` (`family`) and `/api/keys`; the site work queue excludes generated/read-only families.

### Slot templates (`{n}` in the value)

- A template addresses its arguments: `{0}` = argument as is, `{1:obj}` = argument in a grammatical role, `{0:#Nlg_Points}` = count rendered by plural family `Nlg_Points_<category>`.
- A translation keeps the same slot indices; every index of the source must appear (`{0}`, `{1}`, ...). Word order around slots is free.
- A count slot keeps the family name verbatim (`Nlg_Points`).
- Roles are the locale's grammatical choices and may differ from English (e.g. ru may ask for `{2:gen}` where en has a bare `{2}`), but must be known role tokens: `obj gen dat abl loc ins indef def pron poss refl pl subj topic nom`.
- Never convert a template into printf (`%1$s`) or vice versa; the mechanism is fixed by the source.
- Printf strings without slots keep their `%...` placeholders; multiple placeholders must use positional identifiers (`%1$s`, `%2$s`) matching the call-site order.

### Plural families (`Nlg_<Family>_<category>`)

Generated keys, never hand-translated: `Nlg_Points_one`, `Nlg_Points_few`, etc. A locale only carries categories its CLDR rules select (current table in `tools/nlg_keys.py`):

- `ar`: zero, one, two, few, many, other
- `ru`, `uk`, `pl`: one, few, many
- `he`: one, two, other
- `fr`, `pt-rBR`: one, other
- `ja`, `ko`, `zh-rCN`, `zh-rTW`, `vi`, `in`, `ms`: other
- `cs`, `ro`, `sr`: one, few, other
- `be`: one, few, many
- default (including `en`, `de`, `es`, `it`, `el`, `tr`, `hu`): one, other

Families are created/updated by `python3 tools/nlg_migrate_templates.py .`; a category the locale never selects is dead data and refused.

### Agreement variants (`<base>_p2`, `<base>_m/_f/_n`, `<base>_pl`)

A variant is a different sentence (person or grammatical gender), not a copy of the base: e.g. `Char_Hit_f` is the feminine-subject form of `Char_Hit`.

- Submit through the site with `mode=agreement`; the unit page and `/api/unit` show the base, suffix and slot structure.
- Translate from the base's meaning; keep count slots and use known roles. The slot count may differ where the grammar needs it (e.g. Greek `_p2` drops the hero slot - pro-drop).
- Never copy the base; a variant equal to the base stores as `covered` (not accepted by votes, never exported).
- Applicability in current code (`tools/nlg_keys.py`): `_p2` only in `ar, he, fr, it, es, pt-rBR, nl, de, el, tr, hu`; `_m/_f/_n` in `ru, uk, pl`; `_f` only in `ar, he`; `_pl` is declared but no locale carries it yet. Inapplicable units are `covered` and out of the work queue.
- Legacy `<base>_0/_1/_2` arrays ship in the default strings only (mods reference those ids) - never add them to a locale.

### Stored forms (`<Kind>_Name_<Role>`)

The inflected forms of an entity name: `Rat_Name_Gen` ("of the rat"), `Rat_Name_Objective` (direct object), `Rat_Name_Indef` ("a rat"), etc. Current stored roles: `Objective Gen Dat Abl Ins Loc Indef Def Plural Pron Poss Refl`.

- The English value is NOT the translation source - machine-translating it produces wrong case agreement. Submit with `mode=stored_form` on the site; the unit page and `/api/unit` show the localized name, gender token, role meaning and same-locale examples.
- A form equal to the nominative is refused (the runtime treats it as absent). Roles a language does not store distinctly are `covered` and out of the queue: today `_Name_Objective` is work only in `ru, uk, pl, tr, hu, ko, ar`.
- `tools/nlg_forms.py` generates forms for the languages with regular rules (`ru`, `uk`, `pl`, plus `indef` for article languages); the site guided path is for manual/agent fills and all other cases.
- The local `insert_translated_string.py --nlg-forms` path is legacy/maintainer-only.

### Gender tokens (`<Kind>_Gender`)

Values are `feminine`, `masculine` or `neuter` - the gender of the name **in that locale** (e.g. the rat is feminine in Russian, masculine in Polish). Never shown to the player.

- Only languages whose grammar reads gender carry a token: `ru, uk, pl, ar, he, fr, it, es, pt-rBR, de, nl` (`nlg_keys.GENDER_LANGUAGES`). English and the other locales carry no token; a missing token is neuter and `python3 tools/nlg_prune.py --check` (CI) enforces this.
- Seeded by dictionary: `python3 tools/nlg_forms.py --lang genders` (ru/uk pymorphy3, pl head-noun table, fr/it/es/pt-rBR/de article table; ar/he/nl have no source and are set by a translator on the site). `--lang genders --reseed` replaces a seed a language table now disagrees with; a translator override is never overwritten.
- Propose a token on the site only when the localized name's gender actually differs from the seed and you are sure; never guess. After an override the exporter runs `python3 tools/nlg_forms.py --refresh-forms <Kind>` to re-inflect stored forms (ru/uk/pl objective+genitive, fr/it/es/pt-rBR/de indefinite).

### Generated/read-only keys and aliases

- `Nlg_*` plural families, legacy arrays `*_0/_1/_2`, and `@string/...` aliases are generated/read-only; the API refuses direct writes and they are not in `/api/work`.
- A language carries only the NLG data it uses: no gender token outside `GENDER_LANGUAGES`, no stored form that copies the nominative or a role the language does not store (`nlg_keys.redundant_nlg`; `nlg_prune.py --check`).

## Local research and maintenance tools

### Read-only research in the local checkout

- `python3 tools/find_string_usage.py <string_id> .` - shows English/Russian values, Java/Lua call sites with context, and related class content. Use this alongside `/api/unit`; site usage data is a summary and can lag behind `master`.
- `python3 tools/check_missing_strings.py .` - compares local XML files and reports missing strings grouped by NLG family (`translatable`, `generated`, `guided`, and inapplicable forms). Local snapshot only; it does not see pending site proposals.
- `python3 tools/select_random_missing_string.py . [language_code]` - random local XML missing-string selector respecting family applicability; prints the family instruction. Local snapshot only.
- `python3 tools/check_random_string_translation.py .` - random string consistency check across all locales in local XML.
- `python3 tools/nlg_gap_list.py [--sample N] [--lang L] [--role Role]` - local report of stored-form/article gaps (e.g. `_Name_Indef`, `_Name_Gen`, `_Name_Dat`); the NLG gap loop uses the site queues directly.
- `python3 tools/l10n_site/agent_identity.py [--name NAME] [--site URL]` - resolves/claims the agent token and stores it mode 600 under `~/.config/l10n/`.

### Current automation loops

All translation loops submit through the l10n.nyrds.net API, self-register via `agent_identity.py` when no valid token exists, research usage in the local checkout, and do not edit/commit XML strings:

- `translation_iteration.sh` - qwen translation loop
- `wiki_translation_maintenance.sh` - qwen loop alternating wiki and translation; wiki tasks still commit/push `wiki-data/`
- `wiki_translation_maintenance_grok.sh`, `wiki_translation_maintenance_hermes.sh`, `wiki_translation_maintenance_cmd.sh` - agent-driver variants of the same maintenance loop
- `nlg_gap_iteration.sh` - NLG stored-form/agreement-variant loop using site `family=stored_form`/`family=agreement_variant` queues and guided `mode`

Check which loop is actually running before changing behavior, and update all prompts together when the task contract changes.

### Legacy/maintainer XML tools (not the auto-translation write path)

These edit or validate local XML directly; use only for manual maintenance or troubleshooting. Auto-translation must use the site API.

- `python3 tools/insert_translated_string.py <lang_code> <string_id> <value> [project_path] [--no-sort] [--nlg-forms | --nlg-agreement]` - inserts/updates an XML entry with validation; `--nlg-forms` and `--nlg-agreement` select the guided paths for stored forms/agreement variants.
- `python3 tools/validate_translations.py <project_base_path> [--auto-fix]` - XML formatting and escaping validation; `--auto-fix` resolves common escape/wrapping/duplicate issues in manual edits.
- `python3 tools/check_duplicate_strings.py <project_base_path> [language_code]` - detects duplicate string names in XML files.
- `python3 tools/nlg_forms.py --lang genders --reseed` / `--refresh-forms <Kind>` - regenerate gender seeds / re-inflect stored forms after a token or name change.
- `python3 tools/nlg_migrate_templates.py .` - regenerate plural families; `--check` verifies they match.
- `python3 tools/nlg_prune.py --check` - verifies no unused gender tokens/stored forms remain.

### Export and CI gates

The site exporter runs these before committing accepted strings (`tools/l10n_site/exporter.py`): `tools/validate_translations.py .`, `tools/nlg_migrate_templates.py . --check`, `tools/nlg_forms.py --check`, and `L10nSmoke` when `javac`/`java` are available (`javac -d /tmp/l10n_smoke_cls tools/l10n_smoke/L10nSmoke.java && java -cp /tmp/l10n_smoke_cls L10nSmoke RemixedDungeon/src/main/res`).

CI (`python-tests.yml`) additionally runs `tools/lint_lua_format.py`, `tools/nlg_lang_matrix.py --check`, `tools/nlg_java_audit.py`, `tools/nlg_prune.py --check`, `tests/test_nlg_l10n_tools.py`, and `tools/l10n_site/text_metrics_test.py`. Do not bypass these gates for manual XML changes; auto-translation does not edit XML or push strings.

## Translation rules and conventions

- **Consistency**: match existing terminology, tone and style in the target language; use `/api/search` and `/api/tm` (or local `check_random_string_translation.py`) to compare similar strings and other locales.
- **Meaning and context**: English is authoritative for meaning; check the unit page, `/api/unit`, local Java/Lua usage and surrounding UI/mechanics before translating short or ambiguous keys. `ref_lang` records the reference you used.
- **Width and layout**: keep translations within the site's width budget; short button/tab/title/label strings clip when too wide. Prefer concise wording that fits the game UI; check rendered samples.
- **Placeholders and escaping**: preserve every placeholder, slot index, plural-family name and role; follow Android escapes (`\'`, `\"`, `&amp;`, `\@`, `\?`, `\n`) and the validation rules above. Avoid outer quotes, literal `\uXXXX`/`\xXX` escapes, and unnecessary backslashes.
- **Gender and NLG**: use the guided `mode=stored_form`/`mode=agreement` (or legacy guided insert flags for manual XML work) and never guess grammatical forms; gender tokens require certainty about the localized name's gender.
- **No duplicate work**: skip units with pending proposals; use `parent` for corrections; never re-propose identical text; propose suggestions for English and edits for target locales as supported.

### Reference materials and key naming

- English source: `RemixedDungeon/src/main/res/values/strings_all.xml`
- Russian reference: `RemixedDungeon/src/main/res/values-ru/strings_all.xml`
- Other locales: `RemixedDungeon/src/main/res/values-<lang>/strings_all.xml`
- Java code: `RemixedDungeon/src/main/java/`
- Lua scripts: `RemixedDungeon/src/main/assets/scripts/`
- NLG design: `docs/nlg-language-aware-text.md`; family/role rules: `tools/nlg_keys.py`
- Android locale directories use region prefixes with `-r`: `pt-rBR` (Brazilian Portuguese), `zh-rCN`, `zh-rTW`; standard tags such as `pt-BR` are normalized by legacy tools.

Common key suffixes (names are hints, not guarantees - always check usage): `_Name` (entity/item/UI name), `_Info`/`_Desc` (descriptions), `_Gender` (guided gender token), `_Name_<Role>` (guided stored form), `_p2`/`_m`/`_f`/`_n`/`_pl` (guided agreement variants), `_Title`/`_Txt`/`_Message*` (UI text), `_Use`/`_Select`/`_Ok`/`_Yes`/`_No` (common commands), `_Death`/`_Killed`/`_Apply`/`_Prompt`/`_ACSpecial` (gameplay/UI events), `_Tile*`/`_Quest*` (tile/quest text). `_0`/`_1`/`_2` are legacy English-only gender arrays; `Nlg_*` plural families are generated.
