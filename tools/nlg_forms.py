#!/usr/bin/env python3
"""Name forms for the language aware combat messages (see Nlg.java).

Which forms a language needs comes from its templates: a slot such as
{2:gen} asks every entity that can stand there for <Kind>_Name_Gen.  A
language without regular rules (ru, uk, pl) has to store the form.

  nlg_forms.py --lang ru|uk        generate missing Slavic forms (pymorphy3;
                                   uk needs pip install pymorphy3-dicts-uk)
  nlg_forms.py --lang pl           generate Polish forms (rule + tables below)
  nlg_forms.py --lang items        item accusatives for ru/uk
  nlg_forms.py --lang genders      <Kind>_Gender for named beings that have
                                   none, in the languages whose grammar reads
                                   a gender (nlg_keys.GENDER_LANGUAGES: ru/uk
                                   pymorphy3 tag, pl head-noun table,
                                   fr/it/es/pt-rBR/de the article table
                                   INDEF_GENDERS; ar/he/nl have no source - a
                                   translator picks the token on the l10n
                                   site) - run BEFORE the form generators, a
                                   kind only enters their scope once it has a
                                   gender.  A genderless locale (en among
                                   them) carries no token at all: absent is
                                   neuter (tools/nlg_prune.py keeps it so)
  nlg_forms.py --lang genders --reseed
                                   also replace a seed the language's own
                                   table now disagrees with; a kind with no
                                   table (a translator's pick) is never touched
  nlg_forms.py --refresh-forms A[,B]  drop the stored forms of these kinds
                                   (ru/uk/pl objective+genitive, the
                                   fr/it/es/pt-BR/de indefinite) and build
                                   them again from the current name + gender -
                                   run after a <Kind>_Gender override
  nlg_forms.py --lang indef        <Kind>_Name_Indef (noun phrase with the
                                   indefinite article) for the hero-as-attacker
                                   combat lines of fr/it/es/pt-rBR/nl/de; de
                                   also stores the dative <Kind>_Name_Dat
  nlg_forms.py --check             CI gate: fails for COMPLETE locales and
                                   missing indef forms in INDEF_COMPLETE locales
  nlg_forms.py --report            list what is missing, per language
"""
import glob
import os
import re
import site
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import nlg_keys  # noqa: E402

RES = Path("RemixedDungeon/src/main/res")
# roles produced by a regular rule in Nlg.inflect(), per language
RULES = {"tr": {"obj", "dat", "abl", "gen", "loc"}, "hu": {"obj", "dat", "abl"},
         "ko": {"obj", "subj", "topic", "dat"}}
ROLE_SUFFIX = {"obj": "Objective", "gen": "Gen", "dat": "Dat", "abl": "Abl",
               "ins": "Ins", "loc": "Loc", "indef": "Indef"}
