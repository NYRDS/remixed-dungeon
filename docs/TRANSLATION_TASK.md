# Localization (l10n) Task Guide for Remixed Dungeon

This guide explains how to identify and fill in missing localization strings in Remixed Dungeon, using English, Russian, and code as references.

> **Auto-translation writes go through the site.** The source of truth for translations is **https://l10n.nyrds.net**. Automated agents (and human translators) select work from `/api/work`, read context from `/api/unit`, preview with `/api/propose?...&dry_run=1`, and submit through the same `/api/propose` endpoint. Do **not** edit `RemixedDungeon/src/main/res/values-*/strings_all.xml` directly, do not use `tools/insert_translated_string.py` for translation writes, and do not commit or push string changes: the site's exporter writes accepted translations back to git. Read `https://l10n.nyrds.net/AGENTS.md` and `https://l10n.nyrds.net/llms.txt` for the full agent contract. The local XML tools below remain useful for read-only inspection, maintenance and troubleshooting.

## Overview

Remixed Dungeon uses Android's string resource system for localization. The XML files in `RemixedDungeon/src/main/res/values*/strings_all.xml` are the game's shipped form; the **source of truth for translations is https://l10n.nyrds.net**, and accepted site translations are exported into those XML files by the site exporter. Do not edit the XML files directly for translation work. The English strings are in `values/strings_all.xml`, and localized versions are in directories like `values-ru/strings_all.xml`, `values-es/strings_all.xml`, etc.

## Localization Directory Structure

Localization files are organized in the Android resource directory structure:
- `RemixedDungeon/src/main/res/values/strings_all.xml` - English (default) strings
- `RemixedDungeon/src/main/res/values-ru/strings_all.xml` - Russian strings
- `RemixedDungeon/src/main/res/values-es/strings_all.xml` - Spanish strings
- `RemixedDungeon/src/main/res/values-[lang-code]/strings_all.xml` - Other language strings

Each language-specific directory follows the Android resource naming convention where `lang-code` is the ISO language code (e.g., `ru`, `es`, `fr`) or Android-specific format (e.g., `pt-rBR` for Brazilian Portuguese, `zh-rTW` for Traditional Chinese, `zh-rCN` for Simplified Chinese). The 'r' prefix is Android's convention for country/region-specific variants.

## Available Localization Tools (read-only research / legacy maintenance)

> These scripts read or validate the XML files in this repo. They do not see pending site proposals and are **not** the auto-translation write path; use the l10n.nyrds.net API below for work selection and writes. They **are** still meant for researching string usage and code context in the local checkout alongside the site: run `tools/find_string_usage.py`, read the Java/Lua call sites and existing translations yourself. `tools/insert_translated_string.py` is maintainer/legacy only and must not be used by the auto-translation task.

### 1. check_missing_strings.py
- **Purpose**: Identifies missing strings in localizations by comparing them against the English strings_all.xml file
- **Usage**: `python3 tools/check_missing_strings.py <project_base_path>`
- **Output**: Lists missing strings per language and provides a summary

### 2. find_string_usage.py
- **Purpose**: Finds English and Russian values for a given string ID and shows its usage in Java and Lua code with context
- **Usage**: `python3 tools/find_string_usage.py <string_id> [project_base_path]`
- **Output**: Shows string values in English and Russian, code usage, and related class content

### 3. select_random_missing_string.py
- **Purpose**: Randomly selects a string ID that is present in English but missing in one of the other languages
- **Usage**: `python3 tools/select_random_missing_string.py <project_base_path> [target_language_code]`
- **Output**: Shows which language is missing the string and provides the English value as reference

### 4. insert_translated_string.py
- **Purpose**: Inserts translated strings into localization XML files with validation
- **Usage**: `python3 tools/insert_translated_string.py <lang_code> <string_id> <string_value> [project_base_path] [--no-sort]`
- **Features**:
  - Enforces rules for `_Gender` suffix (only lowercase values: feminine, masculine, neuter)
  - Creates new localization files if they don't exist
  - Updates existing strings if they already exist in the file
  - Sorts strings alphabetically by name (unless `--no-sort` is specified)
  - Provides proper XML formatting
  - Supports both standard and Android resource language code formats (e.g., 'pt-BR', 'pt-rBR', 'zh-rTW')

### 5. check_random_string_translation.py
- **Purpose**: Selects a random string ID and checks its translations across all languages
- **Usage**: `python3 tools/check_random_string_translation.py <project_base_path>`
- **Output**: Shows the translation of a randomly selected string across all available languages

### 6. validate_translations.py
- **Purpose**: Validates that translated strings are properly formatted and saved in XML files
- **Usage**: `python3 tools/validate_translations.py <project_base_path>`
- **Features**:
  - Checks for malformed XML
  - Validates gender values (must be feminine, masculine, or neuter)
  - Checks for unescaped special characters
  - Provides validation report for all localization files

