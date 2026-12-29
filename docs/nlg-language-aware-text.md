# Language aware non-static text (NLG layer)

Most text in Remixed Dungeon is a static string per language. This is about the
rest: sentences the game **assembles at run time** from translated pieces, where
grammar can break — a combat log line, a weapon description with numbers, an item
name in a sentence.

Runtime: `com.watabou.pixeldungeon.utils.Nlg`. No dependencies, no reflection,
works on Android, desktop, headless and TeaVM. Tracking issue: bd nrm6, branch
`nlg-language-aware`. Design discussion and cross-checks:
<https://manifold.nyrds.net/a/rpd-nlg-layer>, <https://manifold.nyrds.net/a/rpd-nlg-research>.
The per-language view - which forms each shipped locale needs and ships -
is [nlg-language-matrix.md](nlg-language-matrix.md), generated from the code
tables by `tools/nlg_lang_matrix.py`.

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
3. A stored form the current locale never wrote counts as "not provided" too:
   `StringsManager.hasLocalString` tells it from the value the English
   fallback supplies (desktop/html/headless: the ids the locale file itself
   defined; Android: a value equal to its English text). A language that
   does not change the name in a role ships no `<Kind>_Name_<Role>` for it
   (`tools/nlg_keys.py` `ROLE_PROFILE`).
4. The regular rules of the current language, in `Nlg.inflect`:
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
    (ru/uk: the pymorphy3 tag of the head noun, pl: the head-noun table,
    fr/it/es/pt-BR/de: the article table `INDEF_GENDERS` - the gender is a
    property of the name in that language; there is no English fallback).
    Only `nlg_keys.GENDER_LANGUAGES` carry a token at all: a genderless
    locale (en, el, tr, hu, in, ms, ja, ko, zh, vi) holds none, and
    `tools/nlg_prune.py --check` fails on one - or on a stored form equal to
    the nominative, or of a role the language does not store (Mike ruling
    2026-12-26: a language bears only the forms it uses, no dups).
    `--reseed` replaces a seed the language's table disagrees with; a token a translator set on the l10n site
    (one that differs from en) stays.  `--refresh-forms <Kind>[,<Kind>]`
    drops a kind's generator-owned forms and rebuilds them after a gender
    override - the exporter runs it by itself.  Run before the form generators - a kind only enters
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
  elsewhere, and not at all in a language that does not read gender
  (`Nlg.usesGender`).  The static counterpart is `nlg_forms.py --check`, which also
  demands a gender for every named being of `mobsDesc` and, for the complete
  languages, its stored forms.
  `obj` findings of the stored-form languages are **not** raised at runtime:
  their accusatives are stored only where they differ from the nominative, and
  `nlg_forms.py --check` verifies that table statically; the runtime cannot
  tell "accusative == nominative" from "form forgotten". Other roles
  (gen/dat/abl/loc) are hard there, everything elsewhere is soft visibility.
- `tests/http_api/test_nlg.py` switches the headless build through the 22
  complete NLG locales and runs the sweep, then checks the Lua side. Fails on any hard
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
  labels, debug logs). A new site fails the build; the list can only shrink
  (`--update` rewrites it, keeping the reason comments).
- The **translation task is NLG-aware** (bd eotv): `tools/nlg_keys.py` is
  the shared id classifier (template, plural family, agreement variant,
  legacy array, stored form, gender token) behind the l10n tools.
  `check_missing_strings.py` / `select_random_missing_string.py` report and
  select by family - generated keys (plural families, gender tokens, legacy
  arrays) and shapes a locale's grammar cannot carry are never offered as
  work. `insert_translated_string.py` refuses a template translation that
  changes the slot arity, count families or unknown roles, refuses
  printf<->template conversion, and gates stored forms / agreement variants
  behind `--nlg-forms` / `--nlg-agreement` guided paths (the kind's
  localized name, its gender, the role's meaning, same-locale examples; a
  form equal to the nominative is refused). `validate_translations.py`
  checks slot arity, roles, plural categories and stored-form no-ops
  repo-wide. `tests/test_nlg_l10n_tools.py` runs the accept/refuse matrix in
  CI (`python-tests.yml`), and the hermes/translation_iteration prompts
  carry the NLG rules plus the four pre-push gates.
- CI's `make_json` step generates **full locales** (`RPD_FULL_LOCALES=1`):
  the sweep switches through every language, and a slim bundle would fall
  back to the en templates while the language is uk/pl - their stored-form
  promise would then read en's `{0:indef}` slots as hard findings.

## Covered, and not