# languages that already carry every stored role the templates ask for; the
# check fails only for these, the rest is reported so the gap stays visible
COMPLETE = {"ru", "uk", "pl"}
# languages whose names are used without an article, where the nominative is
# acceptable in every role (German mob names: "traf Skorpion", "von Skorpion")
NOMINATIVE_OK = {"de"}
# kinds whose name is an uninflected loanword (тенгу, зомби, ДМ-300): a case
# form is the nominative itself, so none is stored - a copy would be a
# duplicate (tools/nlg_prune.py)
INVARIABLE = {"Tengu", "Zombie", "DM300"}
# languages that carry <Kind>_Name_Indef for every being (the _p2 combat lines
# render the mob object through the {1:indef} slot there); the check fails for
# these and reports the rest
INDEF_COMPLETE = {"fr", "it", "es", "pt-rBR", "nl", "de"}
# head noun gender per being per language: fr, it, es, pt-rBR, de
# (nl has one indefinite article "een" and needs no table)
INDEF_GENDERS = {
    "Acidic": ("m", "m", "m", "m", "m"), "AirElemental": ("m", "m", "m", "m", "m"),
    "Albino": ("m", "m", "f", "m", "f"), "ArmoredStatue": ("f", "f", "f", "f", "f"),
    "AzuterronNPC": ("f", "m", "m", "m", "m"), "Bandit": ("m", "m", "m", "m", "m"),
    "BardNPC": ("m", "m", "m", "m", "m"), "Bat": ("f", "m", "m", "m", "f"),
    "Bee": ("f", "f", "f", "f", "f"), "BishopNPC": ("m", "m", "m", "m", "m"),
    "BlackCat": ("m", "m", "f", "m", "f"), "Blacksmith": ("m", "m", "m", "m", "m"),
    "Brute": ("m", "m", "m", "m", "m"), "BurningFist": ("m", "m", "m", "m", "f"),
    "CagedKobold": ("m", "m", "m", "m", "m"), "ColdSpirit": ("m", "m", "m", "m", "f"),
    "Crab": ("m", "m", "m", "m", "f"), "Crystal": ("m", "m", "m", "m", "m"),
    "DM300": ("m", "m", "m", "m", "n"), "DeathKnight": ("m", "m", "m", "m", "m"),
    "Deathling": ("m", "m", "m", "m", "m"), "DeepSnail": ("m", "f", "m", "m", "f"),
    "DreadKnight": ("m", "m", "m", "m", "m"), "DrunkardNPC": ("m", "m", "m", "m", "m"),
    "EarthElemental": ("m", "m", "m", "m", "m"), "EnslavedSoul": ("f", "f", "f", "f", "f"),
    "ExplodingSkull": ("m", "m", "m", "m", "m"), "Eye": ("m", "m", "m", "m", "n"),
    "FetidRat": ("m", "m", "f", "m", "f"), "FireElemental": ("m", "m", "m", "m", "m"),
    "FortuneTellerNPC": ("f", "f", "f", "f", "f"), "Ghost": ("m", "m", "m", "m", "m"),
    "Gnoll": ("m", "m", "m", "m", "m"), "GoldenStatue": ("f", "f", "f", "f", "f"),
    "Golem": ("m", "m", "m", "m", "m"), "Goo": ("m", "m", "f", "m", "m"),
    "HealerNPC": ("m", "m", "m", "m", "m"), "Hedgehog": ("m", "m", "m", "m", "m"),
    "IceElemental": ("m", "m", "m", "m", "m"), "IceGuardian": ("m", "m", "m", "m", "m"),
    "IceGuardianCore": ("m", "m", "m", "m", "m"), "Imp": ("m", "m", "m", "m", "m"),
    "ImpShopkeeper": ("m", "m", "m", "m", "m"), "InnKeeperNPC": ("m", "m", "m", "m", "m"),
    "JarOfSouls": ("f", "m", "m", "m", "n"), "King": ("m", "m", "m", "m", "m"),
    "Kobold": ("m", "m", "m", "m", "m"), "KoboldIcemancer": ("m", "m", "m", "m", "m"),
    "Larva": ("f", "f", "f", "f", "f"), "LibrarianNPC": ("m", "f", "m", "m", "m"),
    "Lich": ("f", "m", "m", "m", "m"), "MercenaryNPC": ("m", "m", "m", "m", "m"),
    "Mimic": ("m", "m", "m", "f", "m"), "MimicAmulet": ("m", "m", "m", "m", "m"),
    "MimicPie": ("m", "m", "m", "f", "m"), "MirrorImage": ("f", "f", "f", "f", "n"),
    "Monk": ("m", "m", "m", "m", "m"), "NecromancerNPC": ("m", "m", "m", "m", "m"),
    "Nightmare": ("m", "m", "f", "m", "m"), "Piranha": ("m", "m", "f", "f", "m"),
    "PlagueDoctor": ("m", "m", "m", "m", "m"), "PlagueDoctorNPC": ("m", "m", "m", "m", "m"),
    "PseudoRat": ("m", "m", "f", "m", "f"), "Rat": ("m", "m", "f", "m", "f"),
    "RatKing": ("m", "m", "m", "m", "m"), "RottingFist": ("m", "m", "m", "m", "f"),
    "RunicSkull": ("m", "m", "m", "m", "m"), "ScarecrowNPC": ("m", "m", "m", "m", "f"),
    "Scorpio": ("m", "m", "m", "m", "m"), "Senior": ("m", "m", "m", "m", "m"),
    "ServantNPC": ("m", "f", "m", "f", "m"), "ServiceManNPC": ("m", "m", "m", "m", "m"),
    "Shadow": ("f", "f", "f", "f", "m"), "ShadowLord": ("m", "m", "m", "m", "m"),
    "Shaman": ("m", "m", "m", "m", "m"), "ShamanElder": ("m", "m", "m", "m", "m"),
    "Sheep": ("m", "f", "f", "f", "n"), "Shielded": ("f", "m", "m", "m", "m"),
    "Shopkeeper": ("m", "m", "m", "m", "m"), "Skeleton": ("m", "m", "m", "m", "n"),
    "Snail": ("m", "f", "m", "m", "f"), "SpiderEgg": ("m", "m", "m", "m", "n"),
    "SpiderElite": ("m", "m", "f", "m", "m"), "SpiderExploding": ("f", "m", "f", "f", "f"),
    "SpiderGuard": ("f", "m", "m", "f", "m"), "SpiderMind": ("f", "m", "f", "f", "f"),
    "SpiderMindAmber": ("f", "m", "f", "f", "f"), "SpiderNest": ("m", "m", "m", "m", "m"),
    "SpiderQueen": ("f", "m", "f", "f", "f"), "SpiderServant": ("f", "m", "f", "f", "m"),
    "Spinner": ("m", "m", "f", "f", "f"), "SpiritOfPain": ("m", "m", "m", "m", "m"),
    "Statue": ("f", "f", "f", "f", "f"), "Succubus": ("m", "m", "m", "m", "m"),
    "SuspiciousRat": ("m", "m", "f", "m", "f"), "Swarm": ("m", "m", "m", "m", "m"),
    "Tengu": ("m", "m", "m", "m", "m"), "Thief": ("m", "m", "m", "m", "m"),
    "TownGuardNPC": ("m", "f", "m", "m", "f"), "TownShopkeeper": ("m", "m", "m", "m", "m"),
    "TownsfolkMovieNPC": ("m", "m", "m", "m", "m"), "TownsfolkNPC": ("m", "m", "m", "m", "m"),
    "TownsfolkSilentNPC": ("m", "m", "m", "m", "m"), "TreacherousSpirit": ("m", "m", "m", "m", "m"),
    "Undead": ("m", "m", "m", "m", "m"), "WandMaker": ("m", "m", "m", "m", "m"),
    "Warlock": ("m", "m", "m", "m", "m"), "WaterElemental": ("m", "m", "m", "m", "m"),
    "Worm": ("m", "m", "m", "f", "m"), "Wraith": ("m", "m", "m", "m", "m"),
    "YogsBrain": ("m", None, "m", "m", "n"), "YogsEye": ("m", None, "m", "m", "n"),
    "YogsHeart": ("m", None, "m", "m", "n"), "YogsTeeth": ("m", "m", "m", "m", "n"),
    "Zombie": ("m", "m", "m", "m", "m"), "ZombieGnoll": ("m", "m", "m", "m", "m"),
}
# proper names take no article ("du triffst Yog-Dzewa")
INDEF_PROPER = {"Yog"}
# plural names: fr des / it dei / es unos / pt uns, de and nl take the bare plural
INDEF_PLURAL = {"YogsTeeth"}
# it names that already carry their article - left without an Indef form
INDEF_IT_SKIP = {"YogsBrain", "YogsEye", "YogsHeart"}
# German adjectives heading a name take the mixed (weak) declension after the
# accusative article: "du triffst einen Giftigen Skorpion".  Nouns that merely
# end in -er (Verkäufer, Eiswächter) are not in the table and stay untouched.
DE_ADJ_M_ACC = {
    "Giftiger": "Giftigen", "Fließender": "Fließenden", "Ehrgeiziger": "Ehrgeizigen",
    "Betrunkener": "Betrunkenen", "trauriger": "traurigen", "Riesiger": "Riesigen",
    "Heimtückischer": "Heimtückischen", "Verrückter": "Verrückten", "Älterer": "Älteren",
    "eingesperrter": "eingesperrten", "alter": "alten", "Fremder": "Fremden",
    "Untoter": "Untoten", "Angestellter": "Angestellten",
}