## Auto-translation through l10n.nyrds.net (required path)

The site is the source of truth. All translation work from the automated loops goes through its API; the site validates, records variants, accepts edits/votes and exports accepted state to git.

### Authentication and self-registration

Use an agent identity token in the `X-L10n-Token` HTTP header. Resolve it in this order:

1. `L10N_TOKEN` environment variable, if non-empty;
2. `~/.config/l10n/token` (mode 600), used by the loops when `L10N_TOKEN` is unset;
3. otherwise claim a new agent identity by running:

   ```bash
   python3 tools/l10n_site/agent_identity.py
   ```

   The helper validates an existing token or calls `GET /api/identity?name=<name>` (default name `agent-<host>-<random>`; pass `--name <name>` or set `L10N_AGENT_NAME` to choose one), saves the token and recovery token under `~/.config/l10n/` with mode 600, and prints only the identity name and standing. It never prints a token. Use the stored file for API calls, for example `X-L10n-Token: $(tr -d '\r\n' < ~/.config/l10n/token)`. Never print, log or commit the token.

If registration fails (name conflict, rate limit, network error), stop and report it. Newly claimed identities are `pending`: they can propose and vote, and their proposals wait in moderation until their first review. Base URL: `https://l10n.nyrds.net`. If a response stalls on the direct path, retry through the documented proxy (`https_proxy` and `http_proxy` = `http://192.168.55.75:3128`).

### The loop

1. **Choose work** — `GET /api/work?lang=<locale>&status=missing&limit=50&ref=ru` (add `family=plain`, `family=template`, `family=stored_form`, `family=agreement_variant`, ... to narrow). Each unit carries `pending`: skip units with pending proposals rather than duplicating them. Use `offset` with `total`/`has_more` to paginate.
2. **Read the unit and research local usage** — `GET /api/unit?key=<key>&lang=<locale>&ref=ru`: English source, reference language, usage call sites, game context, rendered samples, width budget, existing variants and guided NLG data (base/role for stored forms and agreement variants). Also inspect the local checkout yourself: pull `master`, run `python3 tools/find_string_usage.py <key> .` and read the Java/Lua call sites, surrounding code/UI and related translations. The site usage index is a summary and may lag behind `master`; use the local checkout for code context and still submit through the site API. Optional helpers: `GET /api/tm?q=&lang=&fuzzy=1` and `GET /api/suggest?key=&lang=`.
3. **Translate** — preserve printf placeholders (`%1$s`, `%d`) and slot-template placeholders (`{0}`, `{1:obj}`, `{0:#Nlg_Points}`) and plural-family names; never convert a template to printf or back. Follow the key-family rules below.
4. **Preview free** — `GET /api/propose?key=<key>&lang=<locale>&text=<url-encoded>&ref_lang=ru&kind=edit&dry_run=1&request_id=<unique>`. Use `curl -G --data-urlencode 'text=...'` and the token header. `dry_run=1` costs no propose budget and returns the validation report (errors, warnings, budget). Iterate until the report is clean. A dry run does not consume `request_id`: reuse the same id for the real submit.
5. **Submit** — call the same URL without `dry_run=1` (same `request_id`). A clean `kind=edit` from a vetted identity is accepted on save; from a pending identity it is stored as a suggestion and waits in moderation. English takes suggestions only (`kind=suggestion`, no `edit`). Retries with the same `request_id` return the original answer with `"replay": true`.
6. **Skip / avoid duplicates** — if `dry_run` reports `duplicate_of` or existing variants, do not re-propose the same text: vote on or reference the existing variant and report it. Respect the `propose` rate limit: 30 real submits/hour per identity; stop on `429` and report `retry_after`/`rate.remaining`.
7. **Spot-check** — use `GET /api/search?q=&lang=` or `GET /api/tm` to check consistency of a few existing translations; report issues or propose a challenger with `parent=<existing variant hash>` instead of overwriting.
8. **Do not commit or push** — accepted translations reach git through `tools/l10n_site/exporter.py`; the site is the source of truth. Do not edit `values*/strings_all.xml` directly.

### NLG families on the site

- **stored_form** (`<Kind>_Name_<Role>`) — submit with `mode=stored_form`; read the guided context on the unit page (`/unit?key=...&lang=...`) or `/api/unit`: localized name, gender token, role meaning, same-locale examples. Never machine-translate the English name into a stored form; a form equal to the nominative is refused. Roles the language does not store are `covered` and out of the queue.
- **agreement_variant** (`<base>_p2/_m/_f/_n`) — submit with `mode=agreement`; translate from the base meaning, keep the slot structure; never copy the base; a variant equal to the base stores as `covered`.
- **gender_token** (`<Kind>_Gender`) — never shown to the player; propose only when the localized name's gender actually differs from the seed and you are sure (per `/AGENTS.md`), else skip. Do not guess.
- **plural families** (`Nlg_*_*`), **legacy arrays** (`*_0/_1/_2`) and aliases are generated/read-only; they are not in the work queue and the API refuses direct writes.
- **slot templates / printf** — follow the "Slot Templates and NLG Keys" section below; the dry-run report names slot/printf errors.

