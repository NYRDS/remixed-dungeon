package com.watabou.pixeldungeon.utils;

import com.nyrds.platform.util.StringsManager;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure part of the language aware layer: plural categories, slot templates
 * and the regular name rules. Runs without a game instance; the string table
 * it needs for the agreement-suffix lookups is injected directly.
 */
public class NlgTest {

    static {
        try {
            Field strings = StringsManager.class.getDeclaredField("sStringMap");
            strings.setAccessible(true);
            TEST_STRINGS = (Map<String, String>) strings.get(null);
            Field arrays = StringsManager.class.getDeclaredField("sStringsMap");
            arrays.setAccessible(true);
            TEST_ARRAYS = (Map<String, String[]>) arrays.get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final Map<String, String> TEST_STRINGS;
    private static final Map<String, String[]> TEST_ARRAYS;

    private static void putString(String key, String value) {
        TEST_STRINGS.put(key, value);
    }

    private static void putArray(String key, String... values) {
        TEST_ARRAYS.put(key, values);
    }

    private static void clearTable() {
        TEST_STRINGS.clear();
        TEST_ARRAYS.clear();
    }

    @org.junit.After
    public void wipeInjectedStrings() {
        clearTable();
    }

    private static final int
            OTHER = Nlg.OTHER, ZERO = Nlg.ZERO, ONE = Nlg.ONE, TWO = Nlg.TWO, FEW = Nlg.FEW, MANY = Nlg.MANY;

    private static void pl(String lang, long n, int expected) {
        assertEquals(lang + " " + n, expected, Nlg.pluralCategory(lang, n));
    }

    @Test
    public void pluralsRuUk() {
        for (String l : new String[]{"ru", "uk", "ru_RU"}) {
            pl(l, 1, ONE); pl(l, 2, FEW); pl(l, 4, FEW); pl(l, 5, MANY); pl(l, 11, MANY);
            pl(l, 14, MANY); pl(l, 21, ONE); pl(l, 22, FEW); pl(l, 25, MANY); pl(l, 0, MANY);
        }
    }

    @Test
    public void pluralsPl() {
        pl("pl", 1, ONE); pl("pl", 2, FEW); pl("pl", 5, MANY); pl("pl", 12, MANY); pl("pl", 22, FEW);
    }

    @Test
    public void pluralsArHe() {
        pl("ar", 0, ZERO); pl("ar", 1, ONE); pl("ar", 2, TWO); pl("ar", 3, FEW); pl("ar", 10, FEW);
        pl("ar", 11, MANY); pl("ar", 99, MANY); pl("ar", 100, OTHER); pl("ar", 101, ONE);
        pl("ar", 102, OTHER); pl("ar", 1003, FEW);
        pl("he", 1, ONE); pl("he", 2, TWO); pl("he", 3, OTHER);
    }

    @Test
    public void pluralsWest() {
        pl("fr", 0, ONE); pl("fr", 1, ONE); pl("fr", 2, OTHER);
        pl("pt-rBR", 0, ONE); pl("pt-rBR", 1, ONE); pl("pt-rBR", 2, OTHER);
        for (String l : new String[]{"en", "de", "nl", "el", "es", "it", "hu", "tr"}) {
            pl(l, 1, ONE); pl(l, 0, OTHER); pl(l, 2, OTHER);
        }
    }

    @Test
    public void pluralsOtherOnly() {
        for (String l : new String[]{"ja", "ko", "vi", "in", "id", "ms", "zh-rCN", "zh-rTW"}) {
            pl(l, 0, OTHER); pl(l, 1, OTHER); pl(l, 5, OTHER);
        }
        assertEquals(OTHER, Nlg.pluralCategory(null, 1));
    }

    @Test
    public void legacyTemplatesGoThroughPrintf() {
        assertEquals("gnoll hit rat", Nlg.format("%1$s hit %2$s", "gnoll", "rat"));
        assertEquals("3 arrows", Nlg.format("%d arrows", 3));
        assertEquals("a {not a slot} b", Nlg.format("a {not a slot} b"));
        assertEquals("{9} stays", Nlg.format("{9} stays"));
    }

    @Test
    public void slotTemplates() {
        assertEquals("gnoll hit rat", Nlg.format("{0} hit {1}", "gnoll", "rat"));
        assertEquals("3 arrows", Nlg.format("{0} arrows", 3));
        assertEquals("", Nlg.format("{0}", (Object) null));
    }

    @Test
    public void formedArgumentsPickTheirOwnForms() {
        Nlg.Formed formed = role -> "nom".equals(role) || role == null ? "крыса" : role + "-form";
        assertEquals("крыса ударила obj-form", Nlg.format("{0} ударила {1:obj}", formed, formed));
        // legacy printf only knows plain names
        assertEquals("крыса hit крыса", Nlg.format("%1$s hit %2$s", formed, formed));
        // a typed array must survive the legacy branch (it is not written into)
        Nlg.Formed[] typed = {formed, formed};
        assertEquals("крыса hit крыса", Nlg.format("%1$s hit %2$s", (Object[]) typed));
        assertEquals("typed stays typed", Nlg.Formed.class, typed.getClass().getComponentType());
    }

    @Test
    public void turkishEndings() {
        String tr = "tr";
        assertEquals("gnollu", Nlg.inflect(tr, "gnoll", "obj"));
        assertEquals("arabanın", Nlg.inflect(tr, "araba", "gen"));   // no y before the genitive
        assertEquals("kedinin", Nlg.inflect(tr, "kedi", "gen"));
        assertEquals("langı", Nlg.inflect(tr, "lang", "obj"));         // final g does not soften
        assertEquals("gnolla", Nlg.inflect(tr, "gnoll", "dat"));
        assertEquals("gnolldan", Nlg.inflect(tr, "gnoll", "abl"));
        assertEquals("gnollun", Nlg.inflect(tr, "gnoll", "gen"));
        assertEquals("kitabı", Nlg.inflect(tr, "kitap", "obj"));     // p -> b
        assertEquals("köpeği", Nlg.inflect(tr, "köpek", "obj"));     // k -> ğ, front
        assertEquals("kapıyı", Nlg.inflect(tr, "kapı", "obj"));      // buffer y
        assertEquals("ızci gnollu", Nlg.inflect(tr, "ızci gnoll", "obj"));
        assertEquals("Gnollu", Nlg.inflect(tr, "Gnoll", "obj"));
        assertEquals("kedi", Nlg.inflect(tr, "kedi", "nom"));        // unknown role: untouched
        assertEquals("xyz", Nlg.inflect(tr, "xyz", "obj"));          // no vowel: untouched
    }

    @Test
    public void hungarianEndings() {
        String hu = "hu";
        assertEquals("patkányt", Nlg.inflect(hu, "patkány", "obj"));
        assertEquals("gnollot", Nlg.inflect(hu, "gnoll", "obj"));
        assertEquals("hőst", Nlg.inflect(hu, "hős", "obj"));
        assertEquals("elemet", Nlg.inflect(hu, "elem", "obj"));
        assertEquals("rókát", Nlg.inflect(hu, "róka", "obj"));
        assertEquals("patkánynak", Nlg.inflect(hu, "patkány", "dat"));
        assertEquals("gnollnak", Nlg.inflect(hu, "gnoll", "dat"));
        assertEquals("patkánytól", Nlg.inflect(hu, "patkány", "abl"));
        assertEquals("kismacska patkányt", Nlg.inflect(hu, "kismacska patkány", "obj"));
    }

    @Test
    public void koreanParticles() {
        String ko = "ko";
        assertEquals("쥐를", Nlg.inflect(ko, "쥐", "obj"));          // ends with a vowel
        assertEquals("쥐가", Nlg.inflect(ko, "쥐", "subj"));
        assertEquals("강을", Nlg.inflect(ko, "강", "obj"));          // ends with a final consonant
        assertEquals("강이", Nlg.inflect(ko, "강", "subj"));
        assertEquals("고양이를", Nlg.inflect(ko, "고양이", "obj"));   // ends with a vowel
        assertEquals("고양이가", Nlg.inflect(ko, "고양이", "subj"));
        assertEquals("고양이에게", Nlg.inflect(ko, "고양이", "dat"));
        assertEquals("gnoll을/를", Nlg.inflect(ko, "gnoll", "obj"));  // not hangul: both shown
    }

    @Test
    public void countSlotsFollowThePluralFamily() {
        // the family is looked up in the string table, which a unit test does not
        // have: an unknown family degrades to the bare number, never to a slot
        assertEquals("3", Nlg.count("Nlg_NoSuchFamily", 3));
        assertEquals("x", Nlg.count("Nlg_NoSuchFamily", "x"));
        assertEquals("3", Nlg.format("{0:#Nlg_NoSuchFamily}", 3));
    }

    @Test
    public void statusLabelPicksTheGenderVariant() {
        clearTable();
        putString("Char_StaPoisoned", "отравлен");
        putString("Char_StaPoisoned_f", "отравлена");
        assertEquals("отравлена", Nlg.statusLabel("Char_StaPoisoned", Utils.FEMININE));
        assertEquals("отравлен", Nlg.statusLabel("Char_StaPoisoned", Utils.MASCULINE));
        assertEquals("отравлен", Nlg.statusLabel("Char_StaPoisoned", 7));  // no letter: the base
    }

    @Test
    public void theHeroSubjectPicksTheSecondPerson() {
        clearTable();
        putString("TestMsg_p2_m", "p2-m");
        putString("TestMsg_m", "m");
        Nlg.SecondPersonSubject hero = role -> "ты";
        assertEquals("p2-m", Nlg.msg("TestMsg", Utils.MASCULINE, hero, "rat"));
        assertEquals("m", Nlg.msg("TestMsg", Utils.MASCULINE, (Object) "mob", "rat"));
    }

    @Test
    public void agreementSuffixLookupOrder() {
        clearTable();
        putString("TestMsg_p2_m", "p2-m");
        putString("TestMsg_p2", "p2");
        putString("TestMsg_m", "m");
        putString("TestMsg", "base");

        assertEquals("p2-m", Nlg.template("TestMsg", Utils.MASCULINE, true));
        assertEquals("p2", Nlg.template("TestMsg", Utils.FEMININE, true));    // no _p2_f
        assertEquals("m", Nlg.template("TestMsg", Utils.MASCULINE, false));
        assertEquals("base", Nlg.template("TestMsg", Utils.FEMININE, false)); // no _f
        assertEquals("base", Nlg.template("TestMsg", Utils.NEUTER, false));   // no _n
        assertEquals("base", Nlg.template("TestMsg", 7, false));              // no letter
        assertEquals("m", Nlg.msg("TestMsg", Utils.MASCULINE, "x", "y"));     // a plain arg stays third person
    }

    @Test
    public void agreementSuffixPrefersTheCombinedVariant() {
        clearTable();
        putString("TestMsg_p2", "p2");
        putString("TestMsg_p2_f", "p2-f");
        putString("TestMsg", "base");

        assertEquals("p2-f", Nlg.template("TestMsg", Utils.FEMININE, true));
        assertEquals("p2", Nlg.template("TestMsg", Utils.MASCULINE, true));
    }

    @Test
    public void legacyArrayIsTheLastResort() {
        clearTable();
        putArray("TestArr", "neuter", "masc", "fem");

        assertEquals("masc", Nlg.template("TestArr", Utils.MASCULINE, false));
        assertEquals("neuter", Nlg.template("TestArr", Utils.NEUTER, false));
        assertEquals("fem", Nlg.template("TestArr", Utils.FEMININE, false));
        assertEquals("fem", Nlg.template("TestArr", 9, false));              // clamped to the last entry
        assertEquals("masc", Nlg.template("TestArr", Utils.MASCULINE, true)); // no p2 data: the array still answers
        assertEquals("", Nlg.template("TestArr_NeverDefined", 1, false));
    }

    @Test
    public void suffixWinsOverTheLegacyArray() {
        clearTable();
        putArray("TestMix", "neuter", "masc", "fem");
        putString("TestMix_m", "suffixed");

        assertEquals("suffixed", Nlg.template("TestMix", Utils.MASCULINE, false));
        assertEquals("fem", Nlg.template("TestMix", Utils.FEMININE, false)); // _f not defined: array
    }

    @Test
    public void languagesWithoutRulesKeepTheName() {
        for (String l : new String[]{"en", "ru", "uk", "pl", "de", "fr", "ja"}) {
            assertEquals("sample name", Nlg.inflect(l, "sample name", "obj"));
            assertEquals("sample name", Nlg.inflect(l, "sample name", "abl"));
        }
    }

    // ---- model v2 A: features on everything formed (bd 15a5) ----

    @Test
    public void featuresDefaultToCommonNeuterSingular() {
        Nlg.Formed formed = role -> "x";   // a lambda implements nameForm only
        assertEquals(Nlg.Features.NEUTER_SINGULAR, formed.features());
    }

    @Test
    public void featuresOfGenderRebuildsOnlyTheGender() {
        Nlg.Features f = new Nlg.Features(Utils.MASCULINE, false, false);
        assertEquals(Utils.FEMININE, f.ofGender(Utils.FEMININE).gender);
        assertEquals(false, f.ofGender(Utils.FEMININE).plural);
        assertEquals(true, f.ofGender(Utils.MASCULINE) == f);   // unchanged: the same instance
        assertTrue(new Nlg.Features(Utils.NEUTER, true, true)
                .equals(new Nlg.Features(Utils.NEUTER, true, true)));
        assertFalse(new Nlg.Features(Utils.NEUTER, true, false)
                .equals(new Nlg.Features(Utils.NEUTER, true, true)));
    }

    @Test
    public void entityFormWithFeaturesKeepsTheStoredFormPath() {
        clearTable();
        putString("Rat_Name", "крыса");
        putString("Rat_Name_Gen", "крысы");
        Nlg.Features fem = new Nlg.Features(Utils.FEMININE, false, false);
        // the stored form wins regardless of the features (they feed the v2 derivations)
        assertEquals("крысы", Nlg.entityForm("Rat", "крыса", "gen", fem));
        // no stored form: the case rules stay the plain-name path of the language
        putString("Gnoll_Name", "gnoll");
        assertEquals("gnoll", Nlg.entityForm("Gnoll", "gnoll", "gen", fem));
    }

    // ---- model v2 C: agreement declaration = the suffix set, closest-first (bd 15a5) ----

    private static class TestFormed implements Nlg.Formed {
        final String name;
        final Nlg.Features features;

        TestFormed(String name, Nlg.Features features) {
            this.name = name;
            this.features = features;
        }

        @Override
        public String nameForm(String role) {
            return name;
        }

        @Override
        public Nlg.Features features() {
            return features;
        }
    }

    /** the hero double: the one formed thing that speaks in second person */
    private static final class TestHero extends TestFormed implements Nlg.SecondPersonSubject {
        TestHero(String name, Nlg.Features features) {
            super(name, features);
        }
    }

    @Test
    public void pluralJoinsTheAgreementChain() {
        clearTable();
        putString("TMsg_pl_f", "pl-f");
        putString("TMsg_f", "f");
        putString("TMsg", "base");

        Nlg.Features fem = new Nlg.Features(Utils.FEMININE, false, false);
        Nlg.Features femPl = new Nlg.Features(Utils.FEMININE, true, false);
        assertEquals("f", Nlg.template("TMsg", fem, false));
        assertEquals("pl-f", Nlg.template("TMsg", femPl, false));
        // a singular subject never asks for _pl
        putString("TMsg_pl", "pl");
        assertEquals("base", Nlg.template("TMsg", new Nlg.Features(Utils.NEUTER, false, false), false));
        assertEquals("pl", Nlg.template("TMsg", new Nlg.Features(Utils.NEUTER, true, false), false));
    }

    @Test
    public void personBeforeNumberBeforeGender() {
        clearTable();
        putString("TMsg_f", "f");
        putString("TMsg_pl", "pl");
        putString("TMsg_pl_f", "pl-f");
        putString("TMsg_p2_pl", "p2-pl");
        putString("TMsg_p2", "p2");
        putString("TMsg", "base");

        Nlg.Features femPl = new Nlg.Features(Utils.FEMININE, true, false);
        // third person: the full gender x number grid, more dimensions first
        assertEquals("pl-f", Nlg.template("TMsg", femPl, false));
        // second person: the person levels come first, gender last
        assertEquals("p2-pl", Nlg.template("TMsg", femPl, true));
        putString("TMsg_p2_pl_f", "p2-pl-f");
        assertEquals("p2-pl-f", Nlg.template("TMsg", femPl, true));
    }

    @Test
    public void featureDrivenMsgReadsTheSubject() {
        clearTable();
        putString("TMsg_pl_f", "pl-f");
        putString("TMsg", "base");
        Nlg.Features femPl = new Nlg.Features(Utils.FEMININE, true, false);
        TestFormed ratPack = new TestFormed("крысы", femPl);
        assertEquals("pl-f", Nlg.msg("TMsg", ratPack, "x"));
        // the old gender overload is untouched
        putString("TMsg_f", "f");
        assertEquals("f", Nlg.msg("TMsg", Utils.FEMININE, "x"));
        // a non-formed first argument keeps the plain base
        assertEquals("base", Nlg.msg("TMsg", "mob", "x"));
        // a second-person subject picks the _p2 level of its features
        clearTable();
        putString("TMsg_p2_m", "p2-m");
        putString("TMsg", "base");
        Nlg.Formed hero = new TestHero("ты", new Nlg.Features(Utils.MASCULINE, false, false));
        assertEquals("p2-m", Nlg.msg("TMsg", hero, "rat"));
    }

    @Test
    public void legacyArrayStillAnswersLast() {
        clearTable();
        putArray("TArr", "neuter", "masc", "fem");
        assertEquals("masc", Nlg.template("TArr", new Nlg.Features(Utils.MASCULINE, true, false), false));
        assertEquals("neuter", Nlg.template("TArr", new Nlg.Features(Utils.NEUTER, false, false), false));
    }

    // ---- a String argument is already-formed text (bd qhje) ----

    @Test
    public void stringSlotsRenderVerbatimInEveryRole() {
        // a bare slot renders as is
        assertEquals("gnoll hit rat", Nlg.format("{0} hit {1}", "gnoll", "rat"));
        // a role on a plain string never inflects it - the rules of tr/hu/ko
        // apply to entities only, never by guesswork over raw text
        for (String lang : new String[]{"tr", "hu", "ko", "ru", "pl", "en"}) {
            assertEquals("vowel " + lang, "a vowel", Nlg.inRole("a vowel", "obj"));
            assertEquals("rat " + lang, "rat", Nlg.inRole("rat", "abl"));
            assertEquals("gen " + lang, "hayırsever", Nlg.inRole("hayırsever", "gen"));
        }
        assertEquals("verbatim verbatim", Nlg.format("{0:obj} {1:abl}", "verbatim", "verbatim"));
    }

    @Test
    public void stringSlotsRenderVerbatimRegardlessOfLiveLanguage() {
        // the language switch is inaccessible in a unit test; the role rules
        // were picked by Nlg.inflect(language()) - prove the deterministic
        // path does not consult any language state at all
        assertEquals("deneme", Nlg.inRole("deneme", "dat"));
        assertEquals("gnollnak", Nlg.inflect("hu", "gnoll", "dat")); // the rule itself is alive
    }

    @Test
    public void nullAndNonStringSlots() {
        assertEquals("", Nlg.inRole(null, "obj"));
        assertEquals("7", Nlg.inRole(7, "obj"));
        assertEquals("7", Nlg.format("{0:obj}", 7));
    }
}