def _de_accusative(name):
    first = name.split(" ")[0]
    adj = DE_ADJ_M_ACC.get(first)
    return adj + name[len(first):] if adj else name


RU_MANUAL = {
    "AirElemental": "воздушного элементаля", "EarthElemental": "земляного элементаля",
    "FireElemental": "огненного элементаля", "IceElemental": "ледяного элементаля",
    "WaterElemental": "водного элементаля", "Golem": "голема", "ScarecrowNPC": "пугала",
    "HealerNPC": "городского священника", "Undead": "дворфа-нежити",
    "WarHammer": "боевого молота", "GoldenSword": "золотого меча",
    "GnollTamahawk": "гнолльского томагавка", "Tengu": "тенгу", "Yog": "Йога-Джевы",
    "YogsTeeth": "пасти Йога", "King": "Царя Дворфов", "PseudoRat": "Псевдокрысы",
    "Kusarigama": "кусаригама", "Zombie": "зомби", "DM300": "ДМ-300",
    "CurareDart": "дротика с кураре", "Glaive": "глефы", "Lich": "лича",
    "Mimic": "мимика", "MimicAmulet": "мимика", "MimicPie": "мимика", "YogsEye": "глаза Йога",
    "Hero": "тебя",
}

UK_MANUAL = {
    "AirElemental": "повітряного елементаля", "EarthElemental": "земляного елементаля",
    "FireElemental": "вогняного елементаля", "IceElemental": "крижаного елементаля",
    "WaterElemental": "водяного елементаля", "Albino": "щура-альбіноса",
    "Brute": "гнолла-громили", "ColdSpirit": "духа холоду", "Gnoll": "гнолла-розвідника",
    "KoboldIcemancer": "кобольта-кригоманта", "SpiderMind": "Псі-павука",
    "Senior": "старшого монаха", "Shaman": "гнолла-шамана", "Tengu": "Тенґу",
    "Undead": "дворфа-нежиті", "Yog": "Йога-Джеви", "Kusarigama": "касурігама",
    "BellaNPC": "Белли", "CurareDart": "дротика з кураре", "DM300": "DM-300",
    "Deathling": "смертлика", "InnKeeperNPC": "господаря таверни", "King": "Короля Дворфів",
    "Lich": "ліча", "Mimic": "міміка", "MimicAmulet": "міміка", "MimicPie": "міміка",
    "Pickaxe": "кірки", "RatKing": "короля щурів", "ScarecrowNPC": "пугача",
    "Worm": "черв\\'яка", "Zombie": "зомбі", "Hero": "тебе",
    # pymorphy inflects only the first part of the hyphenated "Троль-коваль"
    "Blacksmith": "Троля-коваля",
}