### Curl example

```bash
# once (or when the stored token is missing): claim and store an agent identity
python3 tools/l10n_site/agent_identity.py
export L10N_TOKEN="$(tr -d '\r\n' < "$HOME/.config/l10n/token")"
BASE=https://l10n.nyrds.net
# 1. preview (free)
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
# 2. real submit: the same call without dry_run=1 and with the same request_id
```

## Identifying Missing Strings

> For auto-translation use `GET /api/work?...` above; the scripts below read local XML and do not know pending site proposals.

### Method 1: Using the Missing Strings Script

I've created a script to automatically identify missing strings in localizations:

**Script location:** `tools/check_missing_strings.py`

**Usage:**
```bash
python3 tools/check_missing_strings.py /path/to/remixed-dungeon
```

This script will:
- Extract all string names from the English `strings_all.xml` file
- Compare with each localized `strings_all.xml` file
- Report which strings are missing in each localization
- Provide a summary of missing strings per language

### Method 2: Manual Comparison

You can also manually compare the English and localized string files:
- English: `RemixedDungeon/src/main/res/values/strings_all.xml`
- Russian: `RemixedDungeon/src/main/res/values-ru/strings_all.xml`
- Other languages: `RemixedDungeon/src/main/res/values-[lang-code]/strings_all.xml`

### Method 3: Random Missing String Selector

I've created an additional script to randomly select a string ID that is present in English but missing in one of the other languages:

**Script location:** `tools/select_random_missing_string.py`

**Usage:**
```bash
python3 tools/select_random_missing_string.py /path/to/remixed-dungeon        # Random from any language
python3 tools/select_random_missing_string.py /path/to/remixed-dungeon ru    # Random from Russian only
```

This script will:
- Identify all strings present in English but missing in other languages
- Randomly select one missing string
- Show which language is missing the string and provide the English value as reference

### Method 4: Check Random String Translation Across Languages

I've created an additional script to select a random string ID and check its translations across all languages:

**Script location:** `tools/check_random_string_translation.py`

**Usage:**
```bash
python3 tools/check_random_string_translation.py /path/to/remixed-dungeon
```

This script will:
- Select a random string ID from the available strings
- Show the translation of that string across all available languages
- Highlight any missing translations with "[MISSING]" markers
- Help verify consistency of translations across languages

## Filling in Missing Strings

### Step 1: Find the Missing String ID

From the script output or manual comparison, identify the string ID that's missing in the target language.

### Step 2: Understand the Context

For site work use `GET /api/unit?key=<key>&lang=<locale>&ref=ru` (usage sites, game context, rendered samples, width budget and guided data are included). In addition, research the string in the local checkout yourself: run the local usage script and inspect the Java/Lua call sites, surrounding code/UI and existing translations (the site context is a summary and may lag behind `master`). Do not write local XML; submit through the site API.

**Script location:** `tools/find_string_usage.py`

**Usage:**
```bash
python3 tools/find_string_usage.py <string_id> /path/to/remixed-dungeon
```

This script will:
- Show the English and Russian values for the string ID
- Find where the string is used in Java and Lua code with context
- If the string follows the format "Entity_Something", search for and include the content of the corresponding Java class

### Step 3: Translate Based on Context

When translating, consider:

1. **English value**: Use as the primary reference for meaning
2. **Russian value**: Use as a secondary reference for context and translation approach
3. **Code context**: Understand how the string is used to ensure appropriate translation
4. **Game context**: Consider the game mechanics and terminology

### Step 4: Submit the Translation through l10n.nyrds.net

Do not insert into XML. Use `GET /api/propose?...&dry_run=1` first, resolve findings, then submit the same call without `dry_run=1` as described above. The site records the variant, runs validation and, for a clean edit from a vetted identity, accepts it; the exporter writes accepted state to the XML files later. `tools/insert_translated_string.py` is maintainer/legacy only and is not used by auto-translation.

## Slot Templates and NLG Keys (language aware text)

Some strings are not static text: the game **assembles sentences at run time**
from templates and grammatical data (see `docs/nlg-language-aware-text.md`).
These key families exist, and each has its own write path — plain-text
insertion is refused by the site validator and by `tools/insert_translated_string.py`:

### 1. Slot templates (a `{n}` in the value)

