#!/usr/bin/env python3
"""Convert gender indexed combat messages to slot templates, locale by locale.

A slot template addresses its arguments as {0}, {1}, ... and may name a
grammatical role: {1:obj} renders the second argument in the object role
(Nlg.nameForm / Nlg.inflect).  Until a locale is converted its message keeps
the printf form, which only knows plain names, so the conversion is what
makes a locale language aware.

The transforms keep each translation and only replace the printf specifiers:
  %1$s -> {0}      the actor, nominative
  %2$s -> {1:obj}  the target / the item, object role
  %3$s -> {2:gen}  the victim, "from/of" role (languages that need it)
  %s   -> {0}
Language specific overrides replace a whole message when its shape has to
change (Hungarian -t glued to the name, Korean 이/가, Turkish ablative...).

Usage: nlg_migrate_templates.py [--check] [repo_root]
  --check  exit 1 when anything still needs converting (CI gate)
"""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

# The 22 complete NLG locales: these must carry the full converted message set.
# Newer partial locales are discovered from the res tree and any converted keys
# they contain are checked too, without requiring the whole ARRAYS inventory.
FULL_LOCALES = ["values", "values-ar", "values-de", "values-el", "values-es", "values-fr",
                "values-he", "values-hu", "values-in", "values-it", "values-ja", "values-ko",
                "values-ms", "values-nl", "values-pl", "values-pt-rBR", "values-ru", "values-tr",
                "values-uk", "values-vi", "values-zh-rCN", "values-zh-rTW"]