PL_NOUNS = {
    "skorpion": ("skorpiona", "m"), "żywiołak": ("żywiołaka", "m"), "szczur": ("szczura", "m"),
    "albinos": ("albinosa", "m"), "strzała": ("strzały", "f"), "rzutka": ("rzutki", "f"),
    "posąg": ("posągu", "m"), "bandyta": ("bandyty", "m"), "bard": ("barda", "m"),
    "nietoperz": ("nietoperza", "m"), "topór": ("topora", "m"), "pszczoła": ("pszczoły", "f"),
    "bella": ("belli", "f"), "biskup": ("biskupa", "m"), "kot": ("kota", "m"),
    "czaszka": ("czaszki", "f"), "bumerang": ("bumerangu", "m"), "okrutnik": ("okrutnika", "m"),
    "pięść": ("pięści", "f"), "kobold": ("kobolda", "m"), "klingen": ("klingena", "m"),
    "łuk": ("łuku", "m"), "kostur": ("kostura", "m"), "miecz": ("miecza", "m"),
    "duch": ("ducha", "m"), "kusza": ("kuszy", "f"), "krab": ("kraba", "m"),
    "kryształ": ("kryształu", "m"), "sztylet": ("sztyletu", "m"), "rycerz": ("rycerza", "m"),
    "trupiarz": ("trupiarza", "m"), "slimak": ("slimaka", "m"), "pijaczyna": ("pijaczyny", "f"),
    "dusza": ("duszy", "f"), "oko": ("oka", "n"), "ściekoszczur": ("ściekoszczura", "m"),
    "wróżbitka": ("wróżbitki", "f"), "glewia": ("glewii", "f"), "zwiadowca": ("zwiadowcy", "m"),
    "tomahawk": ("tomahawka", "m"), "golem": ("golema", "m"), "szlam": ("szlamu", "m"),
    "halabarda": ("halabardy", "f"), "serce": ("serca", "n"), "gwardzista": ("gwardzisty", "m"),
    "karczmarz": ("karczmarza", "m"), "słój": ("słoju", "m"), "oszczep": ("oszczepu", "m"),
    "król": ("króla", "m"), "kastet": ("kastetu", "m"), "kriomanta": ("kriomanty", "m"),
    "larwa": ("larwy", "f"), "bibliotekarz": ("bibliotekarza", "m"), "licz": ("licza", "m"),
    "buzdygan": ("buzdygana", "m"), "najemnik": ("najemnika", "m"), "mimik": ("mimika", "m"),
    "odbicie": ("odbicia", "n"), "mnich": ("mnicha", "m"), "nekromanta": ("nekromanty", "m"),
    "koszmar": ("koszmaru", "m"), "kilof": ("kilofa", "m"), "pirania": ("piranii", "f"),
    "lekarz": ("lekarza", "m"), "pałka": ("pałki", "f"), "kołczan": ("kołczana", "m"),
    "strach": ("stracha", "m"), "służący": ("służącego", "m"), "pracownik": ("pracownika", "m"),
    "cień": ("cienia", "m"), "książę": ("księcia", "m"), "szaman": ("szamana", "m"),
    "owca": ("owcy", "f"), "shuriken": ("shruikena", "m"), "szkielet": ("szkieletu", "m"),
    "socjolog": ("socjologa", "m"), "odłamek": ("odłamka", "m"), "włócznia": ("włóczni", "f"),
    "pancerz": ("pancerza", "m"), "jajo": ("jaja", "n"), "strażnik": ("strażnika", "m"),
    "robotnik": ("robotnika", "m"), "wartownik": ("wartownika", "m"), "pająk": ("pająka", "m"),
    "kokon": ("kokonu", "m"), "królowa": ("królowej", "f"), "żołnierz": ("żołnierza", "m"),
    "prządnik": ("prządnika", "m"), "sukkub": ("sukkuba", "m"), "rój": ("roju", "m"),
    "tengu": ("tengu", "m"), "złodziej": ("złodzieja", "m"), "mieszczanin": ("mieszczanina", "m"),
    "nieumarły": ("nieumarłego", "m"), "młot": ("młota", "m"),
    "czarnoksiężnik": ("czarnoksiężnika", "m"), "gnoll": ("gnolla", "m"), "krasnolud": ("krasnoluda", "m"),
    "nieznajomy": ("nieznajomego", "m"), "duchowny": ("duchownego", "m"), "telepata": ("telepaty", "m"),
    "mózg": ("mózgu", "m"), "zęby": ("zębów", "p"), "zombiak": ("zombiaka", "m"), "robak": ("robaka", "m"),
    "widmo": ("widma", "n"), "dzewa": ("dzewy", "f"), "wampir": ("wampira", "m"),
    "kowal": ("kowala", "m"), "jeż": ("jeża", "m"), "imp": ("impa", "m"),
    "handlarz": ("handlarza", "m"), "kosturnik": ("kosturnika", "m"),
}

# Polish: the last word of these names is already a genitive ("jajo pająka",
# "kowal trolli"), the head noun stands first and the tail is left alone
PL_COMPLEMENT = {"pająka", "much", "krasnoludów", "szału", "chaosu", "yog", "zimna", "ciemności",
                 "śmierci", "grozy", "dusz", "męki", "ognia", "lodu", "wody", "powietrza", "ziemi", "boga",
                 "plagi", "duszy", "mrozu", "trolli"}
# masculine nouns whose accusative is the nominative (things, not beings)
PL_INANIMATE = {"posąg", "sztylet", "miecz", "łuk", "topór", "kostur", "kastet", "kołczan", "oszczep",
                "kilof", "bumerang", "tomahawk", "buzdygan", "szlam", "klingen", "kokon", "mózg", "pancerz",
                "młot", "odłamek"}
# kind -> (accusative, genitive) for the names a rule cannot compose
PL_MANUAL = {
    "Claymore": ("Claymore", "Claymore\\'a"), "DM300": ("DM-300", "DM-300"),
    "Kusarigama": ("kusarigamę", "kusarigamy"), "Shuriken": ("shuriken", "shurikena"),
    "ScarecrowNPC": ("stracha na wróble", "stracha na wróble"),
    "Yog": ("Yoga-Dzewę", "Yoga-Dzewy"), "Tengu": ("Tengu", "Tengu"),
    "Hero": ("ciebie", "ciebie"), "Char": ("potwora", "potwora"),
}

def strings(locale):
    path = RES / locale / "strings_all.xml"
    return {e.get("name"): "".join(e.itertext())
            for e in ET.parse(path).getroot() if e.get("name")}


def locales():
    return ["values"] + sorted(d.name for d in RES.iterdir() if d.name.startswith("values-"))


def code(locale):
    return "en" if locale == "values" else locale[len("values-"):]


def roles_in_templates(texts):
    return {m.group(2) for value in texts.values() for m in re.finditer(r"\{(\d+):([a-z]+)\}", value)}


def kinds_with_gender(texts):
    return sorted(k[:-len("_Gender")] for k in texts if k.endswith("_Gender"))


def missing(locale):
    """(kind, role) pairs a template may ask for that have no stored form."""
    texts = strings(locale)
    lang = code(locale)
    out = []
    beings = being_kinds()
    for role in sorted(roles_in_templates(texts)):
        if role == "obj":
            continue   # obj falls back to the legacy <Kind>_Name_Objective
        if role == "indef":
            # the {1:indef} slot only renders beings, and only the article
            # languages promise to store it for every one of them
            if lang in INDEF_COMPLETE:
                for kind in sorted(beings & {k[:-len("_Name")] for k in texts if k.endswith("_Name")}):
                    if kind in INDEF_PROPER or (lang == "it" and kind in INDEF_IT_SKIP):
                        continue   # bare name, or the name already carries an article
                    if kind in INDEF_PLURAL and lang in ("de", "nl"):
                        continue   # de/nl take the bare plural: no form to store
                    if not texts.get(kind + "_Name_Indef"):
                        out.append((kind, role))
            continue
        if role in RULES.get(lang, ()) or lang in NOMINATIVE_OK:
            continue   # a regular rule (or the article-less nominative) covers it
        for kind in kinds_with_gender(texts):
            if not texts.get("%s_Name_%s" % (kind, ROLE_SUFFIX[role])) \
                    and kind not in INVARIABLE:
                out.append((kind, role))
    return out