A template addresses its arguments: `{0}` = argument as is, `{1:obj}` = the
argument in a grammatical role, `{0:#Nlg_Points}` = a count rendered by the
plural family `Nlg_Points_<category>`. A translation **keeps the same slots**:

- every index of the source must appear (`{0}`, `{1}`, ...) - the call site
  passes them in a fixed order; the ORDER of the words around them is free;
- a `{n:#Family}` count slot keeps the family name verbatim (`Nlg_Points`);
- the ROLES are the locale's grammar and are free to differ from English
  (ru asks `{2:gen}` where en keeps a bare `{2}` - "от атаки {2:gen}") - but
  a role must be one of the known ones: `obj gen dat abl loc ins indef def
  pron poss refl pl subj topic`;
- never convert a template into printf (`%1$s`) or the other way round -
  the format is decided by the mechanism, not by the translation;
- templates use **printf placeholders only in strings without slots** - if
  the source carries `{n}`, the translation carries `{n}` too.

### 2. Plural families (`Nlg_<Family>_<category>`)

Generated keys, never hand-translated: `Nlg_Points_one`, `Nlg_Points_few`,
`Nlg_Points_many`, ... A locale only carries the categories its CLDR rules
select (en: one/other; ru/uk: one/few/many; pl: one/few/many/other; ja/ko/
zh/vi/in/ms: other). The families are created and updated by
`python3 tools/nlg_migrate_templates.py .` — inserting them by hand is
refused (a category the locale never selects is dead data).

### 3. Agreement variants (`<base>_p2`, `<base>_m/_f/_n`, `<base>_pl`)

A variant is **a different sentence** (another person or grammatical gender),
not a copy of the base: `Char_Hit_f` is the feminine-subject form of
`Char_Hit`. Rules:

- translate from the base's MEANING, keeping its count slots and using known
  roles; the slot count may differ from the base where the grammar needs it
  (el drops the hero slot in `_p2` - Greek is pro-drop);
- submit with `mode=agreement` on the site (the unit page and `/api/unit`
  show the base, explain the suffix, and the validator refuses a copy of the
  base - a variant that only rewords the base is rejected); the local
  `insert_translated_string.py --nlg-agreement` path is legacy/maintainer only;
- a locale never adds a shape its grammar cannot carry: `_p2` only in
  ar, he, fr, it, es, pt-rBR, nl, de, el, tr, hu; `_pl` nowhere yet;
- the legacy `<base>_0/_1/_2` arrays ship in the default strings only (mods
  reference those ids) - never insert them into a locale.

### 4. Stored forms (`<Kind>_Name_<Role>`)

The inflected forms of an entity name: `Rat_Name_Gen` ("of the rat"),
`Rat_Name_Objective` (the direct object), `Rat_Name_Indef` ("a rat"), ... The
English value is NOT the source - machine-translating it produces a wrong
case that cannot agree with the localized name. Submit with `mode=stored_form`
on the site; the unit page and `/api/unit` show the kind's localized name,
its gender token, the role's meaning and same-locale examples, then validate
the result (a form equal to the nominative is refused - the runtime treats it
as absent). The complete languages ru/uk/pl are also generated by
`tools/nlg_forms.py` — prefer the generator for beings/items it covers; the
site guided path is for the rest. The local `insert_translated_string.py
--nlg-forms` path is legacy/maintainer only.

### 5. Gender tokens (`<Kind>_Gender`)

Tokens `feminine`/`masculine`/`neuter`: the gender of the name **in that
locale** - languages differ (the rat is feminine in Russian, masculine in
Polish). Never shown to the player. An entity tag, not a translation: only
the languages whose grammar reads a gender carry it at all (ru, uk, pl, ar,
he, fr, it, es, pt-BR, de, nl - `nlg_keys.GENDER_LANGUAGES`). The other
locales, English among them, hold no token - a missing one is neuter and
`tools/nlg_prune.py --check` (CI) keeps it that way.

Seeded by a dictionary, overridable by a translator (Mike ruling 2026-12-26):

- the seed: `tools/nlg_forms.py --lang genders` - ru/uk from the pymorphy3 tag
  of the head noun, pl from the head-noun table, fr/it/es/pt-BR/de from the
  article table `INDEF_GENDERS`; ar/he/nl have no source, a translator sets
  theirs on the site. `--lang genders --reseed` also replaces a seed the
  language's table now disagrees with.
- the override: on the l10n site, the unit page offers the three tokens. A
  token that differs from en is never touched by the generator again.
- after an override the name's stored forms are re-inflected: the exporter
  runs `tools/nlg_forms.py --refresh-forms <Kind>` (ru/uk/pl objective +
  genitive, the fr/it/es/pt-BR/de indefinite article); run it by hand after a
  manual edit of a token.

