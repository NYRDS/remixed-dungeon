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

Roles in use: `obj` (direct object), `gen` ("of"), `dat`, `abl` ("from"), `loc`,
`indef` (the noun phrase with its indefinite article, "un rat");
Korean adds `subj` and `topic` (particles, glued to the word - the template
carries the space after the slot). A slot argument that is not an entity is
already-formed text: it renders verbatim in every role, deterministically
(bd qhje) - a plain string is never inflected by guesswork; a caller who needs
an inflected form passes the entity and lets the stored form or the language
rule produce it.

A language may render a pronoun slot as a full noun phrase: `es` stores the
hero object as `al héroe`, `fr` as `le héros`, `it` as `l'eroe`, `el` as
`τον ήρωα`, `ar` as `إياك` (object pronoun) - the template word order stays
intact and the sentence stays grammatical.

Entry points:

- `Nlg.msg("Char_Hit", gender, attacker, target)` — the `_0/_1/_2` gender variant.
- `Nlg.format(template, args...)`, `Nlg.plural("Family", n, args...)`.
- `Utils.format(...)` — unchanged signature, slot aware. With a string id it
  accepts entities too: `Utils.format(R.string.X, this, enemy)` is the short
  form of `Nlg.format(StringsManager.getVar(R.string.X), this, enemy)`.
- Lua: `RPD.format(id, ...)` renders slot templates through the same layer;
  `RPD.Nlg:luaMsg1(key, gender, entity)` is the `Nlg.msg` route for the
  agreement-bearing sentences the scripts render (Brute_Enraged, Heal_Cast).
  The gender-indexed lookups pick the closest `_p2/_m/_f/_n` variant the
  locale carries.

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
  - `--lang genders` the `<Kind>_Gender` of named beings that have none
    (ru/uk: the pymorphy3 tag of the head noun, pl: the head-noun table, en:
    a hand table; the token is a language neutral English word, the other
    locales copy it).  Run before the form generators - a kind only enters
    their scope once it has a gender.
  - `--check` fails only for languages declared complete (`COMPLETE`) and
    verifies the genders of every named being.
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
  A slot value that runs into the next word of the template without a space
  (`{0:obj}za` -> "szczuraza") is `glued_slot`, hard outside ja/zh/ko, whose
  particles are glued by design.
  A sample of the kinds (the first ones the mob and item factories can build)
  renders through the production `Char.nameForm` / `Item.nameForm` rather than
  the sweep's own entityForm path, so the glue defects are caught where they
  are produced.
  The floating status labels (`Char_Sta*`, the one-word sprite text of a
  buff) render through `Nlg.statusLabel` with the char's gender: ru/uk/pl
  carry the feminine participle (`Char_StaPoisoned_f`), everywhere else the
  plain label serves.  The sweep checks that the feminine differs from the
  masculine in the complete languages.
  A named being without a `<Kind>_Gender` string reports neuter and is
  `no_gender` - hard for ru/uk/pl (the verb is wrong over that being), soft
  elsewhere.  The static counterpart is `nlg_forms.py --check`, which also
  demands a gender for every named being of `mobsDesc` and, for the complete
  languages, its stored forms.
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

The sweep renders every message id the call sites feed an entity into - the
whole `NlgSweep.MESSAGES` table, not only the ten `Nlg.msg` sites (bd qhje).
Two call-site guards back it statically, both in CI (`python-tests.yml`):

- `tools/lint_lua_format.py` E8 - no sentence assembly in lua: no raw
  `string.format`/`:format` over a variable holding an `RPD.format`/`textById`
  result, no `..` chain mixing a `:name()` with sentence text; E9 - no plain
  name passed into a role slot (`{n:obj}`...) of a template; a bare `{n}`
  takes already-formed text, so it stays allowed. Debug/example scaffolding
  (`Test*`, `*Example*`, `*Probe*`, `test/`) is out of scope.
- `tools/nlg_java_audit.py` - every java `Utils.format` / `GLog.*` /
  `String.format` / `Nlg.msg` call whose arguments mention a plain
  `getName()`/`name()`/`toString()` must appear, one line per site, in
  `tools/nlg_java_audit_allowlist.txt` (the remaining deliberate shapes:
  labels, debug logs, the indefinite-article kill descriptions). A new site
  fails the build; the list can only shrink (`--update` rewrites it, keeping
  the reason comments).

## Covered, and not