# key -> role of each positional argument
ROLES = {
    "Char_Hit": ["", "obj"],
    "Char_Defeat": ["", "obj"],
    "Char_Kill": [""],
    "Char_Stole": ["", "obj", None],          # third: per language
    "Char_YouMissed": ["", None],             # the defense verb is already conjugated
    "Char_SmbMissed": ["", None, ""],         # third: per language (MISSED_VICTIM)
    "Eye_Kill": [""],
    "Monk_Disarm": ["", "obj"],
    "Burning_Burns": [""],
    "Frost_Shatter": [""],
    "Mob_PetDied": [""],
    "Mob_Cannot_Be_Pet": [""],
    "Mob_ItemUse": ["", "obj"],
    "CharInfo_Level": [None, ""],             # the level, then the char
    # ---- lua call sites (bd qhje step 2) ----
    "Potion_ItemFliesAway": [""],
    "Potion_RuneDissaperaed": [""],           # pl: gen after "z"
    "ScrollOfLullaby_Info2": [""],
    "ScrollOfTerror_Info2": [""],
    "Blacksmith_LooksBetter": [""],
    "ArmorKit_Upgraded": [""],
    "ScrollOfUpgrade_LooksBetter": [""],
    "ScrollOfWeaponUpgrade_LooksBetter": [""],
    "Statue_Desc": [""],                      # the wielded weapon, an apposition
    "ArmoredStatue_Desc": ["obj"],            # "dress the statue in <weapon>"
    "GoldenStatue_Desc": [""],
    "SpellBook_Info_Identified": ["", None],  # the spell text is verbatim
    "Bookshelf_Found": [""],
    "Carcass_Necromancy": [""],               # the corpse of <species>: gen in ru/uk/pl
    "Carcass_Name": [""],
    "Carcass_Info": [""],
    "Carcass_Kick": [""],
    "Carcass_Devoured": [""],
    "Carcass_DissectFailed": [""],
    "Carcass_DissectResult_One": [""],
    "Carcass_DissectResult_Many": ["", None],
    "Carcass_Necromancy_Failed": [""],
    "Carcass_DissectMessage": [""],
    "Hero_YouNowHave": [""],
    "King_Info1": [""],
    "Imp_Hey": [""],
    "Imp_Cya": [""],
    "Imp_Monks2": [""],
    "Imp_Golems2": [""],
    "WndWandmaker_Farawell": [""],
    "Tengu_Info2": [""],
    "Tengu_Info3": [""],
    "Accuracy_DecreasedDoctor": [""],         # pl: gen after "z"
    "Brute_Enraged": [""],
    "Ooze_Death": [""],
    "Weightstone_Fast": [""],
    "Weightstone_Accurate": [""],
    "Weightstone_WndChoice": [""],
    "WndItemAlchemy_Title": [""],
    "WndInfoItem_Inside": [""],
    "Char_OutParalysis": ["obj"],
    "Spells_SummonLimitReached": ["", None],  # the limit is a plain number
    # the spell-cast lines: the target is the subject
    "Heal_Cast": [""],
    "CharmSpell_Cast": [""],
    "Anesthesia_Cast": [""],
    "BlessingSpell_Cast": [""],
    "Calm_Cast": [""],
    "Possess_Possessed": [""],
    "Possess_PossessionFailed": [""],  # the will OF <x>: gen in the slavic locales
    "Mob_ReadyForOrder": [""],
    "Stylus_Inscribed": ["obj", "obj"],       # second: per language (STYLUS_ARMOR)
    "ChaosCrystal_ScrollFused": [""],
    "ShortSword_Reforged": ["obj"],
    "WandOfMagicMissile_Desinchanted": ["obj"],
    "WndTradeItem_Sale": ["", None],          # the price is a plain number
    "WndTradeItem_Bought": ["obj", None],
    "WndTradeItem_Sold": ["obj", None],
    "WndPetSelect_HP": [None, None],
    "WndRanking_StaTitle": [None, ""],
    "Armor_ToString": [None, None],
    "LloidsBeacon_Set": [None],
    "PetInventory_GaveItem": ["obj", ""],     # second: per language (GAVE_TO)
    "PetInventory_TookItem": ["obj", ""],     # second: per language (TOOK_FROM)
    "Belongings_CantWearBoth": ["obj", "obj"],
    "Using_Failed_Because_Magic": ["obj"],
    "Item_PackFull": [""],
    "Ring_Info2": [""],
    "Ring_Info3a": [None, "", None],          # the desc and the suffix are verbatim
    "Ring_Info4": [None, ""],
    "Accuracy_Decreased": [""],
    "AttackDelay_Increased": ["obj"],
    "Armor_EquipCursed": [""],
    "KindOfWeapon_EquipCursed": ["obj"],
    "EquipableItem_Unequip": ["obj"],
    "Weapon_Identify": ["obj", None],         # the identified level is verbatim
    "Armor_Identify": ["obj", None],
    "ResultDescriptions_Mob": ["", None],     # the depth is a plain number
    "ResultDescriptions_Boss": ["", None],
    "ResultDescriptions_Glyph": ["", None],
    "ResultDescriptions_Wand": ["obj", None],
    "ResultDescriptions_Trap": ["", None],
    "WandOfTeleportation_Info1": ["", "obj"],
    "Mob_Attacking": ["obj"],
    "ScrollOfTeleportation_NoTeleport2": ["obj"],
    "ScrollOfTeleportation_Teleport2": ["obj"],
    # ---- the compound glyph names (bd j65i): <Kind>_Txt over the carrier
    # word; the case of the compound is answered by stored <Kind>_Name_<Role>
    # forms and the language rules (Glyph.nameForm), the template only composes
    "Affection_Txt": [""],
    "AntiEntropy_Txt": [""],
    "Bounce_Txt": [""],
    "DeferedDamage_Killed_Txt": [""],
    "Displacement_Txt": [""],
    "Entanglement_Txt": [""],
    "Metabolism_Txt": [""],
    "Multiplicity_Txt": [""],
    "Potential_Txt": [""],
    "Stench_Txt": [""],
    "Viscosity_Txt": [""],
    # ---- the encumbrance lines (bd aksl): the armor entity in {0}.
    # CharAct_1..5 are one ROLES row - the ids carry the phrase number
    "EncumbranceBuff_CharAct": [""],
    "EncumbranceBuff_Info": [""],
    # the ring-known line (bd aksl): the ring entity in {0}; en asks the
    # derivation for its a/an, the other locales keep their article in the
    # template until item gender data lands (bd tppc/cpoj)
    "Ring_BuffKnown": [""],
    # the plant info line (bd lvxv): the plant name is not an entity, the
    # call site wraps it with Nlg.formed; en asks it for the indefinite
    "Plant_Info": ["", None],
    # ---- the AI status lines (bd bd9t): the mob itself in {0}, the enemy /
    # fear source in {1:obj} of the Status2 pair.  The Status1 lines stay
    # subject-only (nominative everywhere).
    "Mob_StaSleepingStatus": [""],
    "Mob_StaWanderingStatus": [""],
    "Mob_StaHuntingStatus": [""],
    "Mob_StaFleeingStatus": [""],
    "Mob_StaTerrorStatus": [""],
    "Mob_StaPassiveStatus": [""],
    "Mob_StaGuardStatus": [""],
    "Mob_StaHeroPartyStatus": [""],
    "Mob_StaAmokStatus": [""],
    "Mob_StaControlledStatus": [""],
    "Mob_StaHuntingStatus2": ["", "obj"],
    "Mob_StaFleeingStatus2": ["", "obj"],
    "Mob_StaTerrorStatus2": ["", "obj"],
    # ---- remaining user-facing resource templates (Lua/Java) ----
    "WndSettings_moveTimeout": [None],
    "ShieldInfoTemplate": [None, None, None],
    "ShieldWeaponInfo": [None],
    "SummonDeathling_Info": [None],
    "ResultDescriptions_Bleeding": [None],
    "ResultDescriptions_Burning": [None],
    "ResultDescriptions_Fall": [None],
    "ResultDescriptions_Gas": [None],
    "ResultDescriptions_Hunger": [None],
    "ResultDescriptions_Immured": [None],
    "ResultDescriptions_Necromancy": [None],
    "ResultDescriptions_Necrotism": [None],
    "ResultDescriptions_Ooze": [None],
    "ResultDescriptions_Poison": [None],
    "ResultDescriptions_Unknown": [None],
    "DeferedDamageBuff_Name": [None],
    "DeferedDamageBuff_Info": [None],
    "PortalExit_Desc": [""],
    "Armor_Info1": ["", None],
    "Armor_Info7a": ["", ""],
    "Armor_Info8": [""],
    "MeleeWeapon_Info1a": ["", "", None],
    "MeleeWeapon_Info3a": [""],
    "MeleeWeapon_Info6a": [""],
    "MeleeWeapon_Info6b": [""],
    "MeleeWeapon_Info7a": ["", ""],
    "MeleeWeapon_Info7c": [""],
    "MissileWeapon_Info2": [""],
    "MissileWeapon_Info3": [""],
    "MissileWeapon_Info4": [""],
    "Ring_Info": [""],
    "Ring_Name": [""],
    "Wand_Name": [""],
    "Wand_Wood": [""],
    "Potion_Name": [""],
    "Potion_Info": [""],
    "Scroll_Name": [""],
    "Scroll_Info": [""],
    "Plant_Seed": [""],
    "Spells_NotEnoughSP": [""],
    "Using_Failed_Because_Blind": [""],
    "TomeOfMastery_Choose": [""],
    "Thief_Carries": ["", ""],
    "Thief_Stole": ["", ""],
    "KoboldIcemancer_Killed": [""],
    "Shaman_Killed": [""],
    "Warlock_Killed": [""],
    "WandMaker_Berry2": [""],
    "WandMaker_Dust2": [""],
    "WndHero_StaTitle": [None, ""],
    "Hero_NewLevel": [None],
    "GameScene_Welcome": [None],
    "GameScene_WelcomeBack": [None],
    "WrnExperimental_moveTimeout": [None],
    "WndTranslationLoad_Body": [""],
    "WndTranslationLoad_Use": [""],
    "WndTranslationLoad_Download": [""],
    "PlayerId_linked": [""],
    # ---- remaining user-facing composites (Lua/Java) ----
    "Badges_Info1": [""],
    "Badges_Info2": [""],
    "Badges_Info3": [""],
    "BishopQuest_1_1_InProgress": [None, None],
    "BishopQuest_4_1_InProgress": [None, None],
    "BishopQuest_4_2_InProgress": [None, None],
    "BishopQuest_5_1_InProgress": [None, None],
    "Bishop_great_bless": [None],
    "Bishop_lesser_bless": [None],
    "Bishop_remove_curse": [None],
    "BuffParam_Cooldown": [None],
    "Combo_Combo": [None],
    "ConcreteBlock_Description": [None],
    "Gold_Info": [None],
    "IronKey_FromDepth": [None],
    "ItemSprite_Info1": [None, None],
    "MobAi_status": ["", None],
    "NecromancerRobe_PetLimitReached": [None],
    "Necromancy_NotEnoughSouls": [""],
    "Necromancy_BecameALich": [None],
    "PetInventory_GiveN": [None],
    "PetInventory_TakeN": [None],
    "PlagueDoctorNPC_Quest_Reminder": [None],
    "PlagueDoctorNPC_Quest_Start_Female": [None],
    "PlagueDoctorNPC_Quest_Start_Male": [None],
    "Potion_FoodRefreshed": [""],
    "Potion_Shatter": [""],
    "Ring_Identify": ["", ""],
    "ScrollOfIdentify_Info1": [""],
    "ServiceManNPC_Limit": [None],
    "Spells_NotInOwnBody": [""],
    "Spells_NotTooFast": [""],
    "StartScene_Depth": [None, None],
    "Viscosity_Status": [None],
    "VkPlayLink_done": [""],
    "VkPlayLink_linked": [""],
    "PlayerId_done": [""],
    "WandHolster_Info": [None],
    "WandOfTelekinesis_YouNowHave": [""],
    "WndBag_BuySubtitle": [None],
    "WndFortuneTeller_Instruction": [None],
    "WndInstallingMod_copying_file": [""],
    "WndInstallingMod_deleting_file": [""],
    "WndInstallingMod_skipping_file": [""],
    "WndModSelect_AreYouSure": [""],
    "WndMovieTheatre_Instruction": [None],
    "WndPriest_Heal": [None],
    "WndPriest_Heal_Minions": [None],
    "WndPriest_Instruction2": [None],
    "WndPriest_Instruction_f": [None],
    "WndPriest_Instruction_m": [None],
    "WndTradeItem_Buy": [None],
    "WndTradeItem_BuyAll": [None],
    "WndTradeItem_BuyN": [None, None],
    "WndTradeItem_Sell": [None],
    "WndTradeItem_Sell1": [None],
    "WndTradeItem_SellAll": [None],
    "WndTradeItem_SellN": [None, None],
    # ---- agreement variants and legacy locale-only entries still in printf ----
    "Armor_Identify_f": ["", ""],
    "Ring_Identify_f": ["", ""],
    "Weapon_Identify_f": ["", ""],
    "Carcass_DissectResult": ["", None, ""],
    "Carcass_DevourMessage": [""],
    "BoostyLink_linked": [""],
    # ---- count sentences whose remaining locales were never put on a family ----
    "Armor_Info4": ["", None, None],
    "MeleeWeapon_Info2a": [None],
    "MeleeWeapon_Info2b": [None, None],
    "MissileWeapon_Info1": [None],
    "ShieldStrTemplate": [None],
    "Wand_Damage": [None],
}
# ROLES base keys whose string ids carry a phrase-number suffix (_1.._5)
NUMBERED_KEYS = {"EncumbranceBuff_CharAct"}
# per-locale role lists that override ROLES where the language shapes the
# sentence differently
ROLES_LOCALE = {
    # the third argument stands after "ataku/атаки/ataku" - a genitive in the
    # slavic locales; tr keeps the bare slot there and in the pet lines: its
    # suffix ('nın / 'den / 'ye) is part of the template text already, a ruled
    # role would double it
    **{("values-" + loc, "Char_SmbMissed"): ["", None, "gen"]
       for loc in ("ru", "uk", "pl")},
    ("values-tr", "Char_SmbMissed"): ["", None, ""],
    ("values-tr", "PetInventory_GaveItem"): ["obj", ""],
    ("values-tr", "PetInventory_TookItem"): ["obj", ""],
    # ru/uk "у %2$s" takes the genitive (a stored form of every named being)
    ("values-ru", "PetInventory_TookItem"): ["obj", "gen"],
    ("values-uk", "PetInventory_TookItem"): ["obj", "gen"],
    # pl "wpisałeś %1$s w %2$s" - the armor is a direct object there; ru/uk
    # keep the name as an apposition after "предмете/предмет" (nominative)
    ("values-ru", "Stylus_Inscribed"): ["obj", ""],
    ("values-uk", "Stylus_Inscribed"): ["obj", ""],
    # "from <x>" / "corpse of <x>" - the genitive of the slavic locales
    ("values-pl", "Potion_RuneDissaperaed"): ["gen"],
    ("values-pl", "Accuracy_DecreasedDoctor"): ["gen"],
    ("values-ru", "Carcass_Necromancy"): ["gen"],
    ("values-uk", "Carcass_Necromancy"): ["gen"],
    ("values-pl", "Carcass_Necromancy"): ["gen"],
    **{("values-" + loc, key): roles
       for loc in ("ru", "uk", "pl")
       for key, roles in (
           ("Carcass_Name", ["gen"]),
           ("Carcass_Info", ["gen"]),
           ("Carcass_Devoured", ["gen"]),
           ("Carcass_DissectFailed", ["obj"]),
           ("Carcass_DissectResult_One", ["gen"]),
           ("Carcass_DissectResult_Many", ["gen", None]),
           ("Carcass_Necromancy_Failed", ["gen"]),
       )},
    ("values-ru", "Possess_PossessionFailed"): ["gen"],
    ("values-uk", "Possess_PossessionFailed"): ["gen"],
    ("values-pl", "Possess_PossessionFailed"): ["gen"],
    ("values-tr", "Possess_PossessionFailed"): ["gen"],
    # the wielded armor takes the accusative suffix from the name form itself
    # (bd aksl) - the hardcoded 'i/'yi after the slot goes away with the role
    ("values-tr", "EncumbranceBuff_CharAct_1"): ["obj"],
    ("values-tr", "EncumbranceBuff_CharAct_4"): ["obj"],
    ("values-tr", "EncumbranceBuff_Info"): ["obj"],
    # the AI status pairs (bd bd9t): the case the second slot takes per
    # language - "от/від/od/boi się" + genitive in the slavic locales, "vor"
    # + dative in de, the tr/hu suffix roles, "tarafından" carries no case
    ("values-ru", "Mob_StaFleeingStatus2"): ["", "gen"],
    ("values-uk", "Mob_StaFleeingStatus2"): ["", "gen"],
    ("values-pl", "Mob_StaFleeingStatus2"): ["", "gen"],
    ("values-ru", "Mob_StaTerrorStatus2"): ["", "gen"],
    ("values-uk", "Mob_StaTerrorStatus2"): ["", "gen"],
    ("values-pl", "Mob_StaTerrorStatus2"): ["", "gen"],
    ("values-de", "Mob_StaFleeingStatus2"): ["", "dat"],
    ("values-de", "Mob_StaTerrorStatus2"): ["", "dat"],
    ("values-tr", "Mob_StaFleeingStatus2"): ["", "abl"],
    ("values-tr", "Mob_StaTerrorStatus2"): ["", ""],
    ("values-hu", "Mob_StaFleeingStatus2"): ["", "abl"],
    ("values-hu", "Mob_StaTerrorStatus2"): ["", "abl"],
    # the second movie-theatre line carries two counts (watched, total); the
    # locales not on the shared Nlg_Times families keep their wording with two
    # plain number slots
    **{("values-" + loc, "WndMovieTheatre_Instruction_2"): [None, None]
       for loc in ("hu", "in", "ja", "ko", "ms", "pl", "tr", "vi", "zh-rCN", "zh-rTW")},
}
ARRAYS = {"Char_Hit", "Char_Defeat", "Char_Kill", "Char_Stole"}

