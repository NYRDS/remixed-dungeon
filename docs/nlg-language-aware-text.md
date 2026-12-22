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
Korean adds `subj` and `topic` (particles, glued to the word - the template
carries the space after the slot). A role on a plain string is ignored except
for the rule languages below.

A language may render a pronoun slot as a full noun phrase: `es` stores the
hero object as `al héroe`, `fr` as `le héros`, `it` as `l'eroe`, `el` as
`τον ήρωα`, `ar` as `إياك` (object pronoun) - the template word order stays
intact and the sentence stays grammatical.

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
  slot for 0, 1, 2, 3, 5, 11, 21, 22, 25, 100, 101 (all-integer arguments).
  `obj` findings of the stored-form languages are **not** raised at runtime:
  their accusatives are stored only where they differ from the nominative, and
  `nlg_forms.py --check` verifies that table statically; the runtime cannot
  tell "accusative == nominative" from "form forgotten". Other roles
  (gen/dat/abl/loc) are hard there, everything elsewhere is soft visibility.
- `tests/http_api/test_nlg.py` switches the headless build through the 22
  languages and runs the sweep, then checks the Lua side. Fails on any hard
  finding; hard means a role a language promises to store (ru/uk/pl, `obj`
  excluded) is missing. In CI (`python-tests.yml`).

```
RPD_HEADLESS_JAR=$PWD/RemixedDungeonHeadless/build/libs/RemixedDungeon-Headless.jar \
  python3 tests/http_api/test_nlg.py --port 11007 [--langs en,ru,pl]
```

## Covered, and not

Converted to templates in all 22 locales: `Char_Hit`, `Char_Defeat`, `Char_Kill`,
`Char_Stole`, `Mob_Attacking`, `WandOfTeleportation_Info1`,
`ScrollOfTeleportation_NoTeleport2`, `ScrollOfTeleportation_Teleport2`; count
sentences (weapon and armor info, combo, movie theatre) in 13 languages. The
2026-12-22 pass fixed the template-level defects the sweep exposed in all 22
locales (Turkish SOV order, Japanese particle spacing, the Greek article on the
hero, the German preposition/case slips, embedded newlines) and completed the
ar/he data: all mob/NPC names, the seven message keys each was missing, and the
plural families their count sentences need. Every locale renders grammatical
non-static text; the sweep is hard-green for all 22.

Item and character **descriptions** are static strings per kind; the info panel
joins whole sentences, which is safe. Item names are now passed as entities into
those sentences, so a language can request a case form there.

Not done:

- Verb agreement with the hero as subject: `fr/it/de` conjugate by person, and
  the hero is a second-person pronoun (`tu`/`vous`/`du`) while the templates
  carry a third-person verb - "vous frappe le rat". Pre-existing (printf era),
  needs person-aware variants or conjugation, not worth a slot template.
- Generated names (enchanted items, affixes) have no forms.
- Gender variants are still indexed 0/1/2 (neuter/masculine/feminine); languages
  with another inventory copy one form, which is correct for them today.
- Only ru/uk/pl item names decline; the Polish generator covers beings and
  items, ru/uk store item accusatives only where they differ.

## Why not Grammatical Framework

[GF](https://www.grammaticalframework.org/) (abstract grammar + per-language
concrete syntax, RGL for ~40 languages, PGF runtime in C/Java/JS) was evaluated
2026-12-22 as a generation/verification backend. Not adopted:

- **Generation**: our text is game copy authored per string, not derived
  sentences - GF would turn every translation into grammar engineering the
  translation tooling cannot express. RGL coverage does not overlap the shipped
  locale set (tr is a fragment; ja/zh/he/vi/ms/in partial to absent), and the
  PGF Java runtime is JNI to the C library - dead on TeaVM, heavy on Android.
  The slot layer covers the actual failure modes (case, plural category,
  particles) with no dependencies.
- **Verification**: GF round-trips *its* grammar, not our promises; our
  generators already check the stored tables (`pymorphy3` for ru/uk, hand
  tables for pl) and the sweep checks the live rendering in all 22 locales.
  Nothing GF verifies maps onto a defect class we still have.
- **Mod developers**: mods get stored forms (`<Kind>_Name_<Role>`) and
  `RPD.format` - the simple path. Requiring GF concrete-syntax authoring from
  mod authors would be the opposite of accessible.

Revisit only if the game ever needs free-form sentence synthesis (it does not
today).
