package com.watabou.pixeldungeon.utils;

import com.nyrds.LuaInterface;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.pixeldungeon.game.GamePreferences;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Language aware assembly of non static text.
 *
 * A template may address its arguments as slots:
 * <ul>
 *   <li>{@code {0}} - argument as is</li>
 *   <li>{@code {1:obj}} - argument in a grammatical role (obj, gen, dat, abl, ...)</li>
 *   <li>{@code {0:#Nlg_Points}} - a count: the argument is rendered with the
 *       plural category it has in this language, by the template family
 *       {@code Nlg_Points_<category>} (one, few, many, other...), which
 *       itself addresses the number as {@code {0}}</li>
 * </ul>
 * Templates without slots go through the legacy printf path unchanged.
 *
 * Roles are resolved by the argument itself when it is {@link Formed} (a stored
 * form {@code <Kind>_Name_<Role>} or the regular rules of the current language -
 * the suffixes and particles of tr/hu/ko). Any other argument is already-formed
 * text and renders verbatim in every role. No morphology libraries, no
 * reflection, no guesswork over plain strings.
 */
public final class Nlg {

    private Nlg() {}

    /** The grammatical features of a thing: what words agree with besides its
     * case - its gender, its number, and whether it is a proper name
     * (proper names take no article). The default of everything formed is a
     * common-noun neuter singular. */
    public static final class Features {
        public final int gender;      // Utils.NEUTER / MASCULINE / FEMININE
        public final boolean plural;
        public final boolean proper;

        public static final Features NEUTER_SINGULAR = new Features(Utils.NEUTER, false, false);

        public Features(int gender, boolean plural, boolean proper) {
            this.gender = gender;
            this.plural = plural;
            this.proper = proper;
        }

        public Features ofGender(int gender) {
            return gender == this.gender ? this : new Features(gender, plural, proper);
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Features)) {
                return false;
            }
            Features f = (Features) o;
            return gender == f.gender && plural == f.plural && proper == f.proper;
        }

        @Override
        public int hashCode() {
            return gender * 4 + (plural ? 2 : 0) + (proper ? 1 : 0);
        }

        @Override
        public String toString() {
            return (plural ? "pl" : "sg") + "/" + genderLetter(gender) + (proper ? "/proper" : "");
        }
    }

    /** Letter of a gender in the opt-in agreement suffixes
     * ({@code _n _m _f}) and the feature tokens of the formed wrappers. */
    static String genderLetter(int gender) {
        switch (gender) {
            case Utils.NEUTER: return "n";
            case Utils.MASCULINE: return "m";
            case Utils.FEMININE: return "f";
            default: return "";   // no letter: the gendered lookups are skipped
        }
    }

    /** Implemented by anything that can name itself in a grammatical role. */
    public interface Formed {
        String nameForm(String role);

        /** The grammatical features the words agreeing with this thing read:
         * the default is a common-noun neuter singular. */
        default Features features() {
            return Features.NEUTER_SINGULAR;
        }
    }

    /** Implemented by the one Char that speaks in second person: the player
     * hero.  A mirror image or a summoned clone of the hero is not it - its
     * combat log stays third person. */
    public interface SecondPersonSubject extends Formed {
    }

    public static final int OTHER = 0, ZERO = 1, ONE = 2, TWO = 3, FEW = 4, MANY = 5;
    private static final String[] CATS = {"other", "zero", "one", "two", "few", "many"};

    // ---- language ----

    /** Resource folder style code of the UI language: "en", "ru", "pt-rBR", "in"... */
    public static String language() {
        String lang = GamePreferences.uiLanguage();
        if (lang == null || lang.isEmpty()) {
            return "en";
        }
        return lang.replace('_', '-').toLowerCase();
    }

    // ---- plural categories (CLDR, integers) ----

    public static int pluralCategory(String lang, long n) {
        if (lang == null) {
            return OTHER;
        }
        String full = lang.replace('_', '-').toLowerCase();
        String l = full.split("-")[0];
        long m10 = n % 10, m100 = n % 100;

        if (l.startsWith("zh") || l.equals("ja") || l.equals("ko") || l.equals("vi")
                || l.equals("in") || l.equals("id") || l.equals("ms")) {
            return OTHER;
        }
        if (l.equals("ar")) {
            if (n == 0) return ZERO;
            if (n == 1) return ONE;
            if (n == 2) return TWO;
            if (m100 >= 3 && m100 <= 10) return FEW;
            if (m100 >= 11 && m100 <= 99) return MANY;
            return OTHER;
        }
        if (l.equals("ru") || l.equals("uk") || l.equals("be")) {
            if (m10 == 1 && m100 != 11) return ONE;
            if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return FEW;
            return MANY;
        }
        if (l.equals("pl")) {
            if (n == 1) return ONE;
            if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return FEW;
            return MANY;
        }
        if (l.equals("sr")) {
            if (m10 == 1 && m100 != 11) return ONE;
            if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return FEW;
            return OTHER;
        }
        if (l.equals("cs")) {
            if (n == 1) return ONE;
            if (n >= 2 && n <= 4) return FEW;
            return OTHER;
        }
        if (l.equals("ro")) {
            if (n == 1) return ONE;
            if (n == 0 || (m100 >= 1 && m100 <= 19)) return FEW;
            return OTHER;
        }
        if (l.equals("he")) {
            if (n == 1) return ONE;
            if (n == 2) return TWO;
            return OTHER;
        }
        if (l.equals("fil")) {
            return (m10 == 4 || m10 == 6 || m10 == 9) ? OTHER : ONE;
        }
        if (l.equals("hy")) {
            return (n == 0 || n == 1) ? ONE : OTHER;
        }
        if (full.equals("pt-rpt") || full.equals("pt-pt")) {
            return n == 1 ? ONE : OTHER;
        }
        if (l.equals("fr") || l.equals("pt")) {
            return (n == 0 || n == 1) ? ONE : OTHER;
        }
        return n == 1 ? ONE : OTHER;
    }

    public static int pluralCategory(long n) {
        return pluralCategory(language(), n);
    }

    /** Whether the regular rules of a language produce this role. */
    public static boolean ruled(String lang, String role) {
        if (lang == null || role == null) {
            return false;
        }
        switch (lang.split("-")[0]) {
            case "tr":
                return "obj".equals(role) || "dat".equals(role) || "abl".equals(role)
                        || "gen".equals(role) || "loc".equals(role);
            case "hu":
                return "obj".equals(role) || "dat".equals(role) || "abl".equals(role);
            case "ko":
                return "obj".equals(role) || "subj".equals(role) || "topic".equals(role) || "dat".equals(role);
            default:
                return derives(lang.split("-")[0], role);
        }
    }

    /** The open roles of model v2 that a language derives at run time from
     * the features (articles from the gender, pronouns from the gender, the
     * regular plural). Languages not listed here take the nominative and the
     * sweep reports the gap as soft. */
    private static boolean derives(String base, String role) {
        switch (role) {
            case "indef":
            case "def":
                return base.equals("en") || base.equals("fr") || base.equals("it")
                        || base.equals("es") || base.equals("pt") || base.equals("nl")
                        || base.equals("de");
            case "pron":
            case "poss":
            case "refl":
                return base.equals("en") || base.equals("ru");
            case "pl":
                return base.equals("en");
            default:
                return false;
        }
    }

    /** The roles that carry no language case rule: they are derived from the
     * features or stored - never inflected by the tr/hu/ko machinery. */
    private static boolean derivable(String role) {
        switch (role) {
            case "indef":
            case "def":
            case "pron":
            case "poss":
            case "refl":
            case "pl":
                return true;
            default:
                return false;
        }
    }

    /**
     * Languages whose grammar reads a being's gender - agreement suffixes or
     * articles that differ by it (mirrors tools/nlg_keys.GENDER_LANGUAGES).
     * Only they carry {@code <Kind>_Gender} strings; elsewhere the token is
     * data the language never reads and a missing one is simply neuter.
     */
    public static boolean usesGender(String lang) {
        if (lang == null) {
            return false;
        }
        switch (lang.split("-")[0]) {
            case "ru":
            case "uk":
            case "pl":
            case "ar":
            case "he":
            case "fr":
            case "it":
            case "es":
            case "pt":
            case "de":
            case "nl":
                return true;
            default:
                return false;
        }
    }

    public static boolean storesForms(String lang) {
        if (lang == null) {
            return false;
        }
        String base = lang.split("-")[0];
        return "ru".equals(base) || "uk".equals(base) || "pl".equals(base);
    }

    // ---- model v2 D: formed wrappers for non-entity names ----

    /** A noun phrase that is not an entity - a buff, spell, glyph, level,
     * hero class or generated name - declared with its features. Unlike a
     * bare String (which renders verbatim in every role by design), a formed
     * value declares "this is a noun of these features": the case rules of
     * tr/hu/ko and the derivations of the open roles apply to it.
     * Scripts and mods build one with {@code RPD.Nlg:formed(...)}. */
    private static final class NamedForm implements Formed {
        final String name;
        final Features features;

        NamedForm(String name, Features features) {
            this.name = name;
            this.features = features;
        }

        @Override
        public String nameForm(String role) {
            // kind "": a wrapper has no kind, so no stored forms - the
            // rules of the language answer directly
            return entityForm("", name, role, features);
        }

        @Override
        public Features features() {
            return features;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    /** The gender tokens of the formed wrappers: m/f/n and their long forms. */
    private static int genderToken(String token) {
        if (token == null) {
            return Utils.NEUTER;
        }
        switch (token.toLowerCase(Locale.ROOT)) {
            case "m":
            case "masculine":
                return Utils.MASCULINE;
            case "f":
            case "feminine":
                return Utils.FEMININE;
            default:
                return Utils.NEUTER;
        }
    }

    private static boolean pluralToken(String token) {
        return token != null && ("pl".equals(token.toLowerCase(Locale.ROOT))
                || "plural".equals(token.toLowerCase(Locale.ROOT)));
    }

    /** A formed name: neuter, singular, a common noun. */
    @LuaInterface
    public static Formed formed(String name) {
        return new NamedForm(name == null ? "" : name, Features.NEUTER_SINGULAR);
    }

    /** A formed name of this gender: {@code RPD.Nlg:formed("Кurtulmak", "f")}. */
    @LuaInterface
    public static Formed formed(String name, String gender) {
        return new NamedForm(name == null ? "" : name,
                new Features(genderToken(gender), false, false));
    }

    /** A formed name of this gender and number ("sg"/"pl"). */
    @LuaInterface
    public static Formed formed(String name, String gender, String number) {
        return new NamedForm(name == null ? "" : name,
                new Features(genderToken(gender), pluralToken(number), false));
    }

    /** A formed name that is a proper name (takes no article). */
    @LuaInterface
    public static Formed formed(String name, String gender, String number, boolean proper) {
        return new NamedForm(name == null ? "" : name,
                new Features(genderToken(gender), pluralToken(number), proper));
    }

    /** One agreement variant a locale declares for a message base: the
     * suffix dimensions it carries ({@code _p2}, {@code _pl}, a gender
     * letter n/m/f). The bare base is the variant with all three off. */
    public static final class AgreementVariant {
        public final boolean p2;
        public final boolean plural;
        public final boolean gendered;
        public final int gender;   // meaningful only when gendered

        AgreementVariant(boolean p2, boolean plural, boolean gendered, int gender) {
            this.p2 = p2;
            this.plural = plural;
            this.gendered = gendered;
            this.gender = gender;
        }

        /** The key suffix of this variant: "_p2_pl_f" shape, "" for the base. */
        public String suffix() {
            return (p2 ? "_p2" : "") + (plural ? "_pl" : "")
                    + (gendered ? "_" + genderSuffix(gender) : "");
        }

        /** The {@link Features} a subject needs to pick this variant. */
        public Features features() {
            return new Features(gendered ? gender : Utils.NEUTER, plural, false);
        }

        /** The person dimension: a second-person verb form. */
        public boolean secondPerson() {
            return p2;
        }
    }

    /**
     * The agreement variants a locale actually declares for a message base -
     * every suffix combination of the grid that resolves to a string. This
     * is the declaration the lookup reads; a message declares a dimension by
     * carrying any variant of it. Empty when the base is unknown.
     */
    public static java.util.List<AgreementVariant> declaredVariants(String baseKey) {
        java.util.List<AgreementVariant> out = new java.util.ArrayList<>();
        for (boolean p2 : new boolean[]{false, true}) {
            for (boolean pl : new boolean[]{false, true}) {
                for (int[] g : new int[][]{{Utils.NEUTER, 0}, {Utils.MASCULINE, 1},
                        {Utils.FEMININE, 1}}) {
                    AgreementVariant v = new AgreementVariant(p2, pl, g[1] == 1, g[0]);
                    if (!StringsManager.getVar(baseKey + v.suffix()).isEmpty()) {
                        out.add(v);
                    }
                }
            }
        }
        return out;
    }

    // ---- rendering ----

    /**
     * Legacy printf template or slot template, whichever the text is.
     * Never throws: a malformed slot is left as written.
     */
    public static String format(String template, Object... args) {
        if (template == null) {
            return "";
        }
        if (template.indexOf('{') < 0) {
            // a printf template only knows plain names
            Object[] plain = new Object[args.length];   // a plain copy: args may be a typed array
            System.arraycopy(args, 0, plain, 0, args.length);
            for (int i = 0; i < plain.length; i++) {
                if (plain[i] instanceof Formed) {
                    plain[i] = ((Formed) plain[i]).nameForm(null);
                }
            }
            return Utils.legacyFormat(template, plain);
        }
        return render(template, args);
    }

    /** Letter of a subject gender in the opt-in agreement suffixes
     * ({@code _n _m _f}, the agreement inventory of docs/nlg-language-aware-text.md). */
    private static String genderSuffix(int gender) {
        return genderLetter(gender);
    }

    /**
     * The suffix grid of the agreement lookup, most specific first - person
     * before number before gender (person wins ties). A row is only consulted
     * when its dimension is in play: {@code _p2} needs a second-person
     * subject, {@code _pl} a plural one, the gender letter a gendered one.
     * A locale declares a dimension by carrying any variant of it, so a
     * message with only {@code _f} data keeps resolving exactly as before.
     */
    private static final boolean[][] SUFFIX_GRID = {
            {true, true, true}, {true, true, false}, {true, false, true}, {true, false, false},
            {false, true, true}, {false, true, false}, {false, false, true}, {false, false, false},
    };

    /**
     * The template of a gender indexed message in the live locale: the closest
     * variant it provides - {@code base_p2_gender} (second person verb, subject
     * of this gender), {@code base_p2}, {@code base_gender}, the plain
     * {@code base}, and finally the legacy {@code base_0/1/2} array, which the
     * other gendered arrays still ship their data as. Empty when the locale has
     * none of these.
     */
    public static String template(String baseKey, int gender, boolean secondPerson) {
        return template(baseKey, new Features(gender, false, false), secondPerson);
    }

    /** Same, with the full features of the governing (first) argument: the
     * {@code _pl} variants join the chain - person, number, gender, most
     * specific first. The legacy array remains the last resort and stays
     * gender-indexed. */
    public static String template(String baseKey, Features subject, boolean secondPerson) {
        String g = genderSuffix(subject.gender);
        for (boolean[] row : SUFFIX_GRID) {
            if (row[0] && !secondPerson) {
                continue;
            }
            if (row[1] && !subject.plural) {
                continue;
            }
            if (row[2] && g.isEmpty()) {
                continue;
            }
            String tpl = StringsManager.getVar(baseKey
                    + (row[0] ? "_p2" : "")
                    + (row[1] ? "_pl" : "")
                    + (row[2] ? "_" + g : ""));
            if (!tpl.isEmpty()) {
                return tpl;
            }
        }
        String[] vars = StringsManager.getVars(baseKey);
        if (vars.length > 0) {
            return vars[subject.gender < 0 || subject.gender >= vars.length ? vars.length - 1 : subject.gender];
        }
        return "";
    }

    /** Gender indexed message: the closest variant of the current locale. The
     * first argument governs the agreement:
     * <ul>
     *   <li>a boxed {@code Integer} is the legacy explicit gender - the
     *       call sites that have no formed subject keep passing it;</li>
     *   <li>a {@link Formed} subject supplies its {@link Features} (gender,
     *       number) and, as a {@link SecondPersonSubject}, the person - so
     *       {@code msg("Char_Hit", this, enemy)} needs no gender by hand;</li>
     *   <li>anything else renders the plain base.</li>
     * </ul>
     * The hero as the first argument picks the {@code base_p2...} variants -
     * languages conjugating by person store their second person verb there. */
    public static String msg(String baseKey, Object... args) {
        if (args.length > 0 && args[0] instanceof Integer) {
            int gender = (Integer) args[0];
            boolean secondPerson = args.length > 1 && args[1] instanceof SecondPersonSubject;
            return format(template(baseKey, gender, secondPerson), shift(args));
        }
        if (args.length > 0 && args[0] instanceof Formed) {
            Formed subject = (Formed) args[0];
            return format(template(baseKey, subject.features(), subject instanceof SecondPersonSubject), args);
        }
        return format(template(baseKey, Utils.NEUTER, false), args);
    }

    /** The arguments without their head: the legacy {@code (base, gender,
     * args...)} shape renders {@code (base, args...)} of the same call. */
    private static Object[] shift(Object[] args) {
        Object[] out = new Object[args.length - 1];
        System.arraycopy(args, 1, out, 0, out.length);
        return out;
    }

    /** The floating status label of a char: the closest variant of its gender
     * in the live locale - the Slavic participle has a feminine
     * (Char_StaParalysed_f over a feminine char), the plain label elsewhere. */
    @LuaInterface
    public static String statusLabel(String baseKey, int gender) {
        return msg(baseKey, gender);
    }

    /** Plural message: variant {@code baseKey_<category>} (other, one, few, many, zero, two). */
    public static String plural(String baseKey, long n, Object... args) {
        return format(pluralTemplate(baseKey, n), args);
    }

    /** The variant of a plural family for n: its category, else "other", else the bare key. Empty when none. */
    public static String pluralTemplate(String baseKey, long n) {
        String tpl = StringsManager.getVar(baseKey + "_" + CATS[pluralCategory(n)]);
        if (tpl.isEmpty()) {
            tpl = StringsManager.getVar(baseKey + "_other");
        }
        if (tpl.isEmpty()) {
            tpl = StringsManager.getVar(baseKey);
        }
        return tpl;
    }

    /** Role of each numbered slot of a template, "" for a bare slot; short when a slot is unused. */
    private static final Pattern SLOT = Pattern.compile("\\{(\\d+)(?::(#?[a-z_A-Z0-9]+))?\\}");

    public static String[] rolesOf(String tpl) {
        Map<Integer, String> roles = new TreeMap<>();
        Matcher m = SLOT.matcher(tpl);
        while (m.find()) {
            roles.put(Integer.parseInt(m.group(1)), m.group(2) == null ? "" : m.group(2));
        }
        int last = -1;
        for (int key : roles.keySet()) {
            last = key;
        }
        String[] out = new String[last + 1];
        Arrays.fill(out, "");
        for (Map.Entry<Integer, String> e : roles.entrySet()) {
            out[e.getKey()] = e.getValue();
        }
        return out;
    }

    // Lua entry points. luajava cannot coerce into a varargs method that has an
    // int overload beside it (Utils.format), and scripts pass entities that
    // should be able to name themselves in a role - so a fixed arity per width.

    @LuaInterface
    public static String lua0(String template) {
        return format(template);
    }

    @LuaInterface
    public static String lua1(String template, Object a) {
        return format(template, a);
    }

    @LuaInterface
    public static String lua2(String template, Object a, Object b) {
        return format(template, a, b);
    }

    @LuaInterface
    public static String lua3(String template, Object a, Object b, Object c) {
        return format(template, a, b, c);
    }

    @LuaInterface
    public static String lua4(String template, Object a, Object b, Object c, Object d) {
        return format(template, a, b, c, d);
    }

    // fixed arity wrappers of msg: the scripts route the gender variants of an
    // agreement-bearing sentence through them (Brute_Enraged over the brute)
    @LuaInterface
    public static String luaMsg1(String baseKey, int gender, Object a) {
        return msg(baseKey, gender, a);
    }

    @LuaInterface
    public static String luaMsg2(String baseKey, int gender, Object a, Object b) {
        return msg(baseKey, gender, a, b);
    }

    static String render(String tpl, Object[] args) {
        StringBuilder sb = new StringBuilder(tpl.length() + 32);
        int i = 0, n = tpl.length();
        while (i < n) {
            char c = tpl.charAt(i);
            if (c == '{') {
                int j = tpl.indexOf('}', i);
                if (j > i) {
                    String token = tpl.substring(i + 1, j);
                    String value = slot(token, args);
                    if (value != null) {
                        sb.append(value);
                        i = j + 1;
                        continue;
                    }
                }
            }
            sb.append(c);
            i++;
        }
        return sb.toString();
    }

    private static String slot(String token, Object[] args) {
        int colon = token.indexOf(':');
        String head = colon < 0 ? token : token.substring(0, colon);
        String role = colon < 0 ? null : token.substring(colon + 1);
        int idx;
        try {
            idx = Integer.parseInt(head);
        } catch (NumberFormatException e) {
            return null;
        }
        if (idx < 0 || idx >= args.length) {
            return null;
        }
        if (role != null && role.startsWith("#")) {
            return count(role.substring(1), args[idx]);
        }
        return inRole(args[idx], role);
    }

    /**
     * A count rendered by a plural family: {@code <family>_<category>} of the
     * active language, with the number as the only argument.  Integer only;
     * anything else is left as it is (the family is not consulted).
     */
    public static String count(String family, Object value) {
        long n;
        try {
            n = Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException e) {
            // lua numbers may arrive as "3.0": an integral value is still a count
            double d;
            try {
                d = Double.parseDouble(String.valueOf(value));
            } catch (NumberFormatException e2) {
                return String.valueOf(value);
            }
            if (d != Math.floor(d) || Double.isInfinite(d)) {
                return String.valueOf(value);
            }
            n = (long) d;
        }
        String tpl = pluralTemplate(family, n);
        return tpl.isEmpty() ? String.valueOf(value) : render(tpl, new Object[]{n});
    }

    /**
     * The value in a grammatical role; {@code null} role leaves it as is.
     * A value that is not a {@link Formed} entity is already-formed text:
     * it renders verbatim in every role, deterministically - it is never
     * inflected by guesswork (a caller who wants an inflected form passes
     * the entity and lets the stored form or the language rule produce it).
     */
    public static String inRole(Object value, String role) {
        if (value == null) {
            return "";
        }
        if (value instanceof Formed) {
            return ((Formed) value).nameForm(role);
        }
        return String.valueOf(value);
    }

    /**
     * Explicit form stored for an entity: {@code <Kind>_Name_<Role>}, empty when absent.
     * {@code obj} is the legacy {@code <Kind>_Name_Objective}, {@code pl} the
     * {@code <Kind>_Name_Plural} of the open roles.
     */
    public static String storedForm(String kind, String role) {
        String key = "obj".equals(role)
                ? kind + "_Name_Objective"
                : "pl".equals(role)
                ? kind + "_Name_Plural"
                : kind + "_Name_" + Character.toUpperCase(role.charAt(0)) + role.substring(1);
        if (!StringsManager.hasLocalString(key)) {
            return "";   // the English fallback, not a form this language stored
        }
        return StringsManager.getVar(key);
    }

    /**
     * The name of an entity kind in a grammatical role: a stored form wins
     * ({@code <Kind>_Name_<Role>}; obj is the legacy {@code <Kind>_Name_Objective}),
     * a stored form equal to the plain name counts as "not provided", and then
     * the regular rules of the current language apply.
     */
    public static String entityForm(String kind, String nom, String role) {
        return entityForm(kind, nom, role, Features.NEUTER_SINGULAR);
    }

    /** Same, for an entity whose {@link Features} are known: the rules that
     * need them (articles, pronouns - the open roles of model v2) read them
     * from here; the case rules do not. */
    public static String entityForm(String kind, String nom, String role, Features f) {
        if (role == null || role.isEmpty() || "nom".equals(role) || nom == null) {
            return nom == null ? "" : nom;
        }
        String stored = storedForm(kind, role);
        if (!stored.isEmpty() && !stored.equals(nom)) {
            return stored;
        }
        if (derivable(role)) {
            return derive(language(), role, nom, f);
        }
        return inflect(nom, role);
    }

    // ---- the open roles of model v2: derivations from the features ----

    /**
     * A determiner, pronominal or plural form of a name in a language that
     * derives it (see {@link #ruled}): the article or pronoun its features
     * select, prefixed to the nominative. Unknown gender and languages
     * without a derivation leave the name bare - the sweep reports the gap.
     */
    public static String derive(String lang, String role, String nom, Features f) {
        if (lang == null || nom == null || nom.isEmpty() || role == null) {
            return nom;
        }
        String base = lang.split("-")[0];
        // the gender is known: stated, or the language has a real neuter
        // (en it / de das / nl het / ru оно) - in the article-only languages
        // a neuter token means "unknown" and the name stays bare
        boolean known = f != null && (f.gender != Utils.NEUTER || neuterIsGender(base));
        switch (role) {
            case "indef":
                if (f != null && f.proper) {
                    return nom;   // proper names take no article
                }
                if (f != null && f.plural) {
                    return pluralIndef(base, f.gender) + nom;
                }
                return known ? indefArticle(base, f.gender, nom) + nom : nom;
            case "def":
                return known ? defArticle(base, f.gender, nom, f != null && f.plural) + nom : nom;
            case "pron":
                return derives(base, role) && known ? pronoun(base, f.gender) : nom;
            case "poss":
                return derives(base, role) && known ? possessive(base, f.gender) : nom;
            case "refl":
                return derives(base, role) && known ? reflexive(base, f.gender) : nom;
            case "pl":
                return f != null && f.plural ? nom : pluralEn(base, nom);
            default:
                return nom;
        }
    }

    /** Languages where the neuter token is a real gender (not "unknown"). */
    private static boolean neuterIsGender(String base) {
        return base.equals("en") || base.equals("de") || base.equals("nl") || base.equals("ru");
    }

    /** The indefinite article of a language for a noun of this gender
     * (lowercase, trailing space; the "a/an" of en from the initial vowel). */
    private static String indefArticle(String base, int gender, String nom) {
        switch (base) {
            case "en":
                return "aeiou".indexOf(Character.toLowerCase(nom.charAt(0))) >= 0 ? "an " : "a ";
            case "fr":
                return gender == Utils.FEMININE ? "une " : "un ";
            case "it":
                if (gender == Utils.FEMININE) {
                    return "aeiouàèéìòù".indexOf(Character.toLowerCase(nom.charAt(0))) >= 0 ? "un'" : "una ";
                }
                return unoTrigger(nom) ? "uno " : "un ";
            case "es":
                return gender == Utils.FEMININE ? "una " : "un ";
            case "pt":
                return gender == Utils.FEMININE ? "uma " : "um ";
            case "nl":
                return "een ";
            case "de":
                return gender == Utils.FEMININE ? "eine " : "ein ";
            default:
                return "";
        }
    }

    /** The indefinite plural article (fr des, it dei/delle, es unos, pt uns);
     * en, de and nl take the bare plural. */
    private static String pluralIndef(String base, int gender) {
        switch (base) {
            case "fr":
                return "des ";
            case "it":
                return gender == Utils.FEMININE ? "delle " : "dei ";
            case "es":
                return gender == Utils.FEMININE ? "unas " : "unos ";
            case "pt":
                return gender == Utils.FEMININE ? "umas " : "uns ";
            default:
                return "";
        }
    }

    /** Italian un/uno and il/lo share the trigger clusters: uno/lo before
     * s+consonant, z, gn, ps, x, y. */
    private static boolean unoTrigger(String nom) {
        return nom.toLowerCase(Locale.ROOT).matches("^(s[^aeiouàèéìòù]|z|gn|ps|x|y).*");
    }

    /** The definite article (nominative, lowercase, trailing space); de in
     * the nominative grid, nl het-words over the neuter token, it lo before
     * the uno trigger clusters. */
    private static String defArticle(String base, int gender, String nom, boolean plural) {
        boolean fem = gender == Utils.FEMININE;
        switch (base) {
            case "en":
                return "the ";
            case "fr":
                return plural ? "les " : fem ? "la " : "le ";
            case "it":
                if (plural) {
                    return fem ? "le " : unoTrigger(nom) ? "gli " : "i ";
                }
                if (fem) {
                    return "la ";
                }
                return unoTrigger(nom) ? "lo " : "il ";
            case "es":
                return plural ? (fem ? "las " : "los ") : fem ? "la " : "el ";
            case "pt":
                return plural ? (fem ? "as " : "os ") : fem ? "a " : "o ";
            case "nl":
                return gender == Utils.NEUTER ? "het " : "de ";
            case "de":
                return plural || fem ? "die " : gender == Utils.NEUTER ? "das " : "der ";
            default:
                return "";
        }
    }

    /** The pronoun standing for a being of this gender. */
    private static String pronoun(String base, int gender) {
        switch (base) {
            case "en":
                switch (gender) {
                    case Utils.MASCULINE: return "he";
                    case Utils.FEMININE: return "she";
                    default: return "it";
                }
            case "ru":
                switch (gender) {
                    case Utils.MASCULINE: return "он";
                    case Utils.FEMININE: return "она";
                    default: return "оно";
                }
            default:
                return "";
        }
    }

    /** The possessive determiner of a being of this gender. */
    private static String possessive(String base, int gender) {
        switch (base) {
            case "en":
                switch (gender) {
                    case Utils.MASCULINE: return "his";
                    case Utils.FEMININE: return "her";
                    default: return "its";
                }
            case "ru":
                switch (gender) {
                    case Utils.FEMININE: return "её";
                    default: return "его";
                }
            default:
                return "";
        }
    }

    /** The reflexive of a being of this gender. */
    private static String reflexive(String base, int gender) {
        switch (base) {
            case "en":
                switch (gender) {
                    case Utils.MASCULINE: return "himself";
                    case Utils.FEMININE: return "herself";
                    default: return "itself";
                }
            case "ru":
                return "себя";
            default:
                return "";
        }
    }

    /** The regular English plural of a name: -ies after a consonant+y,
     * -es after a sibilant, -s otherwise. */
    private static String pluralEn(String base, String nom) {
        if (!base.equals("en")) {
            return nom;
        }
        String low = nom.toLowerCase(Locale.ROOT);
        if (low.isEmpty()) {
            return nom;
        }
        char last = low.charAt(low.length() - 1);
        if (last == 'y' && low.length() > 1 && "aeiou".indexOf(low.charAt(low.length() - 2)) < 0) {
            return nom.substring(0, nom.length() - 1) + "ies";
        }
        if ("sxz".indexOf(last) >= 0 || low.endsWith("ch") || low.endsWith("sh")) {
            return nom + "es";
        }
        return nom + "s";
    }

    /**
     * Regular rules of the active language for a name that has no stored form.
     * Languages without rules return the name unchanged.
     */
    public static String inflect(String name, String role) {
        return inflect(language(), name, role);
    }

    /** Same, for an explicit language code (resource folder style). */
    public static String inflect(String lang, String name, String role) {
        if (name == null || name.isEmpty() || role == null) {
            return name;
        }
        switch (lang == null ? "en" : lang.toLowerCase(Locale.ROOT)) {
            case "tr":
                return tr(name, role);
            case "hu":
                return hu(name, role);
            case "ko":
                return ko(name, role);
            default:
                return name;
        }
    }

    /** Inflects the last word of a phrase, keeps trailing punctuation glued to it. */
    private static String lastWord(String phrase, Suffix rule) {
        int end = phrase.length();
        while (end > 0 && !Character.isLetter(phrase.charAt(end - 1))) {
            end--;
        }
        int start = end;
        while (start > 0 && Character.isLetter(phrase.charAt(start - 1))) {
            start--;
        }
        String word = phrase.substring(start, end);
        if (word.isEmpty()) {
            return phrase;
        }
        return phrase.substring(0, start) + rule.apply(word) + phrase.substring(end);
    }

    private interface Suffix {
        String apply(String word);
    }

    // ---- Turkish: vowel harmony + final consonant softening ----

    private static String tr(String name, String role) {
        String suffix;
        switch (role) {
            case "obj": suffix = ""; break;       // accusative (last vowel + optional buffer y)
            case "dat": suffix = "a"; break;       // dative
            case "abl": suffix = "dan"; break;     // ablative
            case "gen": suffix = "n"; break;       // genitive (last vowel + n)
            case "loc": suffix = "da"; break;      // locative
            default: return name;
        }
        return lastWord(name, word -> trWord(word, suffix));
    }

    private static String trWord(String word, String suffix) {
        String w = lowercaseTr(word);
        int vowel = -1;
        char last = w.charAt(w.length() - 1);
        for (int i = w.length() - 1; i >= 0; i--) {
            if ("aeıioöuü".indexOf(w.charAt(i)) >= 0) {
                vowel = i;
                break;
            }
        }
        if (vowel < 0) {
            return word;   // not a Turkish word - leave it
        }
        char v = w.charAt(vowel);
        boolean front = "eiöü".indexOf(v) >= 0;
        boolean rounded = "ouöü".indexOf(v) >= 0;
        boolean vowelEnd = "aeıioöuü".indexOf(last) >= 0;

        String out;
        if (suffix.equals("dan")) {
            // ablative: buffer consonant mirrors the voicing of the last sound
            boolean voiceless = "fstkçşhp".indexOf(last) >= 0;
            String onset = vowelEnd ? "d" : (voiceless ? "t" : "d");
            out = word + onset + (front ? "en" : "an");
        } else if (suffix.equals("da")) {
            boolean voiceless = "fstkçşhp".indexOf(last) >= 0;
            String onset = vowelEnd ? "d" : (voiceless ? "t" : "d");
            out = word + onset + (front ? "e" : "a");
        } else if (suffix.equals("a")) {
            out = trSoften(word, w, vowelEnd) + (front ? "e" : "a");
        } else {
            // the suffix starts with a vowel chosen by the last vowel of the word;
            // "" for the accusative, "n" for the genitive
            String s = (!front && !rounded ? "ı" : front && !rounded ? "i" : !front ? "u" : "ü") + suffix;
            // a vowel ending takes a buffer before it: y for the accusative (arabayı),
            // n for the genitive (arabanın)
            String base = trSoften(word, w, vowelEnd) + (vowelEnd ? (suffix.isEmpty() ? "y" : "n") : "");
            out = base + s;
        }
        return keepCase(word, out);
    }

    private static String trSoften(String word, String lower, boolean vowelEnd) {
        if (vowelEnd) {
            return word;
        }
        char last = lower.charAt(lower.length() - 1);
        char soft;
        switch (last) {
            case 'p': soft = 'b'; break;
            case 'ç': soft = 'c'; break;
            case 't': soft = 'd'; break;
            case 'k': soft = 'ğ'; break;
            default: return word;
        }
        return word.substring(0, word.length() - 1) + soft;
    }

    private static String lowercaseTr(String s) {
        return s.replace('I', 'ı').replace('İ', 'i').toLowerCase(Locale.ROOT);
    }

    // ---- Hungarian: accusative / dative / ablative / genitive suffixes ----

    private static String hu(String name, String role) {
        String suffix;
        switch (role) {
            case "obj": suffix = "t"; break;
            case "dat": suffix = "nak"; break;
            case "abl": suffix = "tol"; break;
            default: return name;
        }
        return lastWord(name, word -> huWord(word, suffix));
    }

    private static String huWord(String word, String suffix) {
        String w = word.toLowerCase(Locale.ROOT);
        String vowels = "aeiouáéíóöőúüű";
        int vowel = -1;
        for (int i = w.length() - 1; i >= 0; i--) {
            if (vowels.indexOf(w.charAt(i)) >= 0) {
                vowel = i;
                break;
            }
        }
        if (vowel < 0) {
            return word;
        }
        boolean front = "eéiíöőüű".indexOf(w.charAt(vowel)) >= 0;
        String out;
        if (suffix.equals("t")) {
            char finalCh = w.charAt(w.length() - 1);
            if (finalCh == 'a') {
                out = word.substring(0, word.length() - 1) + "át";   // low a lengthens
            } else if (finalCh == 'e' || finalCh == 'é') {
                out = word.substring(0, word.length() - 1) + "ét";
            } else if (vowels.indexOf(finalCh) >= 0) {
                out = word + "t";
            } else if (finalCh == 'y') {
                out = word + "t";   // a final y only closes a digraph (ly, ny, ty)
            } else {
                // linking vowel agrees with the last vowel of the word
                char v = w.charAt(vowel);
                // unrounded vowels take a linking vowel, rounded ones take the suffix directly
                out = "öőuúüű".indexOf(v) >= 0 ? word + "t"
                        : word + ("aáoó".indexOf(v) >= 0 ? "o" : "e") + "t";
            }
        } else if (suffix.equals("nak")) {
            out = word + (front ? "nek" : "nak");
        } else {
            out = word + (front ? "től" : "tól");
        }
        return keepCase(word, out);
    }

    // ---- Korean: particles chosen by the final syllable ----

    private static String ko(String name, String role) {
        int end = name.length();
        while (end > 0 && !Character.isLetter(name.charAt(end - 1))) {
            end--;
        }
        if (end == 0) {
            return name;
        }
        char last = name.charAt(end - 1);
        Boolean batchim = null;
        if (last >= 0xAC00 && last <= 0xD7A3) {
            batchim = (last - 0xAC00) % 28 != 0;
        }
        String particle;
        switch (role) {
            case "subj":
                particle = batchim == null ? "이/가" : batchim ? "이" : "가";
                break;
            case "topic":
                particle = batchim == null ? "은/는" : batchim ? "은" : "는";
                break;
            case "obj":
                particle = batchim == null ? "을/를" : batchim ? "을" : "를";
                break;
            case "dat":
                particle = "에게";
                break;
            default:
                return name;
        }
        // the particle is glued to the word, the templates carry the space after it
        return name.substring(0, end) + particle + name.substring(end);
    }

    // ---- helpers ----

    private static String keepCase(String original, String modified) {
        if (!modified.isEmpty() && Character.isUpperCase(original.charAt(0))) {
            return Character.toUpperCase(modified.charAt(0)) + modified.substring(1);
        }
        return modified;
    }
}