# The enchantment (weapon glyph) name arrays (2026-12-26): <Kind>_Name was
# read as a _0/_1/_2 array by index; it is an agreement base now. Every
# locale carries the base (the masculine form), the languages whose adjective
# agrees with the weapon's gender add _n/_f, the rest differ by drift only
# (pl carries three identical forms - no data to derive a variant from).
# values/ keeps the array: mods reference the ids by name.
NAME_ARRAYS = {"Death", "Fire", "Horror", "Instability", "Leech", "Luck",
               "Paralysis", "Piercing", "Poison", "Slow", "Swing"}
NAME_VARIANTS = {"values-ru": "nf", "values-uk": "nf",
                 "values-ar": "f", "values-he": "f"}
SUFFIX_OF = {0: "n", 2: "f"}
NAME_UNTRANSLATED = {("values-ar", "Poison"), ("values-he", "Slow")}
# third argument of Char_Stole ("stole an item from <victim>")
STOLE_VICTIM = {
    "values": "", "values-ar": "", "values-es": "", "values-fr": "", "values-in": "",
    "values-it": "", "values-ms": "", "values-nl": "", "values-pt-rBR": "",
    "values-el": "", "values-vi": "", "values-zh-rCN": "", "values-zh-rTW": "",
    "values-ja": "", "values-ko": "", "values-he": "",
    "values-ru": "gen", "values-uk": "gen", "values-pl": "gen",
    "values-de": "dat", "values-tr": "abl", "values-hu": "abl",
}

# variants a locale is missing altogether: value taken from the masculine form
# unless an explicit text is given (key -> text), feminine / neuter by language.
# The combat messages are NOT here: since bd y0gd they are collapsed to the
# base key plus suffix variants, and a legacy _0/_1/_2 inserted back would
# fight that (the rebase resolution of the bot commits removed them).
NEW_VARIANTS = {
    "values-ar": {
        "Char_StaDodged_0": "تجنبت",
        # the AI status lines the locale never carried (bd bd9t - the floating
        # labels were empty over ar). Nominal "في حالة" shapes: the finite ar
        # verb agrees in gender and these labels render without the agreement
        # machinery, so the verb family is avoided on purpose
        "Mob_StaWanderingStatus": "{0} في حالة تجوال",
        "Mob_StaHuntingStatus2": "{0} في مطاردة {1:obj}",
        "Mob_StaTerrorStatus": "{0} في حالة ذعر",
        "Mob_StaTerrorStatus2": "{0} في حالة ذعر من {1:obj}",
        "Mob_StaPassiveStatus": "{0} في حالة خمول",
        "Mob_StaGuardStatus": "{0} على الحراسة",
        "Mob_StaHeroPartyStatus": "{0} في صف المجموعة",
        "Mob_StaControlledStatus": "{0} تحت سيطرة قوى شريرة",
    },
    "values-he": {
        "Char_StaDodged_0": "התחמק", "Char_StaDodged_2": "התחמקה",
        # the same fills for he: the he present tense is a gendered
        # participle, so these labels use nominal / prepositional shapes
        "Mob_StaWanderingStatus": "{0} במצב שיטוט",
        "Mob_StaTerrorStatus": "{0} במצב בהלה",
        "Mob_StaTerrorStatus2": "{0} במצב בהלה מפני {1:obj}",
        "Mob_StaPassiveStatus": "{0} במצב רדום",
        "Mob_StaGuardStatus": "{0} על המשמר",
        "Mob_StaHeroPartyStatus": "{0} בעקבות הקבוצה",
        "Mob_StaAmokStatus": "{0} במצב השתוללות",
        "Mob_StaControlledStatus": "{0} תחת שליטה מרושעת",
    },
    "values-zh-rCN": {
        "Mob_StaHeroPartyStatus": "这个{0}正在跟随队伍",
    },
    "values-zh-rTW": {
        "Mob_StaHeroPartyStatus": "這個 {0} 正在跟隊伍",
    },
}