Converted to templates in all 22 locales: the combat messages (`Char_Hit`,
`Char_Defeat`, `Char_Kill`, `Char_Stole`, `Char_YouMissed`, `Char_SmbMissed`,
`Eye_Kill`), the mob/item action lines (`Mob_Attacking`, `Mob_ItemUse`,
`Mob_PetDied`, `Mob_Cannot_Be_Pet`, `Mob_ReadyForOrder`, `Monk_Disarm`,
`Burning_Burns`, `Frost_Shatter`, `Char_OutParalysis`, `CharInfo_Level`), the
item event lines (`Stylus_Inscribed`, `ChaosCrystal_ScrollFused`,
`ShortSword_Reforged`, `WandOfMagicMissile_Desinchanted`, `ArmorKit_Upgraded`,
`Weightstone_*`, `ScrollOf*_LooksBetter`, `Blacksmith_LooksBetter`,
`Statue`/`ArmoredStatue`/`GoldenStatue_Desc`, `SpellBook_Info_Identified`,
`Bookshelf_Found`, `Carcass_Necromancy`, `CurseItem_*`, `Accuracy_Decreased`,
`Accuracy_DecreasedDoctor`, `AttackDelay_Increased`, `Armor_EquipCursed`,
`KindOfWeapon_EquipCursed`, `EquipableItem_Unequip`, `Weapon_Identify`,
`Armor_Identify`, `Potion_ItemFliesAway`, `Potion_RuneDissaperaed`,
`ScrollOfLullaby_Info2`, `ScrollOfTerror_Info2`, `Brute_Enraged` with ru/uk/pl
gender variants, `Ooze_Death`, the spell-cast lines), the trade and pet lines
(`WndTradeItem_*`, `PetInventory_*`, `WndPetSelect_PetLabel`,
`WndItemAlchemy_Title`, `WndInfoItem_Inside`, `Spells_SummonLimitReached`),
the death-screen rank descriptions (`ResultDescriptions_Mob/Boss/Glyph/Wand/
Trap`), `WandOfTeleportation_Info1`, `ScrollOfTeleportation_NoTeleport2`,
`ScrollOfTeleportation_Teleport2`; count sentences (weapon and armor info,
combo, movie theatre) in 13 languages. The
2026-12-22 pass fixed the template-level defects the sweep exposed in all 22
locales (Turkish SOV order, Japanese particle spacing, the Greek article on the
hero, the German preposition/case slips, embedded newlines) and completed the
ar/he data: all mob/NPC names, the seven message keys each was missing, and the
plural families their count sentences need. The sweep is hard-green for all
22; a follow-up review fixed the Turkish genitive, the Polish `Mob_Attacking`
spacing and the stray leading space of the Polish `Char_Hit`.
The same-day bd qhje pass converted every call site that assembled a sentence
around a plain name to the entity-in-a-slot shape, in java and in lua.

Not converted on purpose (label shapes and debug, see
`tools/nlg_java_audit_allowlist.txt` for the java census): the item
`toString` labels (`Dagger +1`, `x3`), the STR labels, the per-kind
`killReport` strings already routed through `Nlg.msg` in
`CharUtils.checkDeathReport`, and the debug logs. The kill descriptions keep
`Utils.indefinite(name)` for the English article until the item indef forms
are generated for en (`{0:indef}` over a kind without a stored form would drop
the article).

Item and character **descriptions** are static strings per kind; the info panel
joins whole sentences, which is safe. Item names are now passed as entities into
those sentences, so a language can request a case form there.

Not done:

- Verb agreement with the hero as subject: `fr/it/de/es/pt/nl` conjugate by
  person, and the hero is a second-person pronoun (`tu`/`vous`/`du`) while the
  templates carry a third-person verb - "vous frappe le rat"; `tr` and `hu`
  have the same gap ("sen ... vurdu", "eltalálta"). Pre-existing (printf era).
  The fix is a person variant of the lines where the hero is the attacker
  (`Char_Hit`, `Char_Defeat`, `Char_Stole`), see bd.
