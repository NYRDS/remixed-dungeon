package com.watabou.pixeldungeon.utils;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * Pure part of the language aware layer: plural categories, slot templates
 * and the regular name rules. Runs without a game instance.
 */
public class NlgTest {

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
    public void languagesWithoutRulesKeepTheName() {
        for (String l : new String[]{"en", "ru", "uk", "pl", "de", "fr", "ja"}) {
            assertEquals("sample name", Nlg.inflect(l, "sample name", "obj"));
            assertEquals("sample name", Nlg.inflect(l, "sample name", "abl"));
        }
    }
}