# whole-message rewrites where the existing translation carries a verb that
# agrees with a gender the argument does not have (an item of any gender, an
# unknown mob): the sentence is reshaped to keep it grammatical over anything
OVERRIDES = {
    # pl past tense agrees: the flying thing may be of any gender -> present
    ("values-pl", "Potion_ItemFliesAway"): "{0} odlatuje w nieznane...",
    # pl "została ulepszona" is feminine over an item of any gender -> the
    # impersonal -no form
    ("values-pl", "ArmorKit_Upgraded"): "Dzięki zestawowi narzędzi ulepszono: {0}.",
    # pl "To jest poziom %1$d %2$s" is word-by-word English: reworded
    ("values-pl", "CharInfo_Level"): "To jest {1} na poziomie {0}.",
    # ru "с %s" asks for the instrumental: regrouped on the genitive instead
    ("values-ru", "WndItemAlchemy_Title"): "Рецепты алхимии для предмета {0}",
    # ru "что _%s_ был продолжением" binds the copula to the weapon's gender ->
    # the dash construction carries no agreement
    ("values-ru", "GoldenStatue_Desc"):
        "Верится с трудом, но эта восхитительная статуя не является обычной "
        "декорацией, напротив, это коварный монстр, поджидающий беспечного "
        "искателя приключений. На первый взгляд тебе могло показаться, что "
        "рука этой статуи — это на самом деле _{0}_.",

    # ---- the pre-existing conversions of the combat messages ----
    ("values-de", "Char_Stole_0"): "{0} hat {1:obj} von {2:dat} gestohlen!",
    ("values-de", "Char_Stole_1"): "{0} hat {1:obj} von {2:dat} gestohlen!",
    ("values-de", "Char_Stole_2"): "{0} hat {1:obj} von {2:dat} gestohlen!",
    ("values-tr", "Char_Stole_0"): "{0} {2:abl} {1:obj} çaldı!",
    ("values-tr", "Char_Stole_1"): "{0} {2:abl} {1:obj} çaldı!",
    ("values-tr", "Char_Stole_2"): "{0} {2:abl} {1:obj} çaldı!",
    # Polish has a feminine and a neuter past tense that the file never carried
    ("values-pl", "Char_Hit_0"): " {0} uderzyło {1:obj}",
    ("values-pl", "Char_Hit_2"): " {0} uderzyła {1:obj}",
    ("values-pl", "Char_Defeat_0"): "{0} pokonało {1:obj}",
    ("values-pl", "Char_Defeat_2"): "{0} pokonała {1:obj}",
    ("values-pl", "Char_Kill_0"): "{0} zabiło Cię...",
    ("values-pl", "Char_Kill_2"): "{0} zabiła Cię...",
    ("values-pl", "Char_Stole_0"): "{0} ukradło {1:obj} od {2:gen}",
    ("values-pl", "Char_Stole_1"): "{0} ukradł {1:obj} od {2:gen}",
    ("values-pl", "Char_Stole_2"): "{0} ukradła {1:obj} od {2:gen}",
    # Spanish: the personal "a" belongs to the object form ("al héroe"), not to the sentence
    ("values-es", "Char_Hit_0"): "{0} golpea {1:obj}", ("values-es", "Char_Hit_1"): "{0} golpea {1:obj}",
    ("values-es", "Char_Hit_2"): "{0} golpea {1:obj}",
    ("values-es", "Char_Defeat_0"): "{0} derrotó {1:obj}", ("values-es", "Char_Defeat_1"): "{0} derrotó {1:obj}",
    ("values-es", "Char_Defeat_2"): "{0} derrotó {1:obj}",
    ("values-es", "Char_Stole_0"): "{0} robó {1:obj} de {2}!", ("values-es", "Char_Stole_1"): "{0} robó {1:obj} de {2}!",
    ("values-es", "Char_Stole_2"): "{0} robó {1:obj} de {2}!",
    ("values-hu", "Char_Stole_0"): "{0} ellopta: {1:obj} innen: {2:abl}!",
    ("values-hu", "Char_Stole_1"): "{0} ellopta: {1:obj} innen: {2:abl}!",
    ("values-hu", "Char_Stole_2"): "{0} ellopta: {1:obj} innen: {2:abl}!",
    # the en article moves out of the template into the derivation (bd aksl):
    # {0:indef} over the ring renders the same "a/an" the template baked
    ("values", "Ring_BuffKnown"): "This is {0:indef}",

    # ---- the kill descriptions drop the code-side "a/an" (bd lvxv): the
    # killer entity goes into the slot, en and the stored-Indef article
    # languages ask for {0:indef}, pl the stored accusative; ru/uk keep the
    # bare parenthetical apposition, the rest the bare name they show today
    ("values", "ResultDescriptions_Mob"): "Killed by {0:indef} on level {1}",
    ("values-fr", "ResultDescriptions_Mob"): "Tué par {0:indef} à l\\'étage {1}",
    ("values-it", "ResultDescriptions_Mob"): "Ucciso da {0:indef} nel livello {1}",
    ("values-es", "ResultDescriptions_Mob"): "Asesinado por {0:indef} en el nivel {1}",
    ("values-pt-rBR", "ResultDescriptions_Mob"): "Morto por {0:indef} no nível {1}",
    ("values-nl", "ResultDescriptions_Mob"): "Gedood door {0:indef} op niveau {1}",
    ("values-de", "ResultDescriptions_Mob"): "Ist durch {0:indef} auf Ebene {1} gestorben",
    ("values-pl", "ResultDescriptions_Mob"): "Zabity przez {0:obj} na poziomie {1}",
    # the crystal chest: en derives its a/an, the other locales keep the bare
    # name (they received the English article through the code wrapper before)
    ("values", "WndInfoItem_Inside"):
        "You can see {0:indef} inside, but to open the chest you need a golden key.",
    ("values", "Plant_Info"):
        "Throw this seed to the place where you want to grow {0:indef}.\\n\\n{1}",

    # ---- the AI status lines (bd bd9t) ----
    # Demonstratives that agree with the name's gender drop (de Dieser/Diese,
    # nl Deze, fr Ce/Cette, it Questo/Questa, es/pt Este/Esta, ru Этот, uk Цей,
    # pl Ten, el ο/η): the status label must render over any mob kind.
    # Masculine participles over a feminine subject (es/it/fr/pt horrorizado /
    # inorridito / terrifié, pl przestraszył/przerażony/objęty, uk налякав /
    # наляканий) become gender-free shapes.  Glued printf defects (de
    # "Dieser%1$sflieht", es "%1$sestá", pt "por%2$s", pl leading space) fixed.
    # ar keeps its nominal "في حالة" family; he its nominal "במצב" family.

    # -- default (en)
    ("values", "Mob_StaHuntingStatus2"): "This {0} is hunting {1:obj}",
    ("values", "Mob_StaFleeingStatus2"): "This {0} is fleeing from {1:obj}",
    ("values", "Mob_StaTerrorStatus2"): "This {0} is horrified by {1:obj}",

    # -- de (also: "%s jagd" -> jagt; "Dieser%1$sist" glue; wegen->vor + dat)
    ("values-de", "Mob_StaSleepingStatus"): "{0} schläft",
    ("values-de", "Mob_StaWanderingStatus"): "{0} läuft herum",
    ("values-de", "Mob_StaHuntingStatus"): "{0} jagt",
    ("values-de", "Mob_StaFleeingStatus"): "{0} flüchtet",
    ("values-de", "Mob_StaTerrorStatus"): "{0} ist entsetzt.",
    ("values-de", "Mob_StaPassiveStatus"): "{0} wartet ab",
    ("values-de", "Mob_StaGuardStatus"): "{0} bewacht",
    ("values-de", "Mob_StaHeroPartyStatus"): "{0} folgt der Gruppe",
    ("values-de", "Mob_StaAmokStatus"): "{0} läuft Amok",
    ("values-de", "Mob_StaControlledStatus"): "{0} ist in unheiligem Besitz",
    ("values-de", "Mob_StaHuntingStatus2"): "{0} jagt {1:obj}",
    ("values-de", "Mob_StaFleeingStatus2"): "{0} flieht vor {1:dat}",
    ("values-de", "Mob_StaTerrorStatus2"): "{0} ist entsetzt vor {1:dat}",

    # -- es (glues "%1$sestá"; horrizado typo + participle; pasivo; drop Este)
    ("values-es", "Mob_StaTerrorStatus"): "{0} tiene miedo.",
    ("values-es", "Mob_StaPassiveStatus"): "{0} no hace nada",
    ("values-es", "Mob_StaGuardStatus"): "{0} está de guardia",
    ("values-es", "Mob_StaHeroPartyStatus"): "{0} sigue al grupo",
    ("values-es", "Mob_StaAmokStatus"): "{0} está corriendo sin control",
    ("values-es", "Mob_StaControlledStatus"): "{0} está bajo posesión impía.",
    ("values-es", "Mob_StaHuntingStatus2"): "{0} está buscando {1:obj}",
    ("values-es", "Mob_StaFleeingStatus2"): "{0} está escapando de {1:obj}",
    ("values-es", "Mob_StaTerrorStatus2"): "{0} tiene miedo de {1:obj}",

    # -- fr (drop Ce; terrifié participle -> avoir peur; passif -> ne bouge pas)
    ("values-fr", "Mob_StaSleepingStatus"): "{0} dort",
    ("values-fr", "Mob_StaWanderingStatus"): "{0} vagabonde",
    ("values-fr", "Mob_StaHuntingStatus"): "{0} chasse",
    ("values-fr", "Mob_StaFleeingStatus"): "{0} prend la fuite",
    ("values-fr", "Mob_StaTerrorStatus"): "{0} a peur.",
    ("values-fr", "Mob_StaPassiveStatus"): "{0} ne bouge pas",
    ("values-fr", "Mob_StaGuardStatus"): "{0} monte la garde",
    ("values-fr", "Mob_StaHeroPartyStatus"): "{0} suit le groupe",
    ("values-fr", "Mob_StaAmokStatus"): "{0} pète un plomb",
    ("values-fr", "Mob_StaHuntingStatus2"): "{0} chasse {1:obj}",
    ("values-fr", "Mob_StaFleeingStatus2"): "{0} fuit {1:obj}",
    ("values-fr", "Mob_StaTerrorStatus2"): "{0} a peur de {1:obj}",

    # -- he (בורח/צד masculine participles -> the nominal במצב family)
    ("values-he", "Mob_StaSleepingStatus"): "{0} במצב שינה",
    ("values-he", "Mob_StaHuntingStatus"): "{0} במצב ציד",
    ("values-he", "Mob_StaHuntingStatus2"): "{0} במצב ציד של {1:obj}",
    ("values-he", "Mob_StaFleeingStatus"): "{0} במצב מנוסה",
    ("values-he", "Mob_StaFleeingStatus2"): "{0} במצב מנוסה מ-{1:obj}",

    # -- it (drop Questo; inorridito/impazzito participles; passivo)
    ("values-it", "Mob_StaSleepingStatus"): "{0} sta dormendo.",
    ("values-it", "Mob_StaWanderingStatus"): "{0} sta girovagando.",
    ("values-it", "Mob_StaHuntingStatus"): "{0} sta cacciando.",
    ("values-it", "Mob_StaFleeingStatus"): "{0} sta fuggendo.",
    ("values-it", "Mob_StaTerrorStatus"): "{0} ha paura.",
    ("values-it", "Mob_StaPassiveStatus"): "{0} non fa nulla.",
    ("values-it", "Mob_StaGuardStatus"): "{0} sta facendo la guardia",
    ("values-it", "Mob_StaHeroPartyStatus"): "{0} sta seguendo il gruppo",
    ("values-it", "Mob_StaAmokStatus"): "{0} sta impazzendo",
    ("values-it", "Mob_StaControlledStatus"): "{0} è sotto una possessione maledetta",
    ("values-it", "Mob_StaHuntingStatus2"): "{0} sta cacciando {1:obj}",
    ("values-it", "Mob_StaFleeingStatus2"): "{0} fugge da {1:obj}",
    ("values-it", "Mob_StaTerrorStatus2"): "{0} ha paura di {1:obj}",

    # -- pt-rBR (drop Este; horrorizado participle -> com medo; "por%2$s" glue)
    ("values-pt-rBR", "Mob_StaTerrorStatus"): "{0} está com medo",
    ("values-pt-rBR", "Mob_StaPassiveStatus"): "{0} não faz nada",
    ("values-pt-rBR", "Mob_StaGuardStatus"): "{0} está guardando",
    ("values-pt-rBR", "Mob_StaHeroPartyStatus"): "{0} está seguindo o grupo",
    ("values-pt-rBR", "Mob_StaControlledStatus"): "{0} está sob possessão maligna",
    ("values-pt-rBR", "Mob_StaTerrorStatus2"): "{0} está com medo de {1:obj}",

    # -- nl (drop Deze)
    ("values-nl", "Mob_StaSleepingStatus"): "{0} slaapt",
    ("values-nl", "Mob_StaWanderingStatus"): "{0} dwaalt rond.",
    ("values-nl", "Mob_StaHuntingStatus"): "{0} jaagt",
    ("values-nl", "Mob_StaFleeingStatus"): "{0} vlucht",
    ("values-nl", "Mob_StaTerrorStatus"): "{0} is verschrikt",
    ("values-nl", "Mob_StaPassiveStatus"): "{0} is passief",
    ("values-nl", "Mob_StaGuardStatus"): "{0} bewaakt",
    ("values-nl", "Mob_StaHeroPartyStatus"): "{0} volgt de groep",
    ("values-nl", "Mob_StaControlledStatus"): "{0} is onder onheilige bezetenheid",
    ("values-nl", "Mob_StaHuntingStatus2"): "{0} jaagt op {1:obj}",
    ("values-nl", "Mob_StaFleeingStatus2"): "{0} vlucht voor {1:obj}",
    ("values-nl", "Mob_StaTerrorStatus2"): "{0} is in vrees voor {1:obj}",

    # -- ru (drop Этот; the possession line takes the genitive of the being)
    ("values-ru", "Mob_StaHeroPartyStatus"): "{0} следует за группой",
    ("values-ru", "Mob_StaControlledStatus"): "Воля существа {0:gen} сломлена одержимостью",

    # -- uk (drop Цей; налякав/наляканий masculine -> у жаху)
    ("values-uk", "Mob_StaHuntingStatus2"): "{0} полює на {1:obj}",
    ("values-uk", "Mob_StaFleeingStatus2"): "{0} рятується від {1:gen}",
    ("values-uk", "Mob_StaTerrorStatus2"): "{0} у жаху від {1:gen}",
    ("values-uk", "Mob_StaTerrorStatus"): "{0} у жаху",
    ("values-uk", "Mob_StaGuardStatus"): "{0} на варті",
    ("values-uk", "Mob_StaHeroPartyStatus"): "{0} слідує за групою",
    ("values-uk", "Mob_StaControlledStatus"): "{0} під нечестивим контролем",

    # -- pl (drop Ten; leading space; przestraszył się / przerażony /
    #    przyjazny masculine; przed + instrumental -> od + genitive)
    ("values-pl", "Mob_StaHuntingStatus2"): "{0} poluje na {1:obj}",
    ("values-pl", "Mob_StaFleeingStatus2"): "{0} ucieka od {1:gen}",
    ("values-pl", "Mob_StaTerrorStatus2"): "{0} boi się {1:gen}",
    ("values-pl", "Mob_StaTerrorStatus"): "{0} boi się!",
    ("values-pl", "Mob_StaPassiveStatus"): "{0} próżnuje",
    ("values-pl", "Mob_StaGuardStatus"): "{0} pilnuje",
    ("values-pl", "Mob_StaHeroPartyStatus"): "{0} podąża za grupą",
    ("values-pl", "Mob_StaControlledStatus"): "{0} jest pod władaniem siły nieczystej",

    # -- hu (ettől: / általa: shapes -> the ruled ablative; vadászik needs a
    #    sublative the rule set does not carry -> üldözi + accusative;
    #    leading space of the possession line)
    ("values-hu", "Mob_StaHuntingStatus2"): "{0} üldözi {1:obj}",
    ("values-hu", "Mob_StaFleeingStatus2"): "{0} menekül {1:abl}.",
    ("values-hu", "Mob_StaTerrorStatus2"): "{0} megriadt {1:abl}.",
    ("values-hu", "Mob_StaControlledStatus"): "{0} - átkozott megszállás alatt",

    # -- tr (the glued "avlıyor" and the hardcoded 'den/dan suffix - the ruled
    #    ablative renders it; gruba takip ediyor word order)
    ("values-tr", "Mob_StaHuntingStatus2"): "Bu {0}, {1:obj} avlıyor.",
    ("values-tr", "Mob_StaFleeingStatus2"): "Bu {0}, {1:abl} kaçıyor.",
    ("values-tr", "Mob_StaHeroPartyStatus"): "Bu {0}, grubu takip ediyor.",

    # -- ar (the masculine verbs -> the nominal family; the missing
    #    Status2 pair is filled by NEW_VARIANTS)
    ("values-ar", "Mob_StaSleepingStatus"): "{0} في حالة نوم",
    ("values-ar", "Mob_StaHuntingStatus"): "{0} في حالة مطاردة",
    ("values-ar", "Mob_StaFleeingStatus"): "{0} في حالة هروب",
    ("values-ar", "Mob_StaFleeingStatus2"): "{0} في حالة هروب من {1:obj}",

    # -- el (the masculine article of the guard / party lines drops - the
    #    colon-label style carries no article)
    ("values-el", "Mob_StaGuardStatus"): "{0} φυλάει",
    ("values-el", "Mob_StaHeroPartyStatus"): "{0} ακολουθεί την παρέα",

    # -- ja (the particle space before は)
    ("values-ja", "Mob_StaSleepingStatus"): "{0}は眠っている",
    ("values-ja", "Mob_StaWanderingStatus"): "{0}は彷徨っている",
    ("values-ja", "Mob_StaHuntingStatus"): "{0}は狩りをしている",
    ("values-ja", "Mob_StaFleeingStatus"): "{0}は逃げている",
    ("values-ja", "Mob_StaGuardStatus"): "{0}は警戒中",

    # -- ko (쫒고 -> 쫓고; "(으)로부터" is baked text, the slot stays bare)
    ("values-ko", "Mob_StaHuntingStatus2"): "이 {0:topic} {1:obj} 쫓고 있습니다",
    ("values-ko", "Mob_StaFleeingStatus2"): "이 {0:topic} {1}으로부터 달아나고 있습니다",

    # -- vi (Đây / the object classifier Chiếc -> Con)
    ("values-vi", "Mob_StaHuntingStatus"): "{0} này đang săn bắn",
    ("values-vi", "Mob_StaHeroPartyStatus"): "Con {0} này đang theo đoàn",
    ("values-vi", "Mob_StaFleeingStatus2"): "Con {0} này đang chạy trốn khỏi {1:obj}",

    # -- hu (the "Ez a" demonstrative cannot pick the a/az article allomorph
    #    over a name - the plain name serves; the Amok/Terror shapes already
    #    carry the (z) linking form)
    ("values-hu", "Mob_StaSleepingStatus"): "{0} alszik",
    ("values-hu", "Mob_StaWanderingStatus"): "{0} kóborol",
    ("values-hu", "Mob_StaHuntingStatus"): "{0} vadászik",
    ("values-hu", "Mob_StaFleeingStatus"): "{0} menekül",
    ("values-hu", "Mob_StaPassiveStatus"): "{0} békés",
    ("values-hu", "Mob_StaHeroPartyStatus"): "{0} követi a párt",

    # -- ms (the "limp and powerless" reading -> is being passive)
    ("values-ms", "Mob_StaPassiveStatus"): "{0} ini sedang pasif",

    # ---- remaining user-facing composites: stale stray characters and
    # glued slots exposed by the template conversion ----
    ("values-ru", "BuffParam_Cooldown"): "Время: {0}",
    ("values-ru", "WndInstallingMod_deleting_file"): "Удаляем {0}",
    ("values-ko", "WndInstallingMod_skipping_file"): "{0} 건너뛰는 중",
    ("values-ms", "WndTradeItem_BuyN"): "Beli {0} dengan harga {1}g",
    ("values-de", "WndTradeItem_SellN"): "Verkaufe {0} für {1} g",
    ("values-es-rMX", "WndTradeItem_BuyN"): "Compra {0} por {1}G",
    ("values-es-rMX", "WndTradeItem_Sell1"): "Vendo 1 por {0}G",
    ("values-uk", "Spells_NotInOwnBody"):
        "Ти не можеш використовувати {0}, доки твоя душа поза тілом.",
    ("values-ko", "Necromancy_NotEnoughSouls"):
        "당신은 \\\"{0}\\\"마법을 시전하기에 충분한 영혼이 없습니다.",
    ("values-hy", "Potion_FoodRefreshed"): "{0} այժմ նայվում է ուտելի",
    ("values-pl", "MobAi_status"): "To {0} jest {1}",
}