def missing_genders(locale):
    """Named beings of the game without a <Kind>_Gender string: they report
    neuter, and ru/uk/pl then conjugate the wrong verb over them.  Only the
    languages that read a gender carry the token (nlg_keys.GENDER_LANGUAGES)."""
    if not nlg_keys.uses_gender(code(locale)):
        return []
    texts = strings(locale)
    named = {k[:-len("_Name")] for k in texts if k.endswith("_Name")}
    return sorted(being_kinds() & named - {k[:-len("_Gender")] for k in texts if k.endswith("_Gender")})


# ---- writing ----

def insert_after_name(raw, kind, key, form, texts):
    """Replace the string <key> or place it right after <kind>_Name."""
    if key in texts:
        return re.sub(r'<string name="%s">[^<]*</string>' % re.escape(key),
                      lambda m: '<string name="%s">%s</string>' % (key, form), raw)
    line = '    <string name="%s">%s</string>\n' % (key, form)
    m = re.search(r'[ \t]*<string name="%s_Name">[^\n]*\n' % re.escape(kind), raw)
    return raw[:m.end()] + line + raw[m.end():] if m else raw.replace("</resources>", line + "</resources>")


def write(locale, changes):
    """changes: list of (kind, key, form)."""
    path = RES / locale / "strings_all.xml"
    raw = path.read_text(encoding="utf-8")
    texts = strings(locale)
    for kind, key, form in changes:
        raw = insert_after_name(raw, kind, key, form, texts)
    ET.fromstring(raw)
    path.write_text(raw, encoding="utf-8")
    return len(changes)


def all_kinds(texts):
    """Every being that can stand in a combat message: the gendered kinds
    plus the hero (it has no gender key, its "you" has to decline)."""
    kinds = set(kinds_with_gender(texts))
    if "Hero_Name" in texts:
        kinds.add("Hero")
    return sorted(kinds)


MOBS_DESC = Path("RemixedDungeon/src/main/assets/mobsDesc")


def being_kinds():
    """Every mob/npc kind of the game: one descriptor file each.  These are
    the kinds Char.getGender() resolves, so a named one needs <Kind>_Gender."""
    if not MOBS_DESC.is_dir():
        return set()
    return {p.stem for p in MOBS_DESC.glob("*.json")}


# ---- gender of a being ----

GENDER_TOKEN = {"masc": "masculine", "femn": "feminine", "neut": "neuter"}
PL_GENDER = {"m": "masculine", "f": "feminine", "n": "neuter"}
# kinds the dictionaries cannot tag: en names are not Slavic, the hyphenated
# "тролль-кузнец" / "Троль-коваль" have no single-word parse
GENDER_MANUAL = {
    "ru": {"Blacksmith": "masculine"},
    "uk": {"Blacksmith": "masculine"},
}


def gender_slavic(lang, name):
    """Gender of a name group: the tag of its head noun."""
    morph = _morph(lang)
    for candidate in [p for p in morph.parse(name.split()[-1].lower()) if "NOUN" in p.tag]:
        token = GENDER_TOKEN.get(str(candidate.tag.gender))
        if token:
            return token
    return None


def gender_pl(name):
    """Gender of a name group: the column of the head-noun table."""
    words = name.strip().rstrip(".").split()
    low = [w.lower() for w in words]
    tail = low[-1]
    if tail in PL_COMPLEMENT:
        head = 0
    elif tail in PL_NOUNS:
        head = len(words) - 1
    else:
        head = len(words) - 1
        while head > 0 and low[head] not in PL_NOUNS:
            head -= 1
    if low[head] in PL_NOUNS:
        return PL_GENDER.get(PL_NOUNS[low[head]][1])
    return None


def token_gender(texts, kind):
    """The locale's <Kind>_Gender as the letter the article tables use."""
    return {"feminine": "f", "masculine": "m", "neuter": "n"}.get(
        (texts.get(kind + "_Gender") or "").strip())


def table_gender(lang, kind):
    """The hand-kept gender of the article languages (INDEF_GENDERS)."""
    lookup = {"es-rMX": "es", "pt-rPT": "pt-rBR"}.get(lang, lang)
    if lookup not in INDEF_COLUMN:
        return None
    return INDEF_GENDERS.get(kind, (None,) * 5)[INDEF_COLUMN[lookup]]


def generate_genders(reseed=False):
    """<Kind>_Gender for the named beings that have none, in the languages
    whose grammar reads a gender only (nlg_keys.GENDER_LANGUAGES): ru/uk
    from the pymorphy3 tag, pl from the head-noun table, the article
    languages from their article table.  There is no English fallback -
    a genderless locale carries no token, and ar/he/nl (no table) get
    theirs from a translator on the l10n site.  The value is an English
    word, but the gender itself is per language (ru/uk/pl regularly differ
    from the English name's).  An existing token stays: it is either this
    generator's seed or a translator's override - except under --reseed,
    which replaces a token the language's own table disagrees with."""
    total = 0
    for locale in locales():
        texts = strings(locale)
        lang = code(locale)
        changes = []
        if not nlg_keys.uses_gender(lang):
            continue   # the locale carries no gender data at all
        for kind in sorted(being_kinds()):
            name = texts.get(kind + "_Name")
            have = (texts.get(kind + "_Gender") or "").strip()
            if not name or "%" in name:
                continue
            table = table_gender(lang, kind)
            if lang in ("ru", "uk"):
                got = gender_slavic(lang, name) or GENDER_MANUAL.get(lang, {}).get(kind)
            elif lang == "pl":
                got = gender_pl(name)
            elif table:
                got = {"m": "masculine", "f": "feminine", "n": "neuter"}[table]
            else:
                got = None   # ar/he/nl: a translator's pick on the l10n site
            if have:
                # a seed or a translator's override; --reseed replaces only
                # what the language's own table/rule disagrees with
                if not (reseed and got and got != have):
                    continue
                print("  reseed %s %s: %s -> %s" % (lang, kind, have, got))
            elif not got:
                print("  no gender for", lang, kind, repr(name))
                continue
            else:
                print("  seed %s %s: %s" % (lang, kind, got))
            changes.append((kind, kind + "_Gender", got))
        total += write(locale, changes)
    print("genders: %d strings written" % total)


