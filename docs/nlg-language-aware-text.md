# Language aware non-static text (NLG layer)

Most text in Remixed Dungeon is a static string per language. This is about the
rest: sentences the game **assembles at run time** from translated pieces, where
grammar can break — a combat log line, a weapon description with numbers, an item
name in a sentence.

Runtime: `com.watabou.pixeldungeon.utils.Nlg`. No dependencies, no reflection,
works on Android, desktop, headless and TeaVM. Tracking issue: bd nrm6, branch
`nlg-language-aware`. Design discussion and cross-checks:
<https://manifold.nyrds.net/a/rpd-nlg-layer>, <https://manifold.nyrds.net/a/rpd-nlg-research>.

## What a template can do

Any string resource may be a template. `Utils.format` picks the path by content:
a string with a `{` is rendered as a slot template, anything else goes through
printf exactly as before. Every existing call site is therefore compatible.

| Slot | Meaning | Example |
|---|---|---|
| `{0}` | the argument as is | `{0} hit {1}` |
| `{1:obj}` | the argument in a grammatical role | `{0} ударил {1:obj}` |
| `{0:#Nlg_Points}` | a count with the right plural form | `… is {0:#Nlg_Points} per hit.` |

Roles in use: `obj` (direct object), `gen` ("of"), `dat`, `abl` ("from"), `loc`;
Korean adds `subj` and `topic` (particles). A role on a plain string is ignored
except for the rule languages below.

Entry points:

- `Nlg.msg("Char_Hit", gender, attacker, target)` — the `_0/_1/_2` gender variant.
- `Nlg.format(template, args...)`, `Nlg.plural("Family", n, args...)`.
- `Utils.format(...)` — unchanged signature, slot aware.
- Lua: `RPD.format(id, ...)` renders slot templates through the same layer.

## Where a form comes from

Pass the **entity** (`Char`, `Item` — anything implementing `Nlg.Formed`), not
`getName()`. The form is resolved in this order:

1. A stored form: `<Kind>_Name_<Role>` (`Rat_Name_Gen`). `obj` uses the legacy
   `<Kind>_Name_Objective`. A class definition may name its own key with
   `"name_<role>"`.
2. A stored form equal to the plain name counts as "not provided".
3. The regular rules of the current language, in `Nlg.inflect`:
   Turkish (vowel harmony, final consonant softening), Hungarian
   (accusative/dative/ablative), Korean (particles by final syllable).
4. Otherwise the nominative.

Languages that commit to a stored form for every role: **ru, uk, pl**
(`Nlg.storesForms`). German names are used without an article, so the nominative
is accepted everywhere.

## Data

- `tools/nlg_migrate_templates.py` converts messages to slot templates, locale by
  locale, idempotently. `--check` fails while anything is unconverted or a count
  slot lacks its plural families.
- `tools/nlg_forms.py` generates the stored forms:
  - `--lang ru | uk` genitives with pymorphy3 (`pip install pymorphy3
    pymorphy3-dicts-uk`), manual tables for compounds and dictionary misses.
  - `--lang pl` accusative and genitive from a hand table of head nouns plus
    adjective rules.
  - `--lang items` item accusatives for ru/uk (only where they differ from the
    nominative).
  - `--check` fails only for languages declared complete (`COMPLETE`).
- Plural families: `Nlg_<Family>_<category>` with the CLDR categories of the
  language (`Nlg_Points_one/_few/_many`, `Nlg_Points_one/_other`…).
- Regenerate the desktop/headless string JSON with `python3 make_json.py` in
  `RemixedDungeonDesktop` after changing strings.

Only `en` and `ru` ship in full; other locales are slimmed to the menu
(`tools/min_locale.py`). `RPD_FULL_LOCALES=1` makes the generators emit every
locale in full, `RPD_L10N_DIR` redirects their output — used by the sweep.

## Audit

- `/debug/nlg_sweep?kinds=A,B,…` renders every converted message with every
  kind in the **live** language: leftover slots, missing forms, and every count
  slot for 0, 1, 2, 3, 5, 11, 21, 22, 25, 100, 101.
- `tests/http_api/test_nlg.py` switches the headless build through the 22
  languages and runs the sweep, then checks the Lua side. Fails on any hard
  finding; hard means a role a language promises to store (ru/uk/pl) is missing.
  In CI (`python-tests.yml`).

```
RPD_HEADLESS_JAR=$PWD/RemixedDungeonHeadless/build/libs/RemixedDungeon-Headless.jar \
  python3 tests/http_api/test_nlg.py --port 11007 [--langs en,ru,pl]
```

## Covered, and what is not

Converted to templates in all 22 locales: `Char_Hit`, `Char_Defeat`, `Char_Kill`,
`Char_Stole`, `Mob_Attacking`, `WandOfTeleportation_Info1`,
`ScrollOfTeleportation_NoTeleport2`, `ScrollOfTeleportation_Teleport2`; count
sentences (weapon and armor info, combo, movie theatre) in 13 languages.

Item and character **descriptions** are static strings per kind; the info panel
joins whole sentences, which is safe. Item names are now passed as entities into
those sentences, so a language can request a case form there.

Not done:

- Italian and Spanish object pronouns precede the verb ("ti colpisce"); a slot
  template cannot reorder. The Spanish hero is handled through `al héroe`.
- Some Arabic and Greek mob names are untranslated in the source files.
- Generated names (enchanted items, affixes) have no forms.
- Gender variants are still indexed 0/1/2 (neuter/masculine/feminine); languages
  with another inventory copy one form, which is correct for them today.
- Only ru/uk/pl item names decline; the Polish generator covers beings, not items.