# gender suffix variants a locale is missing over an agreement-bearing
# sentence: the argument entity drives the variant at run time
# (Nlg.luaMsg1 / Nlg.msg - a suffix wins over the plain base)
SUFFIX_VARIANTS = {
    "values-ru": {
        # "%s впал в неистовство!" binds the past tense to the brute
        "Brute_Enraged": {"_n": "{0} впало в неистовство!", "_f": "{0} впала в неистовство!"},
        "Heal_Cast": {"_f": "{0} исцелена.", "_n": "{0} исцелено."},
        "CharmSpell_Cast": {"_f": "{0} очарована.", "_n": "{0} очаровано."},
    },
    "values-uk": {
        "Brute_Enraged": {"_n": "{0} розлютилося!", "_f": "{0} розлютилася!"},
        "Heal_Cast": {"_f": "{0} загоєна.", "_n": "{0} загоєно."},
        "CharmSpell_Cast": {"_f": "{0} закохнена.", "_n": "{0} закохнене."},
    },
    "values-pl": {
        "Brute_Enraged": {"_n": "{0} wpadło w szał!", "_f": "{0} wpadła w szał!"},
        "Heal_Cast": {"_f": "{0} jest leczona.", "_n": "{0} jest leczone."},
        "CharmSpell_Cast": {"_m": "{0} zostało urokliwy.", "_f": "{0} została urokliwa."},
    },
}