### Export / maintainer gates (not for auto-translation)

The site exporter and maintainers run these before export/commit; the
auto-translation task must not edit XML or commit/push strings. A commit that
fails one of these breaks master (the l10n bot's commits are reverted
otherwise):

```
python3 tools/lint_lua_format.py
python3 tools/nlg_migrate_templates.py . --check
python3 tools/nlg_forms.py --check
python3 tools/validate_translations.py .
java -cp /tmp/l10n_smoke_cls L10nSmoke RemixedDungeon/src/main/res   # if javac available:
#   javac -d /tmp/l10n_smoke_cls tools/l10n_smoke/L10nSmoke.java && java -cp /tmp/l10n_smoke_cls L10nSmoke RemixedDungeon/src/main/res
```

Never hand-write `Nlg_*` family keys, `<Kind>_Name_<Role>` forms,
`<base>_p2/_m/_f/_n/_0/_1/_2` variants, or `<Kind>_Gender` tokens from a
translation of another locale - each has its own path above.

## Best Practices for Translation

### Consistency
- Maintain consistency with existing translations
- Use the same terminology throughout the game
- Follow the style of existing translations in the target language

### Context Awareness
- Consider where the string appears in the game (UI, dialog, description)
- Ensure the translation fits the space constraints
- Maintain the tone appropriate for a roguelike game

### Special Characters
- Be careful with special characters that might have meaning in XML
- Use appropriate escape sequences if needed
- Preserve formatting placeholders like `%1$s`, `%d`, etc.
- Avoid wrapping entire string content with quotes (e.g., `"This is text"` should be `This is text`)
- For quotes within strings, use `\"` to escape them
- Note: `&quot;` should be treated as an error and replaced with `\"` during validation

### Gender Values
- For strings with IDs ending in `_Gender`, only specific lowercase values are allowed:
  - `feminine`
  - `masculine`
  - `neuter`
- On the site, use the guided token picker; the validation report refuses any other values (including uppercase variants). The local `insert_translated_string.py` tool enforces the same rule.
- This ensures consistency across all language translations for grammatical gender

### Cultural Adaptation
- Adapt cultural references appropriately for the target language
- Consider if direct translation makes sense in the target culture

## Example Workflow (site API)

1. **Choose work on the site:**
   ```bash
   curl -sS -H "X-L10n-Token: $L10N_TOKEN" \
     "https://l10n.nyrds.net/api/work?lang=de&status=missing&limit=50&ref=ru"
   ```
   This shows that `WndJournal_Levels` is missing in the German translation.

2. **Read the unit context and local usage:**
   ```bash
   curl -sS -H "X-L10n-Token: $L10N_TOKEN" \
     "https://l10n.nyrds.net/api/unit?key=WndJournal_Levels&lang=de&ref=ru"
   python3 tools/find_string_usage.py WndJournal_Levels .
   ```
   This shows:
   - English: "Levels"
   - Russian: "Уровни"
   - Usage sites, game context, rendered samples and width budget
   - Local Java/Lua call sites and surrounding UI code to verify the meaning yourself

3. **Translate and preview for free:**
   ```bash
   curl -sS -G -H "X-L10n-Token: $L10N_TOKEN" \
     --data-urlencode "key=WndJournal_Levels" \
     --data-urlencode "lang=de" \
     --data-urlencode "text=Ebenen" \
     --data-urlencode "ref_lang=ru" \
     --data-urlencode "kind=edit" \
     --data-urlencode "dry_run=1" \
     --data-urlencode "request_id=auto-de-WndJournal_Levels-1" \
     "https://l10n.nyrds.net/api/propose"
   ```

4. **Submit** by repeating the same request without `dry_run=1` and with the same `request_id`. Do not edit XML or push; the site exporter handles git.

### Translation Iteration Scripts

#### translation_iteration.sh
- Runs automated translation tasks in a loop with 1-hour intervals
- Translation runs submit through the l10n.nyrds.net API; they do not commit or push string changes (the site exporter writes accepted translations to git)

#### wiki_translation_maintenance.sh
- Combined maintenance loop (repo root) that randomly alternates between wiki and translation tasks
- Runs each task via a `qwen -y` agent, sleeps 1 hour between iterations; wiki tasks still commit/push wiki-data, translation tasks write only to l10n.nyrds.net
- Sibling variants exist (`wiki_translation_maintenance_grok.sh`, `wiki_translation_maintenance_hermes.sh`, `wiki_translation_maintenance_cmd.sh`, `wiki_iteration.sh`, `translation_iteration.sh`, `nlg_gap_iteration.sh`) — check which is actually in use before changing behavior

## Reference Materials

### English Strings
- Location: `RemixedDungeon/src/main/res/values/strings_all.xml`
- Contains all original English strings