# ---- Slavic (pymorphy3) ----

DICTS = {"uk": glob.glob(os.path.join(site.getusersitepackages(), "pymorphy3_dicts_uk", "data"))}
MANUAL = {"ru": RU_MANUAL, "uk": UK_MANUAL}


def _morph(lang):
    try:
        import pymorphy3
    except ImportError:
        sys.exit("pymorphy3 is not installed: pip install pymorphy3")
    path = DICTS.get(lang)
    return pymorphy3.MorphAnalyzer(path=path[0], lang=lang) if path else pymorphy3.MorphAnalyzer()


def _parse(morph, word, prefer=None):
    parses = morph.parse(word)
    if prefer:
        for p in parses:
            if prefer in p.tag:
                return p
    return parses[0]


OBLIQUE = {"gent", "datv", "ablt", "loct"}


def slavic_case(morph, name, case, extra=()):
    """A case form of a name group.  The head noun is inflected first and the
    adjectives before it agree with it.  When the last word is already in an
    oblique case (меч хаоса), the head is the first noun of the group instead.
    Returns None when the dictionary has no answer or nothing changes."""
    parts = name.split()
    lower = [w.lower() for w in parts]
    head = len(parts) - 1
    # "паличка шаленості": when the last word's main reading is an oblique
    # case, the words after the first noun are left alone
    last_nouns = [p for p in morph.parse(lower[-1]) if "NOUN" in p.tag]
    if last_nouns and any(g in last_nouns[0].tag for g in OBLIQUE) and len(parts) > 1:
        head = 0
    head_parses = [p for p in morph.parse(lower[head]) if "NOUN" in p.tag]
    if not head_parses:
        return None   # not a noun group (a spell or buff phrase)
    hf = None
    for candidate in head_parses:          # the first reading the dictionary can inflect
        hf = candidate.inflect({case} | set(extra))
        if hf:
            break
    if not hf or hf.word == lower[head]:
        return None
    # adjectives take the case and the gender of the head (animacy is the noun's business)
    grams = {case} | {g for g in ("masc", "femn", "neut", "plur", "sing") if g in hf.tag}
    out = []
    for i, (w, lw) in enumerate(zip(parts, lower)):
        if i == head:
            out.append(hf.word)
        elif i < head:
            parsed = _parse(morph, lw, "ADJF")
            if "ADJF" in parsed.tag or "PRTF" in parsed.tag:
                f = parsed.inflect(grams)
                w = f.word if f else w
            out.append(w)
        else:
            out.append(w)   # after the head: untouched
    for i, (o, w) in enumerate(zip(out, parts)):   # keep the capitals of the name
        if w[0].isupper():
            out[i] = o[0].upper() + o[1:]
    return " ".join(out)


# item names a rule must not touch (phrases, or already an oblique form)
ITEM_SKIP = {"Раз и в Глаз", "Щурності", "Голова Крампуса", "Амулет Эндора", "Амулет Ендора",
              "Ядро Ледяного Стража", "Ядро крижаного стража"}


def slavic_accusative(morph, name):
    """Accusative of a thing's name (items are inanimate: masculine = nominative).
    None when it equals the nominative - then no key is needed."""
    words = name.lower().split()
    # a genitive inside the group ("ядро ледяного стража") belongs to a longer
    # chain than this rule composes: leave such names and listed oddities alone
    for w in words[1:-1]:
        nouns = [q for q in morph.parse(w) if "NOUN" in q.tag]
        if nouns and any(g in nouns[0].tag for g in OBLIQUE):
            return None
    if name in ITEM_SKIP:
        return None
    form = slavic_case(morph, name, "accs", ("inan",))
    if form and form.lower() == name.lower():
        return None
    return form


def generate_slavic(lang):
    texts = strings("values-" + lang)
    morph = _morph(lang)
    beings = being_kinds()
    changes, skipped = [], 0
    for kind in all_kinds(texts):
        name = texts.get(kind + "_Name")
        if not name or "%" in name:
            continue
        # a being can be the target of the hero ("ударил торговца"): the
        # objective is the animate accusative, for a masculine being the
        # genitive.  Items have their own generator (things are inanimate).
        # appended first so it lands after Name_Gen in the file
        if kind in beings and not texts.get(kind + "_Name_Objective"):
            gender_gram = {"masculine": "masc", "feminine": "femn", "neuter": "neut"}.get(
                    (texts.get(kind + "_Gender") or "").strip())
            acc = MANUAL[lang].get(kind)
            if not acc and gender_gram:
                acc = slavic_case(morph, name, "accs", ("anim", gender_gram))
            if acc and acc.lower() != name.lower():
                changes.append((kind, kind + "_Name_Objective", acc))
        key = kind + "_Name_Gen"
        if texts.get(key):
            continue
        form = MANUAL[lang].get(kind) or slavic_case(morph, name, "gent")
        if not form:
            skipped += 1
            print("  no genitive for", kind, repr(name))
            continue
        changes.append((kind, key, form))
    n = write("values-" + lang, changes)
    print("%s: %d genitive forms written, %d without an answer" % (lang, n, skipped))