- Articles: the Romance and Germanic locales use bare nominatives ("golpea
  rata"); grammatical text needs "al rata"/"le rat", i.e. an article per kind
  per language.
- The gender variants `_0/_1/_2` are three identical strings in 15 of the 22
  locales. They cannot simply be dropped: the array lives in one
  `string_arrays.xml` pointing at `@string/X_0..2`, so a locale without `_1`
  would fall back to the English one, and mods reference ids like
  `Char_Stole_1` by name.
- Korean shows `을/를` for a name that does not end in a Hangul syllable
  (generated names), as `Armor_Info4` does with `은/는`.
- Generated names (enchanted items, affixes) have no forms.
- Only ru/uk/pl item names decline; the Polish generator covers beings and
  items, ru/uk store item accusatives only where they differ.

## Agreement inventory (the suffixes)

Agreement variants are opt-in per language. A message has a base key
(`Char_Hit`) and may add suffixes; `Nlg.msg` takes the closest one present in
the live locale, in this order:

```
<base>_<person>_<gender>   Char_Hit_p2_m
<base>_<person>            Char_Hit_p2
<base>_<gender>            Char_Hit_f
<base>                     Char_Hit
```

| Suffix | Property | Languages that need it |
|---|---|---|
| `_m` `_f` `_n` | gender of the subject | ru, uk, pl (all three: uderzył / uderzyła / uderzyło); ar, he (`_m` `_f` only: قتلك / قتلتك, הביס / הביסה) |
| `_p2` | second person: the hero is the subject | ar, he, fr, it, es, pt-rBR, nl, de, el, tr, hu ("vous frappez", "sen vurdun", "eltaláltál").  Shipped 2026-12-22 (bd c1no); el drops the hero slot (Greek pro-drop), hu conjugates the indefinite form with `egy` in the template |

Not needed: en, tr, hu, ja, ko, vi, in, ms, zh-rCN, zh-rTW for gender;
ru, uk, pl, en, ja, ko, zh, vi, in, ms for person (the past-tense verb does not
change, or the language has no agreement). ar and he mark the gender of a
second-person subject with diacritics or vowels only, so `_p2` alone is enough.

The gender of a subject is a property of its **name in that language** (rat
is feminine in ru, masculine in de), so it belongs with the stored forms:
`<Kind>_Gender` per locale, before the class-def `gender` field. Today only
`HUNTRESS.json` and three mob definitions set a gender; everything else
reports neuter, and ru/uk/pl show the neuter verb for the hero's own attacks
("Ты ударило крысу") - bd 5uli.

The legacy `_0/_1/_2` arrays (`_0` neuter, `_1` masculine, `_2` feminine) are
read when they are present; they are the only form for the other 35 gendered
arrays.  The combat messages (`Char_Hit`, `Char_Defeat`, `Char_Kill`,
`Char_Stole`) were collapsed 2026-12-22 (bd y0gd): every locale carries the
plain base, ru/uk/pl add `_n`/`_f` (a language whose masculine form is the
base gets its `_m` from the default-strings alias, see below), ar/he add `_f`
for the variants that are genuinely feminine, and everywhere else the variants
differed by translation drift only (vi, zh, nl, ms carry two or three wordings
of one sentence) and collapsed into the base.  The default strings keep the
`_0/_1/_2` (mods reference these ids by name) and an alias
`<string name="X_m">@string/X</string>` per suffix: on Android the alias
resolves in the caller's locale (verified on an emulator, API 33 - a fr user
gets the fr base through it, and a locale defining a real variant wins over
it), and `make_json.py` expands the aliases per locale the same way for the
desktop, headless and translation-pack builds.

## Other properties, and whether they are needed

| Property | Where it exists in the locale set | Needed? |
|---|---|---|
| Animacy | ru, uk: accusative of an animate masculine is the genitive; pl: plural masculine splits into personal and non-personal | Not as a flag. ru/uk are baked into each stored `<Kind>_Name_Objective`; pl would need it only for a plural subject, which no template has |
| Noun class of a kind (the article of a name) | de and nl (der/die/das, de/het), el (ο/η/το), es, fr, it, pt-rBR (un/una, le/la, il/lo/la, o/a) | The mob object of the hero-as-attacker lines is stored per kind (`<Kind>_Name_Indef`, `{1:indef}`) in fr, it, es, pt-rBR, nl and de - `nlg_forms.py --lang indef` generates it from the head-noun gender table, de also stores the dative for the theft victim.  Still open: the definite article (mob-vs-mob lines, `Mob_Attacking`), the item articles (the stolen object), the el articles, and the item sentences that hard-code one form ("a/az %s" in hu, "Eine typische {0}" in de, "Typowa {0}" in pl) |
| Number of the subject | every language that agrees: plural verb forms, ar and he also dual | Not yet: no template names several beings. It would be `_pl` in the same lookup |
| Gender of the hero as a second-person subject | ar, he | No: differs only in unwritten marks |
| Register | ko and ja use one polite form; vi picks a pronoun (bạn / ngươi) | No: fixed per template |
| Definiteness of the object | hu selects the definite or indefinite conjugation | No: the templates always name a definite object |
| Pronoun for a kind | en "it" vs "he/she" | Not yet; it would be a role on the entity (`{0:pron}`), not a suffix |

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