### Russian Strings
- Location: `RemixedDungeon/src/main/res/values-ru/strings_all.xml`
- Contains Russian translations that can serve as reference

### Code Context
- Java files: `RemixedDungeon/src/main/java/`
- Lua files: `RemixedDungeon/src/main/assets/scripts/`
- Provides context for how strings are used in-game

## Quality Assurance

After proposing translations through the site:

1. **Check the dry-run report:** `error` findings refuse; `warning` findings store but block acceptance — fix them and re-run `dry_run=1`.
2. **Check context and budget:** use `/api/unit` (usage, rendered samples, width budget) and the dry-run budget finding.
3. **Verify submission:** confirm `stored`, variant status (`accepted` or `proposed`) and `rate.remaining`; report skipped units.
4. **Consistency check:** use `/api/search` or `/api/tm` for similar strings.
5. **Do not edit XML or run push gates:** the site exporter runs `tools/validate_translations.py` and the other export gates.

## Common Issues and Solutions

> These rules explain formatting findings returned by the site API. Fix the finding and re-run `dry_run=1`; for API writes send the string value with Android/XML escapes accepted by the validator (`\'`, `\"`, `&amp;`, `\@`, `\?`, `\n`; no outer quotes). `dry_run=1` reports `xml_escape` errors. Do not hand-edit XML for translation work. The local XML tools and auto-fix steps below are legacy/manual maintenance only.

### Language Code Format Issues
- **Problem**: Android uses specific resource naming conventions like `zh-rTW` (with 'r' prefix) rather than standard formats like `zh-TW`
- **Solution**: The `insert_translated_string.py` tool now supports both formats: standard (`pt-BR`) and Android-specific (`pt-rBR`, `zh-rTW`)

### Gender Value Issues
- **Problem**: Gender values must be in English and lowercase: `feminine`, `masculine`, `neuter`
- **Solution**: The validation script will catch non-compliant gender values and report them
- **Example**: `Spear_Gender` with value "中性" (Chinese for "neutral") should be "neuter"
- **Example**: `MercenaryNPC_Gender` with value "maskulin" (Indonesian for "masculine") should be "masculine"