def generate_item_objectives(lang):
    """<Kind>_Name_Objective for things (keys with an _Info and no gender):
    what the 'stole <item>' line needs.  A hand curated objective stays."""
    texts = strings("values-" + lang)
    morph = _morph(lang)
    changes, skipped = [], 0
    for kind in sorted(k[:-len("_Info")] for k in texts if k.endswith("_Info")):
        name = texts.get(kind + "_Name")
        if not name or "%" in name or kind + "_Gender" in texts or texts.get(kind + "_Name_Objective"):
            continue
        form = slavic_accusative(morph, name)
        if not form:
            skipped += 1
            continue
        changes.append((kind, kind + "_Name_Objective", form))
    n = write("values-" + lang, changes)
    print("%s: %d item objectives written, %d unchanged (= nominative)" % (lang, n, skipped))


# ---- Polish ----


def _pl_adj(word, gender, case):
    """Adjective or participle agreeing with a noun of the given gender.
    For the masculine accusative of a thing the caller passes case "acc_nom"."""
    low = word.lower()
    if case == "acc_nom":
        return word
    if low.endswith("i"):                      # soft stem: elficki -> elfickiego, gnolli -> gnollego
        if case == "gen" or gender == "m":
            return word[:-2] + "ego" if low[-2] == "l" else word + "ego"
        return word
    if low.endswith("y"):
        return word[:-1] + ("ego" if case == "gen" or gender == "m" else "e")
    if low.endswith("a"):
        if gender != "f":
            return word
        if case == "gen":
            return word[:-1] + ("iej" if low[-2] in "kg" else "ej")
        return word[:-1] + "ą"
    if low.endswith("e") and case == "gen" and gender != "f":
        return word + "go"
    return word


def _pl_noun(low, case, gender):
    gen, _ = PL_NOUNS[low]
    if case == "gen":
        return gen
    if gender == "p":
        return gen
    if gender == "m":
        return low if low in PL_INANIMATE else gen   # beings take the genitive, things the nominative
    if gender == "f" and low.endswith("a"):
        return low[:-1] + "ę"
    return low


def pl_form(name, case):
    """Name group in the accusative ("acc") or genitive ("gen").
    None when a word of the name is not covered by the tables."""
    words = name.strip().rstrip(".").split()
    low = [w.lower() for w in words]
    hyphen_head = "-" in words[-1] and low[-1].split("-")[-1] in PL_NOUNS
    tail = low[-1].split("-")[-1] if hyphen_head else low[-1]
    if tail in PL_COMPLEMENT:
        head = 0                      # "jajo pająka": the last word is already a genitive
    elif tail in PL_NOUNS:
        head = len(words) - 1
    else:
        head = len(words) - 1         # a postposed adjective: "topór bitewny"
        while head > 0 and low[head] not in PL_NOUNS:
            head -= 1
        if low[head] not in PL_NOUNS:
            return None
    head_key = low[head].split("-")[-1] if "-" in words[head] else low[head]
    gender = PL_NOUNS[head_key][1]
    # a thing in the accusative keeps its adjectives in the nominative too
    adj_case = "acc_nom" if case == "acc" and gender == "m" and head_key in PL_INANIMATE else case
    out = []
    for i, (w, lw) in enumerate(zip(words, low)):
        first = w[0].isupper()

        def cap(x):
            return x[0].upper() + x[1:] if first and x else x

        if i == head:
            stem = w.rsplit("-", 1)[0] + "-" if hyphen_head else ""
            out.append(cap(stem + _pl_noun(lw.split("-")[-1] if hyphen_head else lw, case, gender)))
        elif lw in PL_NOUNS:
            out.append(cap(_pl_noun(lw, case, PL_NOUNS[lw][1])))
        elif head == 0 and i > head and tail in PL_COMPLEMENT:
            out.append(w)
        else:
            out.append(cap(_pl_adj(w, gender, adj_case)))
    return " ".join(out)


def generate_pl():
    texts = strings("values-pl")
    changes, skipped = [], 0
    for kind in all_kinds(texts):
        name = texts.get(kind + "_Name")
        if not name or "%" in name:
            continue
        current = texts.get(kind + "_Name_Objective")
        need_acc = not current or current.lower() == name.lower()
        if not need_acc and texts.get(kind + "_Name_Gen"):
            continue
        if kind in PL_MANUAL:
            acc, gen = PL_MANUAL[kind]
        else:
            acc, gen = pl_form(name, "acc"), pl_form(name, "gen")
        if need_acc and not acc or not texts.get(kind + "_Name_Gen") and not gen:
            skipped += 1
            print("  no Polish form for", kind, repr(name))
            continue
        # a hand curated objective stays (the plain name, or its copy, does not)
        if need_acc:
            changes.append((kind, kind + "_Name_Objective", acc))
        if not texts.get(kind + "_Name_Gen"):
            changes.append((kind, kind + "_Name_Gen", gen))
    n = write("values-pl", changes)
    print("pl: %d forms written, %d kinds skipped" % (n, skipped))


# ---- indefinite noun phrases ({1:indef} of the hero-as-attacker lines) ----

INDEF_COLUMN = {"fr": 0, "it": 1, "es": 2, "pt-rBR": 3, "de": 4}


def _it_uno_trigger(name):
    """Italian un / uno: uno before s+consonant, z, gn, ps, x, y."""
    return re.match(r"^(s[^aeiouàèéìòù]|z|gn|ps|x|y)", name.lower()) is not None