# Korean resolves its particles through roles
KO = [
    (re.compile(r"%1\$s ?이/가"), "{0:subj}"), (re.compile(r"%1\$s이\(가\)"), "{0:subj}"),
    (re.compile(r"%s ?이/가"), "{0:subj}"), (re.compile(r"%s\(이\)가"), "{0:subj}"),
    (re.compile(r"%2\$s ?을/를"), "{1:obj}"), (re.compile(r"%2\$s을\(를\)"), "{1:obj}"),
    (re.compile(r"%2\$s를"), "{1:obj}"), (re.compile(r"%2\$s을"), "{1:obj}"),
    (re.compile(r"%1\$s가"), "{0:subj}"), (re.compile(r"%s를"), "{0:obj}"), (re.compile(r"%s을"), "{0:obj}"),
    # the topic particle (bd bd9t: the AI status lines are topic constructions)
    (re.compile(r"%1\$s ?은/는"), "{0:topic}"), (re.compile(r"%1\$s은\(는\)"), "{0:topic}"),
    (re.compile(r"%1\$s는"), "{0:topic}"),
    (re.compile(r"%s ?은/는"), "{0:topic}"), (re.compile(r"%s은\(는\)"), "{0:topic}"),
    (re.compile(r"%s는"), "{0:topic}"),
]


# ---- counts ----
# A count slot {0:#Family} renders the number with the plural family
# Family_<category> of the language (CLDR category of that number).  The
# families below are shared by every sentence that counts; the sentences keep
# their translation with the count phrase cut out.  Languages not listed keep
# their printf sentence (their count words do not inflect).
FAMILIES = {
    "values": {"Nlg_Points": {"one": "{0} point", "other": "{0} points"},
               "Nlg_StrPoints": {"one": "{0} point of strength", "other": "{0} points of strength"},
               "Nlg_Times": {"one": "{0} time", "other": "{0} times"}},
    "values-de": {"Nlg_Points": {"one": "{0} Punkt", "other": "{0} Punkte"},
                  "Nlg_StrPoints": {"one": "{0} Stärkepunkt", "other": "{0} Stärkepunkte"},
                  "Nlg_Times": {"one": "{0} Mal", "other": "{0} Mal"}},
    "values-nl": {"Nlg_Points": {"one": "{0} punt", "other": "{0} punten"},
                  "Nlg_StrPoints": {"one": "{0} krachtspunt", "other": "{0} krachtspunten"},
                  "Nlg_Times": {"one": "{0} keer", "other": "{0} keer"}},
    "values-fr": {"Nlg_Points": {"one": "{0} point", "other": "{0} points"},
                  "Nlg_StrPoints": {"one": "{0} point de force", "other": "{0} points de force"},
                  "Nlg_Times": {"one": "{0} fois", "other": "{0} fois"}},
    "values-es": {"Nlg_Points": {"one": "{0} punto", "other": "{0} puntos"},
                  "Nlg_StrPoints": {"one": "{0} punto de fuerza", "other": "{0} puntos de fuerza"},
                  "Nlg_Times": {"one": "{0} vez", "other": "{0} veces"}},
    "values-it": {"Nlg_Points": {"one": "{0} punto", "other": "{0} punti"},
                  "Nlg_StrPoints": {"one": "{0} punto di forza", "other": "{0} punti di forza"},
                  "Nlg_Times": {"one": "{0} volta", "other": "{0} volte"}},
    "values-pt-rBR": {"Nlg_Points": {"one": "{0} ponto", "other": "{0} pontos"},
                      "Nlg_StrPoints": {"one": "{0} ponto de força", "other": "{0} pontos de força"},
                      "Nlg_Times": {"one": "{0} vez", "other": "{0} vezes"}},
    "values-el": {"Nlg_Points": {"one": "{0} πόντο", "other": "{0} πόντοι"},
                  "Nlg_Times": {"one": "{0} φορά", "other": "{0} φορές"}},
    "values-ru": {"Nlg_Points": {"one": "{0} единица", "few": "{0} единицы", "many": "{0} единиц"},
                  "Nlg_StrPoints": {"one": "{0} очко силы", "few": "{0} очка силы", "many": "{0} очков силы"},
                  "Nlg_Times": {"one": "{0} раз", "few": "{0} раза", "many": "{0} раз"}},
    "values-uk": {"Nlg_Points": {"one": "{0} одиниця", "few": "{0} одиниці", "many": "{0} одиниць"},
                  "Nlg_StrPoints": {"one": "{0} очко сили", "few": "{0} очка сили", "many": "{0} очок сили"},
                  "Nlg_Times": {"one": "{0} раз", "few": "{0} рази", "many": "{0} разів"}},
    "values-pl": {"Nlg_Points": {"one": "{0} punkt", "few": "{0} punkty", "many": "{0} punktów"},
                  # after "do" (up to) the count stands in the genitive
                  "Nlg_PointsGen": {"one": "{0} punktu", "few": "{0} punktów", "many": "{0} punktów"},
                  "Nlg_StrPoints": {"one": "{0} punkt Siły", "few": "{0} punkty Siły", "many": "{0} punktów Siły"},
                  "Nlg_ComboHits": {"one": "{0} ciosu", "few": "{0} ciosów", "many": "{0} ciosów"}},
    "values-ar": {"Nlg_Points": {"zero": "{0} نقطة", "one": "{0} نقطة", "two": "{0} نقطتان",
                                 "few": "{0} نقاط", "many": "{0} نقطة", "other": "{0} نقطة"},
                  "Nlg_StrPoints": {"zero": "{0} نقطة قوة", "one": "{0} نقطة قوة", "two": "{0} نقطتا قوة",
                                    "few": "{0} نقاط قوة", "many": "{0} نقطة قوة", "other": "{0} نقطة قوة"},
                  "Nlg_ComboHits": {"zero": "ضربة", "one": "ضربة", "two": "ضربتان", "few": "ضربات",
                                    "many": "ضربة", "other": "ضربة"}},
    "values-he": {"Nlg_ComboHits": {"one": "{0} מכה קומבו!", "two": "{0} מכות קומבו!", "other": "{0} מכות קומבו!"},
                  "Nlg_Times": {"one": "{0} פעם", "two": "{0} פעמיים", "other": "{0} פעמים"}},
}