Converted to templates in the 22 complete NLG locales (the newer partial
locales are still scanned for any converted keys they carry): the combat messages (`Char_Hit`,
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

- Articles: the Romance and Germanic locales use bare nominatives where a
  kind's gender is unknown ("golpea rata"); grammatical text needs "al
  rata"/"le rat". The v2 `indef`/`def` roles derive the article from the
  kind's gender where the language rules (bd 15a5), and the sites that ask
  for an article are switched (the kill descriptions, the crystal chest,
  the ring-known line - bd lvxv); what is missing is the per-kind gender
  per locale (bd un1x) and the item-kind data (bd tppc/cpoj) - the sweep's
  open-role probes report the gap per locale.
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
`<Kind>_Gender` per locale, before the class-def `gender` field. The hero's
own gender is a property of the hero class definition (bd 5uli - it defaulted
to masculine and was briefly wrong over a feminine hero).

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

## The enchantment names (2026-12-26)

The 11 weapon enchantment names (`Death_Name` … `Swing_Name`) were the last
arrays read by index: `Enchantment.name` pulled `<Kind>_Name_0/1/2` through
reflection and formatted member `[gender]`. They are an agreement base now -
the adjective agrees with the weapon's gender (ru Искрящий / Искрящая):

- `Enchantment.name` renders `Nlg.msg("<Kind>_Name", gender, weaponName)`: the
  closest-first chain of every other message - `_n/_f`, the base, then the
  legacy `_0/_1/_2` array, so a mod kind that still ships the array renders as
  before. `Char_StaDodged` goes through the same chain
  (`Nlg.statusLabel`), it was the one status label still read by index.
- Data (`nlg_migrate_templates.py`, checked by `--check`): every locale carries
  the base; ru/uk add `_n`/`_f`; ar/he add `_f` where the stored feminine
  differed; values/ keeps the array (mods reference the ids) and gains the
  base. The `%s` members became `{0}` templates. The differing members of nl,
  vi, zh-rCN and pt-rBR were translation drift and collapsed into the base.
- Not derived: pl carries three identical forms (no `_n/_f` data to split -
  the chain picks a variant up the day one is translated), ar `Poison_Name`
  and he `Slow_Name` were never translated and stay offered as missing work.
- The sweep renders every kind over the three genders (`enchantNames` in the
  report): a leftover slot or an empty name is hard.

## Other properties, and whether they are needed

| Property | Where it exists in the locale set | Needed? |
|---|---|---|
| Animacy | ru, uk: accusative of an animate masculine is the genitive; pl: plural masculine splits into personal and non-personal | Not as a flag. ru/uk are baked into each stored `<Kind>_Name_Objective`; pl would need it only for a plural subject, which no template has |
| Noun class of a kind (the article of a name) | de and nl (der/die/das, de/het), el (ο/η/το), es, fr, it, pt-rBR (un/una, le/la, il/lo/la, o/a) | The mob object of the hero-as-attacker lines is stored per kind (`<Kind>_Name_Indef`, `{1:indef}`) in fr, it, es, pt-rBR, nl and de - `nlg_forms.py --lang indef` generates it from the head-noun gender table, de also stores the dative for the theft victim.  Still open: the definite article (mob-vs-mob lines, `Mob_Attacking`), the item articles (the stolen object), the el articles, and the item sentences that hard-code one form ("a/az %s" in hu, "Eine typische {0}" in de, "Typowa {0}" in pl) |
| Number of the subject | every language that agrees: plural verb forms, ar and he also dual | Shipped as a dimension of the v2 agreement grid (`_pl` in the same closest-first lookup, bd 15a5); no template names several beings yet, so no locale carries the variants - the sweep reports a `_pl` variant the day one lands |
| Gender of the hero as a second-person subject | ar, he | No: differs only in unwritten marks |
| Register | ko and ja use one polite form; vi picks a pronoun (bạn / ngươi) | No: fixed per template |
| Definiteness of the object | hu selects the definite or indefinite conjugation | No: the templates always name a definite object |
| Pronoun for a kind | en "it" vs "he/she" | Not yet; it would be a role on the entity (`{0:pron}`), not a suffix |

## Model v2 (bd 15a5, refined 2026-12-23)

The shipped model renders an entity in a **case role** and a **count**, and
agrees a whole message variant with the **gender and person of its subject**.
The 2026-12-23 review (bd 15a5 findings + the call-site census below) found
four classes of composite text it cannot express, and this section is the
refined design that covers them. Mechanisms only - the data that fills the new
shapes is separate work (bd un1x gender files, bd tppc article data, bd lvxv
remaining call sites and merge).

### The census (what assembles text today)

Lua side (`scripts/`, 692 files, lint baseline 0 errors): ~92 `RPD.format`
call lines, of which every entity-bearing one passes the entity (bd qhje);
8 `Nlg:luaMsg1` gender-keyed lines; ~60 glog wrappers around `RPD.format`;
19 `Mob_Sta*` ai status lines in printf form with `me:getName()` (subject
position, nominative - correct); 21 `JavaUtils:format` death-report lines;
8 scripts passing a bare `:name()` where the template only has a bare `{0}`
slot (correct today, form-needing the day a locale adds an article); and
exactly one live defect of the new-model class:

- `scripts/lib/wand.lua:58` passes `item:name()` into the **`{0:obj}` role
  slot** of `ResultDescriptions_Wand` - the entity is in hand; tr/hu/ko
  (and the stored-form languages) render the nominative where they need the
  accusative. The E9 lint missed it because the message id comes from
  `ResultDescriptions:getDescription(...)` instead of a quoted literal.

Java side (census of every `Utils.format` / `GLog.*` / `String.format` /
`Nlg.msg` in `RemixedDungeon/src/main/java`): 177 `Utils.format` sites, 176
`String.format` (146 of them the DebugEndpoints JSON API), 294 `GLog` game-log
sites (all routed through `Utils.format` → `Nlg.format`, so slots work
everywhere), 9 production `Nlg.msg`. 56 role slots are shipped in the default
strings, every one `obj`; 7 count slots. The player-facing composites are
slot templates over entities; the remaining 29 plain-name sites are the
audit allowlist (labels, debug, the `Utils.indefinite` kill descriptions).
Non-entity names that reach a sentence today: glyph and enchantment names
(their own compound builders - gender-indexed `<Kind>_Name` arrays,
`<Kind>_Txt` over the armor/weapon name), buff names (`Ooze.lua`), spell
names (`SummonDeathling.lua`, `SpellBook.lua`, the mod-supplied `Spell.name`
of the cast-failure lines), generated/enchanted item names (`Item.nameForm`
detects the override and inflects verbatim), hero class and subclass titles
(`King.lua`, `Tengu.lua`, `Imp.lua`, `MasteryItem`, the hero stats title),
potion colors / wand woods / ring gems (enum-part printf labels), and the
level name of the portal-exit report.

Two live defects of exactly the composite-text class the census surfaced,
both fixed in this ticket:

- `ItemUtils.java:170` passes the raw `Glyph` object into the `{0:obj}`
  slot of `Stylus_Inscribed` - `Glyph` is not `Formed` and has no
  `toString`, so every stylus use logged
  `com.watabou...Glyph@1f2a3b` instead of the glyph name.
- `InterlevelScene.java:364` puts `Dungeon.heroClass.name()` (the raw
  `MAGE` enum constant) into `Interlevel_BackupSaveError`; the localized
  `title()` is what the sentence needs.

Known audit blind spots, left as they are (variable indirection defeats a
syntactic audit): `Hero.java:455` and `KindRingBuff.java:70` extract
`name()`/`trueName()` into a local before formatting - both render bare
slots, correct today.

### Shape inventory, mapped

| Shape (both sides) | Examples | Covered before | Covered now |
|---|---|---|---|
| entity in a bare slot | `Char_Kill`, `Item_PackFull`, Mob_Yell | yes | unchanged |
| entity in a case role | `{0} hit {1:obj}` (56 slots, all `obj`) | yes | unchanged |
| entity in a determiner / pronominal role | fr `{1:indef}` of the `_p2` lines; `WndInfoItem_Inside` wants an article | stored `indef` only | `indef` derivable (A+B), `def`/`pron`/`poss`/`refl`/`pl` added |
| count | `{0:#Nlg_Points}` (7 slots) | yes | unchanged |
| count inside a role, name pluralized by count | ru 2 дротика / 5 дротиков | no | **out of scope** (no live template; needs a count in the slot) |
| agreement with subject gender/person | `_p2`, `_m/_f/_n`, legacy arrays | yes | unchanged; `_pl` (number) joins the same closest-first chain (C) |
| non-entity name in a sentence (buff, spell, glyph, level, generated name) | Ooze, SummonDeathling, SpellBook, Glyph, PortalExit_Desc | verbatim only | `Nlg.formed` wrappers (D); live wand.lua `{0:obj}` site migrated |
| non-entity name in a role slot, entity in hand | `wand.lua` → `{0:obj}`, `ItemUtils` raw Glyph | broken (nominative / `Glyph@hash`) | pass the formed value (D) |
| a verb agreeing with a non-subject slot | the object controls the verb | no case (no template) | **out of scope** (declared, revisit with a case) |
| player-typed text | mod names, file names in dialogs | verbatim slots | unchanged (verbatim is the contract) |
| labels, toString, STR/level badges | `Dagger +1`, `x3` | out of scope | unchanged |
| debug logs, JSON endpoints | DebugEndpoints ×146, GLog.debug | out of scope | unchanged |
| whole-sentence joins (info panels, descriptions) | `description += "\n\n" + …` | safe by ruling | unchanged |

### What the model cannot express (the four classes)

1. A word agreeing with an entity's **features** rather than its case:
   articles (a rat / una rata / eine Ratte), pronouns (it / он / er),
   possessives, reflexives, the plural of a name. `indef` is the only one
   shipped, and only as a stored phrase.
2. Text that is not an entity but needs a form: buffs, spells, glyphs,
   generated and enchanted names. A plain string renders verbatim in every
   role by design (bd qhje) - so E9 cannot ask a bare name to inflect.
3. Agreement on features beyond subject gender/person: **number** (the rats
   attack, крысы атаковали).
4. A name in a role the case set does not cover - e.g. Polish instrumental
   (`Nie mam tyle siły by prawidłowo władać %s` - the Encumbrance lines need
   `władać <ins>`), which the stored-form machinery anticipated
   (`nlg_forms.py` reserves the `Ins` suffix) but the vocabulary did not.

### The refined model

**A. Features on everything formed.** `Nlg.Formed` gains
`features()` returning `{gender m/f/n, number sg/pl, proper}`, defaulting to
common-noun neuter singular. Sources: `Char.getGender()` (class-def field or
`<Kind>_Gender`) and a class-def `"number": "pl"` field (YogsTeeth - the one
plural-named being); `Item` reads `<Kind>_Gender` (170 kinds carry it,
including item kinds) and `EquipableItem` its parsed `gender` field; the
hero through its class definition; formed wrappers (D) carry them literally.
Person is **not** a feature of a thing - it stays the `SecondPersonSubject`
marker on the hero. bd un1x may later repoint the gender source to
`assets/nlg/genders_<lang>.json`; the accessor is the only seam it touches.

**B. Open role set.** The role vocabulary grows from the case roles
(obj gen dat abl loc subj topic) and `indef` by:

| Role | Meaning | Resolution after the stored form |
|---|---|---|
| `indef` | noun phrase with the indefinite article | a/an for en (initial vowel); un/une/uno/un'/una/unos/um/uma/een/ein(e/en) for fr/it/es/pt-rBR/nl/de from the gender feature; bare nominative when the gender is unknown (soft) |
| `def` | noun phrase with the definite article | the for en; le/la/les, il/lo (uno trigger)/la/gli, el/la, o/a, der/die/das (nominative), de/het for the article languages; nominative elsewhere and when the gender is unknown |
| `pron` | the pronoun standing for the entity | en he/she/it, ru он/она/оно by gender; nominative elsewhere |
| `poss` | the possessive | en its (he's/his follows the pronoun table), ru его/её/его; nominative elsewhere |
| `refl` | the reflexive | en itself, ru себя; nominative elsewhere |
| `ins` | instrumental (pl władać) | stored form only |
| `pl` | the plural of the name | en regular plural (-s/-es/-ies); nominative elsewhere |

Storage follows the existing shape: `<Kind>_Name_Indef` keeps winning where a
locale stores it, and the same `<Kind>_Name_<Role>` key serves every new role
(`Plural` spelled out). Resolution stays: stored form → language rule (which
may read the features) → nominative. The CLDR-category plural of a name
(2 дротика / 5 дротиков) is **dropped** from v2: it needs a count inside the
slot signature (`{n:pl}` carries no count), and no template in the game names
a being by count - the count-word families (`{n:#Family}`) cover every live
count. It returns as a compound slot shape if a case ever appears.

**C. Agreement declaration = the suffix set, read closest-first.** No new
data file, no per-message table in the default strings: the declaration of a
message base is the set of suffix variants the live locale carries, and the
governing slot is the first argument. `Nlg.msg(baseKey, args...)` (new
overload) reads the features of `args[0]` (gender, number) and the person
from the `SecondPersonSubject` marker, then picks the most specific variant
the locale provides, trying in a fixed static order - person before number
before gender, more dimensions first:

```
_p2_pl_f  _p2_pl  _p2_f  _p2  _pl_f  _pl  _f  (base)   -> legacy _0/_1/_2 array
```

The old `Nlg.msg(baseKey, gender, args...)` signature delegates with the
given gender and third person, and for a singular subject the `_pl` levels
simply miss and fall through - so every existing key
(`_p2`, `_m/_f/_n`, `_p2_m`…) and the legacy arrays resolve exactly as
before. ru needs exactly this shape for its past tense: крыса атаковала /
крысы атаковали is `_f` vs `_pl_f`, not one dimension.

**D. Formed wrappers for non-entity names.** `Nlg.formed(name)`,
`formed(name, gender)`, `formed(name, gender, number)` (gender tokens
m/f/n/masculine/…; number sg/pl; a fourth boolean marks proper names), and
the same statics through lua as `RPD.Nlg:formed(...)`. A wrapper is an
explicit declaration that the text is a noun phrase of these features, so
the case rules (tr/hu/ko) and the new-role derivations apply to it - the
deterministic counterpart of "a bare string renders verbatim everywhere".
`Buff.name()`, `Spell.name()`, glyph names, generated item names and level
names all flow through it when their sentence needs a form. The live
migration is the one defect the census found: `wand.lua` passes the `item`
entity into `{0:obj}` (tr/hu/ko and the stored-form languages gain their
accusative; en/fr/de render as before). The other bare-name sites
(Ooze, SummonDeathling, SpellBook, infoItem, Skeleton) sit behind **bare**
slots or quoted appositions - correct today; they switch to roles and
wrappers with the locale data that needs them (bd tppc/lvxv), not before:
e.g. `WndInfoItem_Inside` becomes `{0:indef}` + the entity only when item
indef forms exist, else fr would trade the English-article defect for a
bare nominative.

**E. The sweep scales with it.** The sweep renders every message with every
feature combination the live language actually declares - the gender grid it
already runs, plus plural-subject rows where the locale carries a `_pl`
variant, reported per message; and it probes each kind through every role
the live language promises (a rule for it, or a stored form), soft-severity
everywhere except where `storesForms` already holds. The harness stand-ins
gain a number (the `WndTradeItem_*` price slot `{1}g` - the hero-name
stand-in tripped `glued_slot` on every kind, 510 hard findings per locale at
the 2026-12-23 baseline); the de `Mob_ReadyForOrder` template gains its
missing space (`{0}für` rendered "Rattefür") - the only data fix in this
ticket, one string.

### Refinements over the ticket proposal, and why

- **Person is not a feature** - it stays the `SecondPersonSubject` marker.
  A person value on a thing (`formed(name, …, person)`) had no case: the
  only second-person entity of the game is the hero, already marked.
- **No `<Kind>_Plural_<cat>` CLDR variants** - a plural noun by count needs
  the count in the slot; no live template has one. One stored
  `<Kind>_Name_Plural` and the en rule cover the real shape ("the rats
  attack" is verb agreement, not a noun form).
- **No `def` for el** yet - the Greek article attaches to the *governed*
  noun with its own case grid; the el templates carry articles already.
  Data work, not mechanism.
- **`ins` added** to the role set - the Polish Encumbrance lines need it
  and `nlg_forms.py` already reserves the suffix; the ticket's list missed
  it.
- **The agreement declaration is not data.** A per-message declaration
  table in the default strings could not cover mod messages (mods add
  messages), and every fact it would state ("this base has gender/person
  variants") is already stated by the variant strings themselves. The
  static suffix order lives in `Nlg.java`.

### The shipped-lexicon alternative

A compact per-language gender lexicon shipped as an asset, consulted at run
time for names the game has never seen (mod mobs, generated names) is
**bd un1x** - `assets/nlg/genders_<lang>.json` under the same loading seam
mechanism A reads, one-letter facts per kind, GPL data. It is taken, as
data. What is **not** taken: a full morphological lexicon (declension
tables) consulted at run time to inflect unseen names. APK size (a ru
noun-paradigm dictionary is megabytes), TeaVM is fine but Android heap is
not free, and the win is marginal: a mod author who needs a declined mob
stores `<Kind>_Name_<Role>` or sets the class-def gender - the stored-form
path works for arbitrary mods today. The derivable facts (gender of the
head noun, articles from gender) are one-letter rows; the non-derivable
ones (paradigms) are exactly the stored forms.

### Mod compatibility

Nothing shipped changes shape: string ids keep their names (the legacy
`_0/_1/_2` arrays and the `_m`-style aliases stay the last resorts), the
role vocabulary only grows (an unknown role degrades to the nominative, and
a bare `{n}` slot keeps taking verbatim text - old templates render byte
identical), `RPD.format`/`Utils.format` signatures are untouched,
`Nlg.msg` gains an overload instead of changing, and `Formed` gains a
default method (implementors keep compiling; lua never implemented the
interface). `luajava.createProxy` stays retired - a mod passing a formed
value from lua uses `RPD.Nlg:formed`.

### Shipped (bd 15a5, 2026-12-23)

Mechanisms A-E landed one commit each on `nlg-language-aware`, every
intermediate state green:

- **A - features** (`177ed6d18`): `Nlg.Formed.features()` with the sources
  above; `Glyph` implements `Formed` (the stylus log bug), the rescue
  error shows the localized class title.
- **C - agreement** (`211aeee96`): the suffix grid lookup (person before
  number before gender), `_pl` joins, `Nlg.msg` unified (first argument
  governs: a boxed Integer is the legacy gender, a `Formed` subject its
  features); the three subject-first `Char` call sites dropped their
  `getGender()`.
- **B - open roles** (`95667f647`): `indef` (derivable now), `def`,
  `pron`, `poss`, `refl`, `pl`, `ins` (stored only); the derivation
  tables en + the six article languages, pronouns for en/ru;
  `<Kind>_Name_Plural` storage.
- **D - formed wrappers** (`4cb9e4b5b`): `Nlg.formed(name[, gender[,
  number[, proper]]])` = `RPD.Nlg:formed(...)`; the `wand.lua` self-kill
  report passes the item entity into its `{0:obj}` slot.
- **E - the sweep** (`9c3affa47`): the declared-agreement matrix and the
  open-role probes in `/debug/nlg_sweep`; the trade-price stand-in; the
  five genuine template defects fixed (tr `Armor_EquipCursed` now
  `{0:gen}` over the entity, hu `Monk_Disarm` lost its doubled
  accusative, hu/es/de `Mob_ReadyForOrder` gained their space; el joins
  ja/zh/ko in the glue exemption - its articles glue by design).

Sweep hard-green 22/22 after the fixes (510 hard findings per locale at
the phase-0 baseline, all of them the harness price-slot artifact plus
these five strings). Role probes report the fr/it/es/pt `indef`/`def`
gaps over kinds of unknown gender - the data bd un1x closes. New entry
points for scripts and mods: `RPD.Nlg:formed(name, "f"|"m"|"n",
"sg"|"pl", proper)`, the extra roles in templates, and `Nlg.msg(base,
subject, ...)` on the java side.

## Model v2.1 - the finishing round (bd lvxv, refined 2026-12-24)

The finishing round re-ran the census (java and lua, 2026-12-24) and settled
the two composite-text families model v2 left undecided. Mechanisms only -
the data that fills them is the translation task's (bd eotv), and data
completeness is not a merge condition.

### The census, re-checked

Java (every `Utils.format` / `GLog.*` / `String.format` / `Nlg.msg` in
`RemixedDungeon/src/main/java`, production): 177 `Utils.format`, 464 `GLog`
(186 of them `GLog.debug`), 176 `String.format` (146 DebugEndpoints), 9
production `Nlg.msg`. Zero player-facing `+` concatenation of a name with
sentence text. The composite-text defects of the census are exactly two java
sites plus the ones the first census already fixed:

- `Char.onHeroDeath` (`Char.java:2709`) and `CharUtils.checkDeathReport`
  (`:126`) pass `Utils.indefinite(getName())` - the English a/an welded on in
  java - into `{0}` of `ResultDescriptions_Mob`; every locale receives the
  English article ("Tué par a rat", "Убит монстром (a giant rat)").
- `Glyph.onHeroDeath` (`Glyph.java:90`) passes the plain `name()` into
  `ResultDescriptions_Glyph` although `Glyph` implements `Formed`; the
  compound cannot take a case in any locale.
- The audit's known blind spots hold: `Hero.java:455` (color-wrapped
  `YouNowHave` text - must stay verbatim) and `KindRingBuff.java:70`
  (`Ring_BuffKnown`, the article lives in the template).

Lua (`scripts/`, 692 files): ~89 `RPD.format` lines, 20 `JavaUtils:format`
(18 death reports), 137+24+48+23 glog wrapper calls (18 around `RPD.format`,
63 around `textById`), 8 `Nlg:luaMsg1`, 27 `string.format` of which the only
name-bearing one is the `SpellBook.lua:64` `"%s (%s)"` label. **Zero**
sentence-by-concatenation sites; the surviving name-`..` chains are recipe
keys, id building and markup. The printf-era sites that remain (all with the
name in subject position or a quoted apposition, correct today): the 17
`Mob_Sta*` AI status lines, the 10 `Carcass.lua` sites (one `srcName()`
helper), `Skeleton.lua:65` / `infoItem.lua:68` (`Utils.indefinite` wrapped
names), `King.lua:152` / `Tengu.lua:122` / `Imp.lua` hero-class titles,
`SummonDeathling.lua:45` and `SpellBook.lua:72` spell names in bare slots,
`Ooze.lua:24` buff name in a bare slot, the `Encumbrance.lua` /
`UnsuitableItem.lua` info/yell lines. `Nlg.formed` still has zero callers -
`Seed.java` becomes the first (a plant name is a noun phrase, not an entity).

### F - buffs and spells as formed entities (bd aksl)

`Buff` implements `Nlg.Formed`: `nameForm(role)` =
`Nlg.entityForm(getEntityKind() + "Buff", name(), role, features())` - the
`Buff` suffix matches the name id convention (`OozeBuff_Name`) and keeps a
buff kind from colliding with a being kind; features from `<Kind>_Gender`
(the seam bd un1x repoints later), name from the existing `name()` (script
hook included). `Spell` does not: its three sentence sites
(`Spells_NotTooFast/NotInOwnBody/NotEnoughSP`) are bare `{0}`/printf slots
that need no form; it joins when a template asks for a role. The call-site
rule is unchanged - the entity goes into the slot, never `name()`:

- `KindRingBuff` passes the ring entity; en's `Ring_BuffKnown` becomes
  `{0:indef}` (the en derivation renders the same "a/an" the template used to
  bake); the locales with the article baked into their translation keep their
  shape until item gender data lands (bd tppc/cpoj).
- `Ooze.lua` renders its death line through `RPD.format("Ooze_Death", buff)`
  - the buff entity, not `buff:name()`.
- The `Encumbrance.lua` lines are slot templates: the yells had passed the
  armor **entity** into a printf `%s` - which rendered `Item.toString()`
  (level decoration included) into a spoken sentence; the phrases are `{0}`
  templates and render the plain name, and tr's three accusative lines
  dropped their hardcoded `\'i` suffix for the `{0:obj}` rule (the rule
  harmonizes the vowel, the hardcoded suffix could not). pl's
  "władać {0}" stays a bare slot until pl stores instrumentals for armor
  (bd 3hr2), and `EncumbranceBuff_CharAct_5` gained its missing space
  ("{0}to" -> "{0} to" - the glue defect the sweep exposed once the line was
  swept). `UnsuitableItem.lua` needs nothing: its `UnsuitableItemBuff_Info`
  id exists in no locale (dead id, bd cpoj note).
- `DeferedDamage_Killed_Txt` is a `{0}` template (was printf); the compound
  glyph name string flows through the bare slot as before.

### G - compound names (bd j65i)

A glyph name is two nouns - `<Kind>_Txt` builds it over the carrier word
("glyph of viscosity"), and a sentence may ask the compound for a case
("Zabity przez <glif cierpienia>"). The research found the mechanism already
in place: `Glyph` implements `Formed`, and `Nlg.entityForm` - stored
`<Kind>_Name_<Role>` first, then the language rules over the last word -
**is** the compound resolution: the synthetic languages (ru/uk/pl) store the
whole compound per role, the suffixing languages (tr/hu/ko) build their
templates carrier-last, so the last-word rule answers the head, and the
analytic ones need no case. What was missing and shipped:

- The `<Kind>_Txt` strings are slot templates now (`{0}` at minimum, all 22
  locales) - a printf template can never carry a slot, so the conversion is
  what makes a compound localizable; render is byte-identical (the bare
  `{0}` takes the carrier word as before).
- `Glyph.onHeroDeath` passes the glyph entity into `ResultDescriptions_Glyph`
  and `Char_Kill` - the compound renders through `nameForm` (stored forms
  and rules apply), and `Char_Kill` reads the agreement gender from
  `features()` instead of a hand-read `<Kind>_Gender`.
- The fr/tr tail defects (fr's agreeing adjective always feminine
  "visqueuse", tr's glued possessor suffix `Ayırıcılığın {0}ı` ignoring
  vowel harmony) are data shapes, not code gaps - the translation task
  rewrites those templates when it fills the compound forms (bd 3hr2). tr's
  shape is correct for every shipped armor name (all consonant-final); the
  reopen trigger is a vowel-final armor name, and then tr asks for a
  `{0:poss}`-style rule (noun + 3rd-person possessive suffix).
- **Which gender do the enchantment 3-forms express?** The carrier's. The ru
  data proves it: `Fire_Name_0/1/2` are "Искрящее/Искрящий/Искрящая" -
  neuter/masculine/feminine forms of an adjective agreeing with the weapon
  word; the enchantment itself has no gender. The compound enchantment name
  inherits the weapon's features; `Enchantment` keeps only its name builders
  today (no sentence site passes an enchantment entity), and gains the
  `Glyph`-shaped `nameForm` the day one appears.

### The kill descriptions lose `Utils.indefinite` (bd lvxv scope 1)

The death-cause lines pass the killer **entity**; each locale's
`ResultDescriptions_Mob` template carries the role its grammar wants:
`{0:indef}` where the article languages store being indef forms
(en derives "a/an" at run time - the render is byte-identical to today),
`{0:obj}` in pl ("przez" + the stored accusative), the bare `{0}` in ru/uk
(a parenthetical apposition) and everywhere else (tr's "tarafından" needs no
case, ko carries its particle, el keeps its colon list). `Utils.indefinite`
was active in EVERY locale - no `Utils_IsIndefinte` gate is set to 0 - so
every locale received the English "a/an" ("Tué par a rat",
"Убит монстром (a giant rat)"); the entity switch is a strict improvement
everywhere. The same shape lands on `Skeleton.lua`, `infoItem.lua`
(`WndInfoItem_Inside`, en `{0:indef}`) and `Seed.java` (`Plant_Info`, en
`{0:indef}` - the first `Nlg.formed` call site: the plant name is not an
entity, but it is a noun phrase). `Utils.indefinite` keeps only the
mod-facing definition.

### The boundary (what stays out, and what reopens it)

- **Generated names** (enchanted item names, affixes): a generated name is a
  plain string inside `Item.nameForm`, which inflects it verbatim. Reopen
  when a locale needs a case over a *part* of a generated name (two-noun
  affix compounds) - then affixes become `<Affix>_Txt`-shaped data over the
  item entity, the same shape as G.
- **Labels, `toString`, STR/level badges, HUD strings** (`Dagger +1`,
  `x3`, `%s HP: %d/%d`): identifiers, not sentences. Reopen never.
- **Debug, JSON endpoints, server logs**: not player-facing. Reopen never.
- **Player-typed text** (mod names, save-slot names, file names): verbatim
  slots are the contract. Reopen never.
- **Level names** (`PortalExit_Desc` takes a pre-localized level-title
  string): a bare slot today; reopens the day a template asks a level name
  for a case - the wrapper is `Nlg.formed(name, gender)` with the level
  title's gender, no code change.
- **Hero class titles** (`King_Info1`, `TomeOfMastery_Choose "way of the
  %s"`): the article sits in the template; it moves to `{0:indef}` when the
  per-language gender files cover hero classes (bd un1x scope note).

### The agreement model, re-checked against the data

The closest-first chain (`_p2_pl_f` → `_p2_pl` → `_p2_f` → `_p2` → `_pl_f` →
`_pl` → `_f` → base → legacy array) is confirmed right for the messages that
exist, and the `_pl` rungs matter even with no plural data shipped: a locale
that stores gender variants MUST also store a plural variant (or accept that
a plural subject falls through to a gendered singular verb - ru "крысы
атаковала"). No live template names several beings, so no locale carries the
data - the sweep reports a `_pl` row the day one lands. The ru/uk/pl `_n`
variants and the ar/he `_f` variants match the real paradigms (past tense
agrees in gender in all three Slavic locales; ar/he mark it in the verb).
Cross-checked externally: Polish instrumental (`władać bronią` - the `ins`
role is stored-only, no rule needed, Wiktionary declension tables);
Turkish genitive/accusative buffer consonants in `Nlg.tr` (arabayı /
arabanın shapes, verified against the Wiktionary Turkish declension table);
Hungarian accusative linking vowels (holloped vowels lengthen: `a → á`,
verified); Korean particle allomorphs by batchim presence (verified).
The remaining assumed claims are the article grids (fr/it/es/pt/nl/de), each
backed by the stored `Indef` data the `nlg_forms.py --check` gate verifies
per being.

### Shipped (bd lvxv round, 2026-12-24)

F, G and the kill-description switch landed on `nlg-language-aware` with the
sweep hard-green 22/22; the sweep grew the `DeferedDamage_Killed_Txt`,
`EncumbranceBuff_*` and `Ring_BuffKnown` rows. One extra data fix rode with
the sweep: the tr `Char_OutParalysis` lost its leftover `\'yı` - the
{0:obj} rule renders the accusative ("seni") and the hardcoded suffix
doubled it ("seni'yı"). The `nlg_java_audit` allowlist shrank by four sites
(Char, CharUtils, both Glyph death slots, KindRingBuff); `Utils.indefinite`
has no player-facing caller left.

## The AI status lines (bd bd9t, 2026-12-25)

The 13 `Mob_Sta*` AI status keys - the floating labels over a mob - are slot
templates in all 22 locales, swept in `NlgSweep.MESSAGES` (10 subject-only
rows, 3 two-slot rows over two kinds). The five `*Status2` call sites
(Hunting, KillOrder, Fleeing, ThiefFleeing, Horrified) pass the **entities**
(`me`, `enemy`/`src`) - `getName_objective()` is gone from scripts and banned
by a lint rule (E9); `ControlledAi` passes the entity too, its ru template
asks `{0:gen}` ("Воля существа {0:gen} сломлена одержимостью").

The conversion fixed the defect families the census had tolerated in the
printf shapes: agreeing demonstratives dropped (de Dieser/Dieses, nl Deze,
fr Ce, it Questo, es/pt Este, ru Этот, uk Цей, pl Ten, el ο/η, hu Ez a - the
a/az allomorph alone already broke it), masculine participles over a feminine
subject reworded gender-free (es/fr/it/pt horrorizado/terrifié/inorridito ->
avoir peur / avere paura / estar com medo, pl przestraszył się -> boi się,
uk налякав -> у жаху), the ar/he verb families (every finite verb is
gendered there) replaced by nominal shapes (ar "في حالة ...", he "במצב ..."),
glued printf defects (de "Dieser%1$sflieht vor%2$s", es "%1$sestá", pt
"por%2$s", tr "%2$savlıyor"), typos (de "jagd", es "horrizado"/"masupial",
es "esta"->"está", ko "쫒"->"쫓", tr "gruba takip ediyor" word order),
and the ar/he/zh locales that never carried ten of the keys at all (empty
floating labels) received fills. Per-language case of the second slot:
gen in ru/uk/pl ("от/від/od" + the fear source, "boi się" + gen), dat in de
("vor einem Gnollspäher"), abl in tr/hu, bare in tr's "tarafından" passive.

The stored `<Kind>_Name_Objective` data behind `obj` got the same pass: tr
`Gnoll` carried the words in the wrong order ("gnoll izci"), ko carried six
Indonesian strings leaked from the in locale and one English ("ghost"), hu
three dropped-adjective/mismatched forms, es `Rat` was "masupial". They are
restored as correctly inflected forms. The lesson of the time - **deleting a
stored objective is not a fix**, because `StringsManager.maybeId` falls back
across locales and the en value passed the "stored" check in
`Char.nameForm` - no longer holds: since 2026-12-26 the fallback is told from
a stored form (resolution step 3), and a language that does not change the
name in a role ships no form for it. A stored form a language really has is
only ever replaced, never removed.

The spell sites (`SpellBook.lua`, `SummonDeathling.lua`) stay bare slots by the
bd aksl ruling: the templates address them as `{0}`/printf labels, no role
is asked, and `Spell` gains `Formed` the day one is (the sweep already
renders both lines).

The Korean topic particle (은/는) joined the migration's KO pattern set as
`{0:topic}` (the ruled `topic` role existed, the data path did not).
`nlg_migrate_templates.py` also strips leading/trailing whitespace from every
text it converts, and accepts the repo root positionally (running it with no
argument used to silently treat its own script path as the root and do
nothing).

## The gap-fill round (bd yrbo, 2026-12-25)

`tools/nlg_gap_list.py` measured 540 gaps (stored form absent or equal to the
nominative, per language, per promised role): el Indef x167, it x54, de
Indef+Dat x52 each, nl x52, es/fr/pt-rBR x51 each, ru/uk Gen x4, pl Gen x2.
The designed runner (`nlg_gap_iteration.sh`) drives the qwen CLI, which
started refusing with 403 "Access denied by security policy" (the outage
family of bd ssf5), so the round ran as a hand-authored pass: every row was
judged from the LOCALIZED name and inserted through the guided path
(`insert_translated_string.py --nlg-forms`). 517 fills in 9 locales:

- de: 50 Indef + 50 Dat for the item kinds that never got articles - gender
  from the German head noun (der Pfeil / eine Streitaxt), weak dative
  adjective endings ("einer verstärkten Armbrust"), the n-declension
  ("einem Soziologen");
- el: 162 Indef - μια/ένα/ένας by the head noun's gender (μια νυχτερίδα
  βαμπίρ - the head noun is feminine even over the en-masculine token);
- fr/it/es/pt-rBR/nl: 50-53 Indef each, with the elisions the languages ask
  (un'ascia, un'ape, un hacha, uno shuriken; nl has one form, een, for
  de/het alike);
- ru/uk: the one declinable genitive each (кусаригамы / касурігами).

23 gaps remain by design and are correct as they are: proper names
(Yog-Dzewa, Tengu, DM-300, Goo), a plural-only name (YogsTeeth) and
indeclinables whose form would equal the nominative (zombie) - the runtime
nominative fallback is exactly right there, and the insert tool refuses a
no-op form. Acceptance held: under 50, all four gates green, sweep
hard-green 22/22, and the inserted rows spot-checked against the
pre-existing same-locale conventions. One batch row was mis-addressed (the
Dutch Boomerang Indef landed in values-de) and was caught and removed in
the same round.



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