def indef_article(lang, gender, name, plural):
    low = name[0].lower() if name else ""
    if lang == "fr":
        return "des " if plural else ("une " if gender == "f" else "un ")
    if lang == "es":
        return "unos " if plural else ("una " if gender == "f" else "un ")
    if lang == "pt-rBR":
        return "uns " if plural else ("uma " if gender == "f" else "um ")
    if lang == "nl":
        return "" if plural else "een "
    if lang == "de":
        if plural:
            return ""
        return {"m": "einen ", "f": "eine ", "n": "ein "}[gender]
    if lang == "it":
        if plural:
            return "dei " if gender == "m" else "delle "
        if gender == "f":
            # the apostrophe is XML-escaped in the resource file
            return "un\\'" if low in "aeiouàèéìòù" else "una "
        return "uno " if _it_uno_trigger(name) else "un "
    raise AssertionError(lang)


def generate_indef():
    """<Kind>_Name_Indef: the noun phrase with its indefinite article, the form
    the {1:indef} slot of the _p2 combat lines renders.  German also stores the
    dative (<Kind>_Name_Dat, "von einem Skorpion")."""
    total = 0
    for locale in ("values-fr", "values-it", "values-es", "values-pt-rBR", "values-nl", "values-de"):
        texts = strings(locale)
        lang = code(locale)
        changes, skipped = [], 0
        for kind in sorted(being_kinds()):
            name = texts.get(kind + "_Name")
            if not name or "%" in name or texts.get(kind + "_Name_Indef"):
                continue
            if lang == "it" and kind in INDEF_IT_SKIP:
                skipped += 1
                print("  it: name already carries an article,", kind, repr(name))
                continue
            if kind in INDEF_PROPER:
                continue   # the bare name is the indefinite form
            gender = None
            plural = kind in INDEF_PLURAL
            if lang != "nl":   # nl has one indefinite article for every noun
                gender = token_gender(texts, kind) or table_gender(lang, kind)
            if gender is None and not plural and lang != "nl":
                skipped += 1
                print("  no", lang, "gender for", kind, repr(name))
                continue
            stripped = name.strip()
            body = _de_accusative(stripped) if lang == "de" else stripped
            form = indef_article(lang, gender, body, plural) + body
            if form == name.strip():
                continue   # the bare name is the form: nothing to store
            changes.append((kind, kind + "_Name_Indef", form))
            if lang == "de" and not plural and not texts.get(kind + "_Name_Dat"):
                dat = {"m": "einem ", "f": "einer ", "n": "einem "}[gender] + name.strip()
                changes.append((kind, kind + "_Name_Dat", dat))
        total += write(locale, changes)
        print("%s: %d indefinite forms written, %d skipped" % (lang, len(changes), skipped))
    print("indef: %d forms written" % total)


REFRESH_ROLES = ("Objective", "Gen", "Indef", "Dat")


def refresh_forms(kinds):
    """Drop the generator-owned stored forms of these kinds in every locale
    and build them again from the current name + gender.  Called after a
    <Kind>_Gender override: the old forms were inflected for the old gender.
    The hand tables (MANUAL, PL_MANUAL) still win inside the generators."""
    # Only the generator-owned forms: (locale dir, roles it stores here).
    # A hand-translated Objective of another language is not touched. German
    # Dat is hand-authored (dative adjective endings and noun declension), so
    # it stays out of the owned set and is never dropped by a refresh.
    owned = {("values-ru", "Objective"), ("values-ru", "Gen"),
             ("values-uk", "Objective"), ("values-uk", "Gen"),
             ("values-pl", "Objective"), ("values-pl", "Gen")} | {
        ("values-" + lang, "Indef")
        for lang in INDEF_COLUMN}
    for locale in sorted({d for d, _ in owned}):
        path = RES / locale / "strings_all.xml"
        raw = path.read_text(encoding="utf-8")
        for kind in kinds:
            for role in sorted({r for d, r in owned if d == locale}):
                raw = re.sub(r'[ \t]*<string name="%s_Name_%s">.*?</string>[ \t]*\n?'
                             % (re.escape(kind), role), "", raw, flags=re.S)
        ET.fromstring(raw)
        path.write_text(raw, encoding="utf-8")
    for one in ("ru", "uk"):
        generate_slavic(one)
        generate_item_objectives(one)
    generate_pl()
    generate_indef()


def main():
    argv = sys.argv[1:]
    if "--refresh-forms" in argv:
        kinds = [k for k in argv[argv.index("--refresh-forms") + 1].split(",") if k]
        refresh_forms(kinds)
    if "--lang" in argv:
        lang = argv[argv.index("--lang") + 1]
        if lang == "items":
            for one in ("ru", "uk"):
                generate_item_objectives(one)
        elif lang == "pl":
            generate_pl()
        elif lang == "genders":
            generate_genders(reseed="--reseed" in argv)
        elif lang == "indef":
            generate_indef()
        elif lang in MANUAL:
            generate_slavic(lang)
        else:
            sys.exit("unknown --lang " + lang)
    bad = failing = 0
    for locale in locales():
        miss = missing(locale)
        miss += [(k, "gender") for k in missing_genders(locale)]
        if not miss:
            continue
        must_pass = code(locale) in COMPLETE or (
            code(locale) in INDEF_COMPLETE
            and any(role == "indef" for _, role in miss))
        print("%-6s %3d forms missing%s" % (code(locale), len(miss),
                                           "" if must_pass else "  (not yet complete)"))
        bad += len(miss)
        if must_pass:
            failing += len(miss)
        if "--report" in argv:
            for kind, role in miss:
                print("   ", kind, role)
    print("nlg forms: %d missing, %d in complete languages" % (bad, failing))
    return 1 if failing and "--check" in argv else 0


if __name__ == "__main__":
    sys.exit(main())