COUNT_KEYS = {
    "values": {
        "MeleeWeapon_Info2a": "Its average damage is {0:#Nlg_Points} per hit.",
        "MeleeWeapon_Info2b": "Its typical average damage is {0:#Nlg_Points} per hit and usually it requires {1:#Nlg_StrPoints}.",
        "MissileWeapon_Info1": "\\n\\nAverage damage of this weapon equals to {0:#Nlg_Points} per hit.",
        "Wand_Damage": "When this wand is used as a melee weapon, its average damage is {0:#Nlg_Points} per hit.",
        "Armor_Info4": "\\n\\nTypical {0} provides damage absorption up to {1:#Nlg_Points} per attack and requires {2:#Nlg_StrPoints}.",
        "ShieldStrTemplate": "Wearer of the shield should have at least {0:#Nlg_StrPoints} to use it properly.",
        "WndMovieTheatre_Instruction_2": "You watched {0} out of {1:#Nlg_Times}. You will get an additional opportunity to watch a movie for every new hero level reached.",
    },
    "values-de": {
        "MeleeWeapon_Info2a": "Der typische Schaden dieser Waffe sind {0:#Nlg_Points} pro Treffer.",
        "MeleeWeapon_Info2b": "Der typische Schaden dieser Waffe sind {0:#Nlg_Points} pro Treffer, normalerweise benötigt ein Angriff {1:#Nlg_StrPoints}.",
        "MissileWeapon_Info1": "\\n\\nDer durchschnittliche Schaden dieser Waffe ist {0:#Nlg_Points} pro Treffer.",
        "Wand_Damage": "Wenn dieser Zauberstab im Nahkampf benutzt wird, beträgt der durchschnittliche Schaden {0:#Nlg_Points} pro Treffer.",
        "Armor_Info4": "\\n\\n\\nEine typische {0} absorbiert bis zu {1:#Nlg_Points} pro Angriff und benötigt {2:#Nlg_StrPoints}.",
        "ShieldStrTemplate": "Die Trägerin oder der Träger des Schilds sollte mindestens {0:#Nlg_StrPoints} besitzen, um ihn richtig benutzen zu können.",
        "WndMovieTheatre_Instruction_2": "Du hast {0} von {1:#Nlg_Times} geguckt. Du wirst zusätzliche Gelegenheiten um Filme zu gucken erhalten, für jeden neuen Level.",
    },
    "values-nl": {
        "MissileWeapon_Info1": "\\n\\nDe gemiddelde schade van dit wapen is {0:#Nlg_Points} per slag.",
        "Wand_Damage": "Wanneer deze toverstok als slagwapen wordt gebruikt, is de gemiddelde schade {0:#Nlg_Points} per slag.",
        "Armor_Info4": "\\n\\nTypische {0} biedt schadeabsorptie tot {1:#Nlg_Points} per aanval en vereist {2:#Nlg_StrPoints}.",
        "ShieldStrTemplate": "De drager van het schild moet minimaal {0:#Nlg_StrPoints} hebben om het goed te kunnen gebruiken.",
        "WndMovieTheatre_Instruction_2": "Je hebt {0} van de {1:#Nlg_Times} gekeken. Je krijgt een extra kans om een film te kijken voor elk nieuw heldenniveau dat je bereikt.",
    },
    "values-fr": {
        "MeleeWeapon_Info2a": "Ses dommages moyens sont de {0:#Nlg_Points} par coup.",
        "MissileWeapon_Info1": "\\nLes dommages moyens de cette arme sont de {0:#Nlg_Points} par coup.",
        "Wand_Damage": "Quand cette baguette est utilisée comme arme de mêlée, ses dommages moyens sont de {0:#Nlg_Points} par coup.",
        "Armor_Info4": "\\n\\nUne {0} typique procure jusqu\\'à {1:#Nlg_Points} d\\'absorption de dégâts par attaque et requiert {2:#Nlg_StrPoints}.",
        "ShieldStrTemplate": "L\\'utilisateur du bouclier doit avoir au moins {0:#Nlg_StrPoints} pour l\\'utiliser correctement.",
        "WndMovieTheatre_Instruction_2": "Vous avez regardé {0} parmi les {1:#Nlg_Times} disponibles. Vous pourrez voir un film de plus à chaque nouveau niveau de héros que vous atteindrez. ",
    },
    "values-es": {
        "MeleeWeapon_Info2a": "Su daño promedio es de {0:#Nlg_Points} por golpe",
        "MissileWeapon_Info1": "\\n\\n\\nEl daño promedio de esta arma de {0:#Nlg_Points} por golpe.",
        "Wand_Damage": "Cuando esta varita es utilizada como arma cuerpo a cuerpo, su promedio de daño es de {0:#Nlg_Points} por golpe.",
        "Armor_Info4": "\\n\\n\\nLa típica {0} te protege de hasta {1:#Nlg_Points} de daño por ataque y requiere {2:#Nlg_StrPoints}.",
        "ShieldStrTemplate": "El portador del escudo debe tener al menos {0:#Nlg_StrPoints} para usarlo apropiadamente.",
        "WndMovieTheatre_Instruction_2": "Ha visto {0} de {1:#Nlg_Times}. Tendrá oportunidades adicionales de ver películas, por cada nivel que suba el héroe. ",
    },
    "values-it": {
        "MeleeWeapon_Info2a": "il suo massimo danno è di {0:#Nlg_Points} per colpo.",
        "MissileWeapon_Info1": "\\n\\n\\nIl danno medio di quest\\'arma equivale a {0:#Nlg_Points} per colpo. ",
        "Wand_Damage": "Quando questa bacchetta viene usata come arma da mischia, il suo danno medio è di {0:#Nlg_Points} per colpo.",
        "Armor_Info4": "\\n\\n\\nTipica {0} provvede un assorbimento del danno fino a {1:#Nlg_Points} per attacco e richiede {2:#Nlg_StrPoints}.",
        "ShieldStrTemplate": "Chi indossa lo scudo deve avere almeno {0:#Nlg_StrPoints} per usarlo correttamente.",
        "WndMovieTheatre_Instruction_2": "Hai guardato {0} su {1:#Nlg_Times}. Otterrai un\\'opportunità aggiuntiva per guardare un film per ogni nuovo livello dell\\'eroe raggiunto.",
    },
    "values-pt-rBR": {
        "MissileWeapon_Info1": "\\n\\nA média de dano desta arma é igual a {0:#Nlg_Points} por acerto.",
        "Wand_Damage": "Quando esta varinha é usada como uma arma branca, seu dano médio é de {0:#Nlg_Points} por acerto.",
        "Armor_Info4": "\\n\\nUm típico {0} fornece absorção de danos de até {1:#Nlg_Points} por ataque e precisa de {2:#Nlg_StrPoints}.\\u0020",
        "ShieldStrTemplate": "O usuário do escudo deve ter pelo menos {0:#Nlg_StrPoints} para usá-lo corretamente.",
        "WndMovieTheatre_Instruction_2": "Você assistiu a {0} de {1:#Nlg_Times}. Você terá mais oportunidade de assistir a um filme a cada vez que o nível herói subir.",
    },
    "values-el": {
        "MeleeWeapon_Info2a": "Η μέση του ζημιά είναι {0:#Nlg_Points} ανά χτύπημα.",
        "MissileWeapon_Info1": "\\n\\nΗ μέση ζημιά αυτού του όπλου ισοδυναμεί με {0:#Nlg_Points} ανά χτύπημα.",
        "Wand_Damage": "Όταν αυτό το ραβδί χρησιμοποιείται ως όπλο μάχης σώμα-με-σώμα, η μέση του ζημιά είναι {0:#Nlg_Points} ανά χτύπημα.",
        "WndMovieTheatre_Instruction_2": "Έχεις παρακολουθήσει {0}/{1:#Nlg_Times}. Με κάθε νέο επίπεδο ήρωα, θα αποκτάς τη δυνατότητα να παρακολουθήσεις ακόμα μία ταινία.",
    },
    "values-ru": {
        "MeleeWeapon_Info2a": "Средний урон {0:#Nlg_Points} за удар.",
        "MeleeWeapon_Info2b": "Типичный средний урон составляет {0:#Nlg_Points} за удар и, как правило, требует {1:#Nlg_StrPoints}.",
        "MissileWeapon_Info1": "\\n\\nСредний урон от этого оружия составляет {0:#Nlg_Points} за удар.",
        "Wand_Damage": "В качестве оружия ближнего боя эта палочка нанесёт {0:#Nlg_Points} за удар.",
        "Armor_Info4": "\\n\\nКак правило, {0} обеспечивает поглощение урона вплоть до {1:#Nlg_Points} за удар и требует {2:#Nlg_StrPoints}.",
        "ShieldStrTemplate": "Чтобы использовать этот щит как следует, его обладателю потребуется не меньше чем {0:#Nlg_StrPoints}.",
        "WndMovieTheatre_Instruction_2": "Вы посмотрели {0} из {1:#Nlg_Times}. Вы получите посмотреть ещё одно видео за каждый новый уровень героя.",
    },
    "values-uk": {
        "MeleeWeapon_Info2a": "Середня шкода становить {0:#Nlg_Points} за удар.",
        "MissileWeapon_Info1": "\\n\\nСередня шкода від даної зброї складає {0:#Nlg_Points} за удар.",
        "Wand_Damage": "Під час ближнього бою ця паличка нанесе {0:#Nlg_Points} за удар.",
        "Armor_Info4": "\\n\\nТипова {0} забезпечує поглинання шкоди до {1:#Nlg_Points} за атаку та вимагає {2:#Nlg_StrPoints}.",
        "ShieldStrTemplate": "Для правильного використання щита його власникові потрібно щонайменше {0:#Nlg_StrPoints}.",
        "WndMovieTheatre_Instruction_2": "Ви переглянули {0} разів з {1:#Nlg_Times}. Ви отримаєте ще один квиток на сеанс за кожен рівень героя.",
    },
    "values-pl": {
        "MeleeWeapon_Info2a": "Zadaje średnie obrażenia o wartości {0:#Nlg_Points} na uderzenie.",
        "MeleeWeapon_Info2b": "Jego średnie obrażenia zazwyczaj wynoszą {0:#Nlg_Points} na uderzenie i wymaga on {1:#Nlg_StrPoints}.",
        "Combo_Combo": "Udało ci się wykonać kombinację {0:#Nlg_ComboHits}!",
        "Armor_Info4": "\\n\\nTypowa {0} wchłania do {1:#Nlg_PointsGen} obrażeń i wymaga {2:#Nlg_StrPoints}.",
        "ShieldStrTemplate": "Osoba nosząca tarczę powinna mieć co najmniej {0:#Nlg_StrPoints}, aby prawidłowo z niej korzystać.",
    },
    "values-ar": {
        "MeleeWeapon_Info2a": "متوسط ضرره {0:#Nlg_Points} لكل ضربة.",
        "MeleeWeapon_Info2b": "متوسط ضرره المعتاد هو {0:#Nlg_Points} لكل ضربة وعادة ما يتطلب {1:#Nlg_StrPoints}.",
        "Wand_Damage": "عند استخدام هذه العصا كسلاح قتال قريب، يبلغ متوسط ضررها {0:#Nlg_Points} لكل ضربة.",
        "Combo_Combo": "مجموعة {0:#Nlg_ComboHits}!",
    },
    "values-he": {
        "Combo_Combo": "{0:#Nlg_ComboHits}",
        "WndMovieTheatre_Instruction_2": "צפית {0} מתוך {1:#Nlg_Times}. תקבל הזדמנות נוספת לצפות בסרטון עבור כל רמה חדשה שתשיג.",
    },
}


def convert(locale, key, text):
    if (locale, key) in OVERRIDES:
        return OVERRIDES[(locale, key)]
    text = text.strip()   # a leading/trailing space around a name is never wanted
    base = re.sub(r"_\d$", "", key)
    # the numbered phrase keys may override per number (tr: the accusative
    # lines), the rest override per base
    roles = list(ROLES_LOCALE.get((locale, key)) or ROLES_LOCALE.get((locale, base)) or ROLES[base])
    if base == "Char_Stole":
        roles[2] = STOLE_VICTIM[locale]
    if locale == "values-ko":
        for pat, rep in KO:
            text = pat.sub(rep, text)

    def slot(arg, role):
        return "{%d%s}" % (arg, ":" + role if role else "")

    # positional specifiers first, then the bare %s (the only argument)
    for pos in range(min(3, len(roles))):
        spec = "%" + str(pos + 1) + "$s"
        text = text.replace(spec, slot(pos, roles[pos]))
    # the depth / price positions are plain numbers: no role, the number as is
    for pos in range(min(4, len(roles))):
        spec = "%" + str(pos + 1) + "$d"
        text = text.replace(spec, "{%d}" % pos)
    if len(roles) == 1:
        text = text.replace("%d", "{0}")
    # float specifiers are formatted by the caller (the slot itself renders
    # the string as passed): %.2f -> {0}, %1$.1f -> {0}
    text = re.sub(r"%(\d+)\$\.\d+f", lambda m: "{%d}" % (int(m.group(1)) - 1), text)
    text = re.sub(r"%\.\d+f", "{0}", text)
    if len(roles) >= 3:
        text = re.sub(r"%3\$[0-9.]*f", "{2}", text)
    text = text.replace("%%", "%")
    text = text.replace("%s", slot(0, roles[0]))
    if locale == "values-hu":
        # the accusative -t now comes from the name form itself
        text = re.sub(r"\s*-t\b", "", text)
    if locale == "values-tr":
        # same for the accusative name suffixes (\'i, \'yi) on the keys this
        # pass converts - only texts still carrying %s reach here
        text = re.sub(r"\\?'(?:yi|yı|yu|yü|[ıiuü])\b", "", text)
    return text