### Special Character Issues
- **Problem**: Unescaped special characters like ampersands (&) can break XML parsing
- **Solution**: Use proper XML entities (`&amp;` instead of `&`, `&quot;` instead of `"`, etc.)
- **Note**: Apostrophes (') and quotes (") in non-English languages need to be properly escaped in XML using `\'` or `&apos;` and `&quot;` respectively

### Multiple Placeholders Issues
- **Problem**: Multiple `%s` placeholders without positional identifiers can cause Android build failures
- **Solution**: Use positional identifiers (`%1$s`, `%2$s`, etc.) for multiple placeholders - **printf strings only**: a string whose source carries slot placeholders (`{0}`, `{1:obj}`) is a slot template and keeps them (see "Slot Templates and NLG Keys" above); never mix the two formats
- **Example**: Instead of `"This %s is %s"`, use `"This %1$s is %2$s"` (printf string)
- **Important**: When translating strings with multiple placeholders, ensure the order matches the code usage. For example, if the code calls `Utils.format(R.string.MobAi_status, me.getName(), getTag())`, then `%1$s` should correspond to the mob name and `%2$s` to the status tag.

### Apostrophe Escaping Issues
- **Problem**: Apostrophes in contractions like `po'` (meaning "of" in some languages) need to be properly escaped
- **Solution**: Use `\'` to escape apostrophes that are not part of XML entities like `&apos;`
- **Example**: `Starò con te per un po'.` should be `Starò con te per un po\'.` (the apostrophe before the period needs escaping)
- **Note**: The validation and auto-fix tools now properly detect and fix this pattern

### XML Formatting Issues
- **Problem**: Improperly formatted XML strings can cause build failures
- **Common Issues**:
  - Unescaped apostrophes in any language (e.g., "l'objet" should be "l\'objet" or "l&apos;objet")
  - Unescaped quotes in any language
  - Malformed XML tags
  - Invalid Unicode escape sequences
- **Solution**: Fix the finding from the site `dry_run=1` report before submitting; for manual XML maintenance, validate the XML. The exporter runs the validation script before committing.

### Android-Specific String Resource Requirements
- **Problem**: Android has specific requirements for string resources that differ from standard XML
- **Solutions**:
  - Escape `@` symbols as `\@` when they appear in strings
  - Escape `?` symbols as `\?` when they appear at the beginning of strings
  - Properly format Unicode escapes as `\uXXXX` (4-digit hex codes)
  - Ensure all HTML-like tags within strings are properly closed
  - Handle whitespace correctly - if a string starts or ends with spaces, consider wrapping in quotes

### Android Build Issues
- **Problem**: Android builds can fail due to various localization issues:
  - Multiple substitutions in non-positional format (e.g., multiple `%s` without positional identifiers) - **THIS WILL CAUSE BUILD FAILURE**
  - Invalid unicode escape sequences (appearing as `{str}`) - **THIS WILL CAUSE BUILD FAILURE**
  - Malformed XML strings - **THIS WILL CAUSE BUILD FAILURE**
  - Duplicate string entries - **THIS WILL CAUSE BUILD FAILURE**
  - Unescaped special characters (apostrophes, quotes, ampersands) - **THIS WILL CAUSE BUILD FAILURE**
  - Improperly formatted Unicode escapes - **THIS WILL CAUSE BUILD FAILURE**
  - Unclosed HTML tags within strings - **THIS CAN CAUSE RUNTIME ERRORS**
- **Solution**:
  - Always use positional identifiers for multiple placeholders: `%1$s`, `%2$s`, etc.
  - Ensure all special characters are properly escaped in XML format
  - Submit through the site API and clear every `dry_run=1` finding (the exporter runs the validation gates before committing)
  - Test the Android build after adding new translations
  - Use the site API; its validator prevents these issues for auto-translation (locals `insert_translated_string.py` is legacy/maintainer only)

### Wrapped Quotes Issues
- **Problem**: Sometimes strings get wrapped with quotes in the XML (e.g., `<string name="example">"This text is wrapped"</string>`) - **THIS WILL CAUSE BUILD ISSUES**
- **Solution**:
  - Remove the outer quotes from the string content: `<string name="example">This text is wrapped</string>`
  - If you need quotes within the string content, use `\"` (preferred) or `&quot;` to escape them
  - The validation script will detect and auto-fix this issue when using `--auto-fix` option

### Validation Checklist (site dry_run does these; legacy/manual XML maintenance reference)

The site's `dry_run=1` runs the equivalent checks automatically before anything is stored. For manual XML maintenance only, ensure:
1. All apostrophes are properly escaped in any language using `\'` or `&apos;`
2. All quotes are properly escaped using `\"`
3. Multiple placeholders use positional identifiers (%1$s, %2$s, etc.)
4. Special characters are converted to proper XML entities
5. The XML file is well-formed and can be parsed without errors
6. Gender values are in English and lowercase (feminine, masculine, neuter)
7. The translated string maintains the same meaning and context as the original
8. Positional identifiers are used for all placeholders when there are multiple in a string
9. No invalid unicode escape sequences are present
10. All `@` symbols are escaped as `\@`
11. All `?` symbols at the beginning of strings are escaped as `\?`
12. Unicode escapes are properly formatted as `\uXXXX`
13. All HTML-like tags within strings are properly closed
14. Strings with leading/trailing spaces are handled correctly
15. Contractions with apostrophes (like `po'`) are properly escaped as `po\'`
16. Avoid wrapping entire string content with quotes (e.g., `"This is text"` should be `This is text`)
17. The auto-fix script has been run to address trivial escape issues: `python3 tools/validate_translations.py --auto-fix`

## Auto-Fix Functionality (legacy/manual XML maintenance only)

### Overview
Auto-translation must not use this; it submits the translation through the site API with the Android escapes the validator expects and fixes findings from `dry_run=1`. The project also includes an auto-fix functionality that automatically resolves common escape issues in localization files:

**Script location:** `tools/validate_translations.py`

**Usage:**
```bash
python3 tools/validate_translations.py /path/to/remixed-dungeon --auto-fix
```

### Issues Addressed by Auto-Fix
The auto-fix functionality addresses the following common issues:
- Unescaped apostrophes (e.g., `po'` becomes `po\'`)
- Unescaped quotes (e.g., `"` becomes `\"`) - now consistently uses `\"` notation
- Unescaped ampersands (e.g., `&` becomes `&amp;`)
- Unescaped @ symbols (e.g., `@` becomes `\@`)
- Unescaped ? symbols at the beginning of strings (e.g., `?` becomes `\?`)
- Invalid unicode escape sequences (e.g., `{str}` gets removed)
- Duplicate string entries (removes duplicates, keeps first occurrence)
- Strings with quotes wrapping entire content (e.g., `"This text"` becomes `This text`)

### Benefits
- Significantly reduces manual work required to fix common issues
- Ensures consistent formatting across all localization files
- Helps maintain Android buildability by preventing common XML parsing errors
- Automatically handles the `po'` apostrophe case and other contractions
- Automatically detects and fixes strings with quotes wrapping entire content
- Consistently applies `\"` notation for quote escaping throughout all files

### Workflow Integration (legacy/manual XML maintenance only)
1. Run the auto-fix script before committing changes: `python3 tools/validate_translations.py --auto-fix`
2. Review the changes made by the auto-fix script
3. Run the validation script again to ensure all issues are resolved: `python3 tools/validate_translations.py`
4. Test the Android build to confirm buildability

## Duplicate String Detection and Removal (legacy/manual XML maintenance only)

### Problem
Localization files can sometimes contain duplicate string entries, which cause Android build failures with errors like:
```
ERROR: .../strings_all.xml: Resource and asset merger: Found item String/[string_name] more than one time
```

### Detection Methods

#### Method 1: Using grep to find duplicate entries
```bash
# Find all duplicate string names in a localization file
grep -o 'name="[^"]*"' RemixedDungeon/src/main/res/values-[lang]/strings_all.xml | sort | uniq -d
```

#### Method 2: Using a dedicated script
The project includes a script to detect and report duplicate strings across all localization files:

**Script location:** `tools/check_duplicate_strings.py`

**Usage:**
```bash
python3 tools/check_duplicate_strings.py /path/to/remixed-dungeon [language_code]
```

This script will:
- Scan all string entries in the specified language's strings_all.xml file
- Identify and list any duplicate string names
- Report the line numbers where duplicates occur
- Support scanning all languages if no language code is specified

### Removal Process

#### Manual Removal
1. Identify the duplicate strings using one of the detection methods above
2. Open the localization file in an editor
3. Remove the duplicate entries, keeping only the correct/updated version
4. Verify the XML remains well-formed after removal
5. Test the build to ensure the issue is resolved

#### Automated Removal
For cases with many duplicates (like the Greek localization), manual removal is tedious. The auto-fix functionality in `validate_translations.py` now handles this automatically.

### Prevention
- Auto-translation writes through the site API (no direct XML entry, so no duplicate entries); the exporter runs validation before committing
- For manual XML maintenance, use `insert_translated_string.py` and run duplicate checks/`tools/validate_translations.py` before committing

## Common String Patterns

### UI Elements
- Prefixed with `Wnd` (window), `Btn` (button), `Lbl` (label), etc.
- Usually short, concise terms

### Game Entities
- Prefixed with entity type: `Mob_`, `Item_`, `Buff_`, `Spell_`, etc.
- Names and descriptions of game elements

### Game Mechanics
- Related to gameplay: `Health`, `Mana`, `Damage`, etc.
- Often appear in formulas or calculations

### Messages
- Feedback to player actions
- May contain formatting placeholders

## Common String ID Suffixes

Based on analysis of the strings_all.xml file, here are the most common suffixes used in Remixed Dungeon:

### Primary Suffixes (Most Frequent)
- `_Name` (439 occurrences): The primary name of an entity, item, or UI element
- `_Info` (308 occurrences): Descriptive information about an entity or item
- `_Gender` (161 occurrences): Grammatical gender of the entity name (masculine, feminine, neuter)
- `_Desc` (144 occurrences): Detailed description of an entity or item
- `_Name_Objective` (113 occurrences): The name of an entity in objective case (for grammatical purposes)

### Secondary Suffixes
- `_Info1`, `_Info2`, `_Info3`, `_Info4`: Additional or alternative information strings
- `_Title` (21 occurrences): Title for windows, sections, or UI elements
- `_Defense`: Defense-related text for entities
- `_Txt`: General text content
- `_Name_0`, `_Name_1`, `_Name_2`: Multiple name variations for the same entity
- `_Message`, `_Message1`, `_Message2`, `_Message3`: Message text for various purposes
- `_Death`: Text displayed when an entity dies
- `_ACSpecial`: Special action button text for entities
- `_TileWater`, `_TileGrass`, `_TileHighGrass`: Text related to specific tile types
- `_TileDesc*`: Descriptive text for various tile types (e.g., `_TileDescDeco`, `_TileDescStatue`)
- `_Killed`: Text when an entity is killed
- `_Prompt`: Prompt text for user input
- `_Apply`: Text for apply or use actions
- `_Quest_End`, `_Quest_Reminder`: Quest-related text
- `_Use`: Use action text
- `_Select`: Select action text
- `_Ok`, `_Yes`, `_No`: Common response buttons
- `_Taste`: Text related to tasting items
- `_LooksBetter`: Text for appearance improvements

### UI-Specific Suffixes
- `_title` (lowercase): Usually for window or section titles
- `_text` (lowercase): General text content in UI
- `_name` (lowercase): Name fields in UI
- `_desc` (lowercase): Description fields in UI
- `_InvTitle`: Inventory-related titles

These suffixes help translators understand the purpose of each string and maintain consistency in translation. When translating, consider the suffix to understand the context and grammatical role of the string in the game.

This guide should help translators effectively identify and fill in missing localization strings while maintaining consistency and quality throughout the Remixed Dungeon localization effort.