def needs_work(locale, key, text):
    return "%" in text or re.search(r"[{}]", text) is None and key in ROLES


def collapse_name_arrays(raw, locale):
    """Replace the <Kind>_Name_0/1/2 members by the base (+ _n/_f) of a
    locale. values/ gains the base and keeps the members. Idempotent."""
    added = 0
    member = r'[ \t]*<string name="((?:%s)_Name_\d)">([^<]*)</string>\n' % "|".join(sorted(NAME_ARRAYS))
    if locale == "values":
        # the array stays (mods reference the ids); its members become slot templates
        raw = re.sub(member, lambda m: '    <string name="%s">%s</string>\n' % (m.group(1), m.group(2).replace("%s", "{0}")), raw)
    for kind in sorted(NAME_ARRAYS):
        members = {i: re.search(r'[ \t]*<string name="%s_Name_%d">([^<]*)</string>\n' % (kind, i), raw)
                   for i in range(3)}
        texts = {i: m.group(1) for i, m in members.items() if m}
        key = kind + "_Name"
        new = ""
        if texts:
            base = next(texts[i] for i in (1, 0, 2) if i in texts)
            lines = [] if 'name="%s"' % key in raw else [(key, base)]
            for i, suffix in SUFFIX_OF.items():
                if suffix in NAME_VARIANTS.get(locale, "") and i in texts and texts[i] != base:
                    lines.append((key + "_" + suffix, texts[i]))
            new = "".join('    <string name="%s">%s</string>\n' % (k, t.replace("%s", "{0}")) for k, t in lines)
            anchor = members[max(texts)]
            raw = raw[:anchor.end()] + new + raw[anchor.end():]
            added += len(lines)
    if locale != "values":
        raw = re.sub(member, "", raw)
    return raw, added


def migrate_file(path, locale):
    raw = original = path.read_text(encoding="utf-8")
    changed = 0
    added = 0
    for key, value in NEW_VARIANTS.get(locale, {}).items():
        if 'name="%s"' % key not in raw:
            anchor = re.search(r'[ \t]*<string name="%s_\d+">.*?</string>\n' % re.sub(r"_\d$", "", key), raw)
            line = '    <string name="%s">%s</string>\n' % (key, value)
            if anchor:
                raw = raw[:anchor.end()] + line + raw[anchor.end():]
            else:
                raw = raw.replace("</resources>", line + "</resources>")
            added += 1
    # gender suffix variants of the agreement-bearing sentences (bd qhje)
    for base_key, variants in SUFFIX_VARIANTS.get(locale, {}).items():
        for suffix, value in variants.items():
            key = base_key + suffix
            if 'name="%s"' % key not in raw:
                anchor = re.search(r'[ \t]*<string name="%s">[^\n]*\n' % re.escape(base_key), raw)
                line = '    <string name="%s">%s</string>\n' % (key, value)
                if anchor:
                    raw = raw[:anchor.end()] + line + raw[anchor.end():]
                else:
                    raw = raw.replace("</resources>", line + "</resources>")
                added += 1

    # count sentences on top of the shared plural families
    families = FAMILIES.get(locale, {})
    for family, variants in families.items():
        anchor = re.search(r'[ \t]*<string name="%s_[a-z]+">[^\n]*\n' % family, raw)
        lines = "".join('    <string name="%s_%s">%s</string>\n' % (family, cat, text)
                        for cat, text in variants.items() if ('name="%s_%s"' % (family, cat)) not in raw)
        if lines:
            if anchor:
                raw = raw[:anchor.end()] + lines + raw[anchor.end():]
            else:
                raw = raw.replace("</resources>", lines + "</resources>")
            added += len(lines.splitlines())

    # the legacy _0/_1/_2 arrays exist only for the ARRAY keys; every other
    # converted id is a single string
    array_alt = "|".join(re.escape(k) for k in sorted(ARRAYS))
    # keys this locale has explicit roles for (numbered overrides such as
    # WndMovieTheatre_Instruction_2 do not share the base key's role arity)
    locale_role_keys = {k for (loc, k) in ROLES_LOCALE if loc == locale}
    keys_alt = "|".join(re.escape(k) for k in sorted(set(ROLES) | locale_role_keys))
    numbered_alt = "|".join(re.escape(k) for k in sorted(NUMBERED_KEYS))
    pattern = re.compile(r'(<string name=")((?:' + array_alt + r'|' + numbered_alt + r')_\d|'
                         + keys_alt + r'|'
                         + "|".join(re.escape(k) for k in sorted(COUNT_KEYS.get(locale, {}))) + r')'
                         r'(")(>)([^<]*)(</string>)')
    counters = [0]

    def sub(m):
        new = COUNT_KEYS.get(locale, {}).get(m.group(2)) or convert(locale, m.group(2), m.group(5))
        if new != m.group(5):
            counters[0] += 1
            return m.group(1) + m.group(2) + m.group(3) + m.group(4) + new + m.group(6)
        return m.group(0)

    raw = pattern.sub(sub, raw)
    raw, names_added = collapse_name_arrays(raw, locale)
    if raw != original:
        ET.fromstring(raw)   # must stay well formed
        path.write_text(raw, encoding="utf-8")
    return counters[0], added + names_added


def main():
    check = "--check" in sys.argv
    root = Path(".")
    for arg in sys.argv[1:]:
        if not arg.startswith("-"):
            root = Path(arg)
            break
    res = root / "RemixedDungeon/src/main/res"
    pending = []
    shipped = ["values"] + sorted(
        p.name for p in res.iterdir() if p.is_dir() and p.name.startswith("values-"))
    for locale in shipped:
        path = res / locale / "strings_all.xml"
        if not path.exists():
            continue
        if check:
            entries = re.findall(r'<string name="([^"]+)">([^<]*)</string>',
                                 path.read_text(encoding="utf-8"))
            strings_keys = [k for k, _ in entries]
            for key, text in entries:
                base = re.sub(r"_\d$", "", key)
                if base in ROLES and (re.search(r"%(?:\d+\$)?[0-9.]*[sdioxXfFeEgGaA]", text)
                                      or ("{" in text and "}" not in text)):
                    pending.append((locale, key, text))
                if key in COUNT_KEYS.get(locale, {}) and "#" not in text:
                    pending.append((locale, key, text))
                base = re.sub(r"(_[a-z]+)$", "", key)
                for suffix in SUFFIX_VARIANTS.get(locale, {}).get(base, {}):
                    if base + suffix not in strings_keys:
                        pending.append((locale, base + suffix, "missing gender suffix variant"))
                # every count slot needs its plural families in the same locale
                for family in set(re.findall(r":#([A-Za-z0-9_]+)\}", text)):
                    if not any(k.startswith(family + "_") for k in strings_keys):
                        pending.append((locale, key, "no plural family " + family))
            if locale in FULL_LOCALES:
                # the collapsed combat messages (bd y0gd): the base key carries the
                # text, gender/person variants are suffixes (_n _m _f _p2) - the
                # legacy _0/_1/_2 belong to values/ only (mods reference them there)
                for base_key in sorted(ARRAYS):
                    if not any(k == base_key for k in strings_keys):
                        pending.append((locale, base_key, "no base string"))
                    if locale != "values":
                        for k in strings_keys:
                            if re.fullmatch(re.escape(base_key) + r"_\d", k):
                                pending.append((locale, k, "legacy variant outside values/"))
                # the enchantment name arrays: the base everywhere, the gender
                # variants where the language agrees, no legacy member outside
                # values/. ar/he _f is optional (only the genuinely feminine
                # forms), and these two were never translated at all
                for kind in sorted(NAME_ARRAYS):
                    if kind + "_Name" not in strings_keys and (locale, kind) not in NAME_UNTRANSLATED:
                        pending.append((locale, kind + "_Name", "no base string"))
                    if "nf" in NAME_VARIANTS.get(locale, ""):
                        for suffix in "nf":
                            if kind + "_Name_" + suffix not in strings_keys:
                                pending.append((locale, kind + "_Name_" + suffix, "missing gender suffix variant"))
                    if locale != "values":
                        for k in strings_keys:
                            if re.fullmatch(re.escape(kind) + r"_Name_\d", k):
                                pending.append((locale, k, "legacy variant outside values/"))
            continue
        changed, added = migrate_file(path, locale)
        print("%-14s converted %2d, added %d" % (locale, changed, added))
    if check:
        for row in pending:
            print("NOT CONVERTED", *row)
        print("nlg templates: %d left unconverted" % len(pending))
        return 1 if pending else 0
    return 0


if __name__ == "__main__":
    sys.exit(main())
