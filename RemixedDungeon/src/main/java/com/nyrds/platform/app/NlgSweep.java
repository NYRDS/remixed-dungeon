package com.nyrds.platform.app;

import com.nyrds.platform.util.StringsManager;
import com.nyrds.pixeldungeon.items.common.ItemFactory;
import com.nyrds.pixeldungeon.mobs.common.MobFactory;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.utils.Nlg;
import com.watabou.pixeldungeon.utils.Utils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import fi.iki.elonen.NanoHTTPD;

/**
 * /debug/nlg_sweep?kinds=Rat,Gnoll,...  - renders every converted message of
 * the active language with every named entity kind and reports what is wrong:
 * <ul>
 *   <li>leftover_slot - a slot or a printf specifier survived the rendering</li>
 *   <li>uninflected - a role was asked for that neither a stored form nor a
 *       regular rule of this language provides (the nominative was used)</li>
 *   <li>glued_slot - a slot value runs straight into the next word of the
 *       template without a space</li>
 *   <li>no_gender - the kind has no gender, the message picked a default</li>
 * </ul>
 * The kinds are read by the harness from the strings (there is no runtime
 * enumeration of string keys) and posted here; the sweep then runs in the
 * LIVE locale, so the harness switches languages first.  A sample of the
 * kinds (the first ones the factories can build) renders through the
 * production {@code Char.nameForm} / {@code Item.nameForm} instead of the
 * sweep's own entityForm path, so glued or missing whitespace around slots
 * is caught where it is produced.
 */
public final class NlgSweep {

    private NlgSweep() {}

    private static final String[] ENCHANT_KINDS =
            {"Death", "Fire", "Horror", "Instability", "Leech", "Luck", "Paralysis", "Piercing", "Poison", "Slow", "Swing"};

    // message key, then who plays each slot (0 = the swept kind, 1 = the hero, 2 = an item);
    // the grammatical role of every slot is read from the template itself.
    // A hero-first row renders the _p2 variant: the hero is the subject, the
    // kind stands in the object role (indef where the language stores it)
    private static final String[][] MESSAGES = {
            {"Char_Hit", "0", "1"},            {"Char_Hit", "1", "0"},
            {"Char_Defeat", "0", "1"},
            {"Char_Defeat", "1", "0"},
            {"Char_Kill", "0"},
            {"Char_Stole", "0", "2", "1"},   // thief -> you
            {"Char_Stole", "1", "2", "0"},   // you -> kind
            {"Mob_Attacking", "0"},
            {"WandOfTeleportation_Info1", "1", "0"},
            {"ScrollOfTeleportation_NoTeleport2", "0"},
            {"ScrollOfTeleportation_Teleport2", "0"},
            // bd qhje: the messages the java and lua call sites render with an
            // entity in a slot. "0" = the swept kind, "1" = the hero, "2" = the
            // item; a verbatim-string slot (the defense verb, the price) takes
            // the hero as a stand-in - the sweep only checks the rendering.
            {"Char_YouMissed", "0", "1"},
            {"Char_SmbMissed", "0", "1", "1"},
            {"Eye_Kill", "0"},
            {"CharInfo_Level", "1", "0"},
            {"Char_OutParalysis", "1"},
            {"Monk_Disarm", "0", "2"},
            {"Burning_Burns", "0"},
            {"Frost_Shatter", "0"},
            {"Mob_PetDied", "0"},
            {"Mob_Cannot_Be_Pet", "0"},
            {"Mob_ReadyForOrder", "0"},
            {"Mob_ItemUse", "0", "2"},
            {"Stylus_Inscribed", "2", "2"},
            {"ChaosCrystal_ScrollFused", "2"},
            {"ShortSword_Reforged", "2"},
            {"WandOfMagicMissile_Desinchanted", "2"},
            {"WndTradeItem_Sale", "2", "3"},
            {"WndTradeItem_Bought", "2", "3"},
            {"WndTradeItem_Sold", "2", "3"},
            {"PetInventory_GaveItem", "2", "0"},
            {"PetInventory_TookItem", "2", "0"},
            {"Belongings_CantWearBoth", "2", "2"},
            {"Using_Failed_Because_Magic", "2"},
            {"Item_PackFull", "2"},
            {"Ring_Info2", "2"},
            {"Ring_Info3a", "1", "2", "1"},
            {"Ring_Info4", "1", "2"},
            {"Accuracy_Decreased", "2"},
            {"AttackDelay_Increased", "2"},
            {"Armor_EquipCursed", "2"},
            {"KindOfWeapon_EquipCursed", "2"},
            {"EquipableItem_Unequip", "2"},
            {"Weapon_Identify", "2", "1"},
            {"Armor_Identify", "2", "1"},
            {"ResultDescriptions_Mob", "0", "1"},
            {"ResultDescriptions_Boss", "0", "1"},
            {"ResultDescriptions_Glyph", "0", "1"},
            {"ResultDescriptions_Wand", "2", "1"},
            {"ResultDescriptions_Trap", "0", "1"},
            {"Potion_ItemFliesAway", "2"},
            {"Potion_RuneDissaperaed", "2"},
            {"ScrollOfLullaby_Info2", "0"},
            {"ScrollOfTerror_Info2", "0"},
            {"Blacksmith_LooksBetter", "2"},
            {"ArmorKit_Upgraded", "2"},
            {"ScrollOfUpgrade_LooksBetter", "2"},
            {"ScrollOfWeaponUpgrade_LooksBetter", "2"},
            {"Statue_Desc", "2"},
            {"ArmoredStatue_Desc", "2"},
            {"GoldenStatue_Desc", "2"},
            {"SpellBook_Info_Identified", "1", "1"},
            {"Bookshelf_Found", "2"},
            {"Carcass_Necromancy", "0"},
            {"Accuracy_DecreasedDoctor", "2"},
            {"Brute_Enraged", "0"},
            {"Ooze_Death", "0"},
            {"Weightstone_Fast", "2"},
            {"Weightstone_Accurate", "2"},
            {"Weightstone_WndChoice", "2"},
            {"WndItemAlchemy_Title", "2"},
            {"WndInfoItem_Inside", "2"},
            {"Spells_SummonLimitReached", "1", "1"},
            {"CurseItem_Cursed", "2"},
            {"WndPetSelect_PetLabel", "0", "1", "1"},
            // bd aksl/j65i: the buff, ring-known and glyph-compound lines the
            // call sites render with an entity (or the compound over the
            // carrier word) - the templates are slot templates now
            {"DeferedDamage_Killed_Txt", "0"},
            {"EncumbranceBuff_CharAct_1", "2"},
            {"EncumbranceBuff_CharAct_5", "2"},
            {"EncumbranceBuff_Info", "2"},
            {"Ring_BuffKnown", "2"},
            // bd bd9t: the AI status lines - the mob hunts / flees from /
            // fears another kind (both slots are kinds; a bare first slot is
            // fine in every locale, the second is a role)
            {"Mob_StaSleepingStatus", "0"},
            {"Mob_StaWanderingStatus", "0"},
            {"Mob_StaHuntingStatus", "0"},
            {"Mob_StaFleeingStatus", "0"},
            {"Mob_StaTerrorStatus", "0"},
            {"Mob_StaPassiveStatus", "0"},
            {"Mob_StaGuardStatus", "0"},
            {"Mob_StaHeroPartyStatus", "0"},
            {"Mob_StaAmokStatus", "0"},
            {"Mob_StaControlledStatus", "0"},
            {"Mob_StaHuntingStatus2", "0", "0"},
            {"Mob_StaFleeingStatus2", "0", "0"},
            {"Mob_StaTerrorStatus2", "0", "0"},
    };
    // sentences with a count slot, rendered for a spread of numbers
    private static final String[] COUNT_KEYS = {
            "MeleeWeapon_Info2a", "MeleeWeapon_Info2b", "MissileWeapon_Info1", "Wand_Damage",
            "Armor_Info4", "ShieldStrTemplate", "Combo_Combo", "WndMovieTheatre_Instruction_2",
    };
    private static final long[] COUNTS = {0, 1, 2, 3, 5, 11, 21, 22, 25, 100, 101};
    private static final String[] STATUS_KEYS = {
            "Char_StaCrippled", "Char_StaDizzy", "Char_StaFrightened", "Char_StaInvisible",
            "Char_StaParalysed", "Char_StaPoisoned", "Char_StaRooted", "Char_StaSlowed", "Char_StaStunned",
    };
    private static final int SAMPLE_KINDS = 8;

    private static final class Named implements Nlg.Formed {
        final String kind, nom;
        final int gender;
        final Nlg.Formed real;   // the production entity behind a sampled kind

        Named(String kind) {
            this(kind, null);
        }

        /** Wraps a real Char / Item: nameForm goes through the production
         * implementation, not {@link Nlg#entityForm}. */
        Named(String kind, Nlg.Formed real) {
            this.kind = kind;
            this.nom = StringsManager.getVar(kind + "_Name");
            this.gender = real instanceof Char
                    ? ((Char) real).getGender()
                    : Utils.genderFromString(StringsManager.getVar(kind + "_Gender"));
            this.real = real;
        }

        Named(String nom, int gender) {
            this.kind = "";
            this.nom = nom;
            this.gender = gender;
            this.real = null;
        }

        @Override
        public String nameForm(String role) {
            if (real != null) {
                return real.nameForm(role);
            }
            return Nlg.entityForm(kind, nom, role, new Nlg.Features(gender, false, false));
        }

        /** The production entity resolved the role itself (a stored form, a
         * class def "name_role" or a language rule): no uninflected finding. */
        boolean provides(String role) {
            return real != null && !nameForm(role).equals(nameForm(null));
        }
    }

    private static String param(NanoHTTPD.IHTTPSession session, String name) {
        String query = session.getQueryParameterString();
        if (query == null) {
            return "";
        }
        for (String p : query.split("&")) {
            if (p.startsWith(name + "=")) {
                try {
                    return URLDecoder.decode(p.substring(name.length() + 1), "UTF-8");
                } catch (Exception e) {
                    return "";
                }
            }
        }
        return "";
    }

    public static NanoHTTPD.Response handle(NanoHTTPD.IHTTPSession session) {
        JSONObject report = new JSONObject();
        JSONArray failures = new JSONArray();
        JSONArray samples = new JSONArray();
        int checked = 0;
        try {
            String lang = Nlg.language();
            report.put("lang", lang);

            List<Named> kinds = new ArrayList<>();
            int realMobs = 0, realItems = 0;
            for (String kind : param(session, "kinds").split(",")) {
                kind = kind.trim();
                if (kind.isEmpty() || StringsManager.getVar(kind + "_Name").isEmpty()) {
                    continue;
                }
                // a sample of kinds renders through the production Formed
                // implementations (Char.nameForm, Item.nameForm) instead of
                // the sweep's own entityForm path
                Nlg.Formed real = null;
                if (realMobs < SAMPLE_KINDS) {
                    Mob mob = MobFactory.tryByName(kind);
                    if (mob != null) {
                        real = mob;
                        realMobs++;
                    }
                }
                if (real == null && realItems < SAMPLE_KINDS) {
                    Item item = ItemFactory.tryByName(kind);
                    if (item != null) {
                        real = item;
                        realItems++;
                    }
                }
                kinds.add(new Named(kind, real));
            }
            // a kind without a <Kind>_Gender string reports neuter: the Slavic
            // verb is then wrong over every being of it (Hero is exempt - its
            // gender is a property of the hero class definition). Only the
            // languages that read a gender carry the token at all
            // (Nlg.usesGender) - elsewhere there is nothing to find
            for (Named kind : Nlg.usesGender(lang) ? kinds : Collections.<Named>emptyList()) {
                if (!"Hero".equals(kind.kind) && StringsManager.getVar(kind.kind + "_Gender").isEmpty()) {
                    issue(failures, lang, "", kind.kind, "no_gender",
                            Nlg.storesForms(lang) ? "hard" : "soft");
                }
            }
            Named hero = new Named("Hero");
            // a real item kind: items carry a stored objective only when it differs from the name
            Item realItem = ItemFactory.tryByName("ShortSword");
            Named item = realItem != null ? new Named("ShortSword", realItem) : new Named("ShortSword");
            if (item.nom.isEmpty()) {
                item = new Named("x", Utils.MASCULINE);
            }
            // the price stand-in of the trade windows: a number, as the live
            // callers pass - a hero-name stand-in tripped glued_slot over the
            // "{1}g" currency suffix on every kind (the 2026-12-23 baseline)
            Named price = new Named("30", Utils.NEUTER);
            Named[] genders = {
                    new Named("x", Utils.NEUTER), new Named("x", Utils.MASCULINE), new Named("x", Utils.FEMININE)};

            for (String[] message : MESSAGES) {
                // gender variants for the *_0/_1/_2 arrays, a single pass for plain keys
                boolean indexed = message[0].startsWith("Char_");
                boolean heroFirst = message[1].equals("1");
                for (int gender = 0; gender < (indexed ? 3 : 1); gender++) {
                    if (heroFirst && gender == 0) {
                        continue;   // no neuter hero: the masculine and feminine ones render
                    }
                    String tpl;
                    if (heroFirst) {
                        tpl = Nlg.template(message[0], gender, true);
                    } else {
                        tpl = indexed ? template(message[0], gender) : StringsManager.getVar(message[0]);
                    }
                    if (tpl.isEmpty()) {
                        issue(failures, lang, message[0] + "_" + gender, "", "no_template", "hard");
                        continue;
                    }
                    String[] roles = Nlg.rolesOf(tpl);   // the roles come from the template itself
                    for (Named kind : kinds) {
                        Named[] who = {kind, hero, item, price};
                        Named attacker = heroFirst ? hero : (gender == kind.gender ? kind : genders[gender]);
                        int argc = message.length - 1;
                        Named[] args = new Named[argc];
                        for (int i = 0; i < argc; i++) {
                            args[i] = who[Integer.parseInt(message[1 + i])];
                            String role = i < roles.length ? roles[i] : "";
                            if (role.isEmpty() && !message[1 + i].equals("3")) {
                                args[i] = attacker;   // a bare slot is the acting side
                            }
                        }
                        String text = Nlg.format(tpl, (Object[]) args);
                        checked++;
                        if (text.indexOf('{') >= 0 || text.indexOf('%') >= 0) {
                            issue(failures, lang, message[0], kind.kind, "leftover_slot", "hard");
                        }
                        if (gluedSlot(tpl, args)) {
                            issue(failures, lang, message[0], kind.kind, "glued_slot", "hard");
                        }
                        for (int i = 0; i < argc; i++) {
                            String role = i < roles.length ? roles[i] : "";
                            if (role.isEmpty()) {
                                continue;
                            }
                            boolean stored = !Nlg.storedForm(args[i].kind, role).isEmpty()
                                    || args[i].provides(role);
                            if (!stored && !Nlg.ruled(lang, role)) {
                                // obj of a stored-form language is checked statically by
                                // nlg_forms.py --check: an accusative equal to the
                                // nominative is legitimately unstored there, so the
                                // runtime has nothing to add
                                boolean runtimeChecked = "obj".equals(role) && Nlg.storesForms(lang);
                                if (!runtimeChecked) {
                                    issue(failures, lang, message[0], args[i].kind + ":" + role, "uninflected",
                                            Nlg.storesForms(lang) ? "hard" : "soft");
                                }
                            }
                        }
                        if (kinds.indexOf(kind) < SAMPLE_KINDS && message[0].equals("Char_Hit")
                                && (heroFirst || (!indexed || gender == kind.gender))) {
                            samples.put(text);
                        }
                    }
                }
            }
            // the floating status labels: the Slavic participle has a
            // feminine over a feminine char (uk Rooted is a verb phrase and
            // stays gender-free)
            for (String key : STATUS_KEYS) {
                String masc = Nlg.msg(key, Utils.MASCULINE);
                if (masc.isEmpty()) {
                    issue(failures, lang, key, "", "no_template", "hard");
                    continue;
                }
                checked++;
                String fem = Nlg.msg(key, Utils.FEMININE);
                boolean genderFree = lang.startsWith("uk") && key.equals("Char_StaRooted");
                if (Nlg.storesForms(lang) && !genderFree && fem.equals(masc)) {
                    issue(failures, lang, key, "", "no_gender", "hard");
                }
            }
            // model v2 E: the agreement matrix - every suffix variant the live
            // locale actually declares, rendered over a sample of kinds with a
            // subject whose features pick it (a locale declares a dimension by
            // carrying any variant of it; ru/uk/pl declare gender, ar/he/fr/...
            // declare person, nobody declares _pl yet - the report grows the
            // day the data lands)
            JSONArray agreement = new JSONArray();
            for (String[] message : MESSAGES) {
                String base = message[0];
                List<Nlg.AgreementVariant> variants = Nlg.declaredVariants(base);
                JSONArray rows = new JSONArray();
                for (Nlg.AgreementVariant v : variants) {
                    if (v.suffix().isEmpty()) {
                        continue;   // the bare base is what the loop above renders
                    }
                    String tpl = StringsManager.getVar(base + v.suffix());
                    // the subject whose features pick this variant: the hero
                    // for a second-person verb, a gendered stand-in otherwise
                    Named subject = v.secondPerson()
                            ? (v.gendered ? new Named("you", v.gender) : hero)
                            : new Named("x", v.gendered ? v.gender : Utils.NEUTER);
                    if (!v.plural && !v.secondPerson() && !v.gendered) {
                        continue;   // no distinctive subject: the base already covers it
                    }
                    if (v.plural) {
                        subject = new Named("you", v.gendered ? v.gender : Utils.MASCULINE);
                    }
                    boolean rendered = false;
                    for (int k = 0; k < kinds.size() && k < SAMPLE_KINDS; k++) {
                        Named kind = kinds.get(k);
                        Named[] who = {subject, hero, item, price};
                        String[] roles = Nlg.rolesOf(tpl);
                        Named[] args = new Named[message.length - 1];
                        for (int i = 0; i < args.length; i++) {
                            args[i] = who[Integer.parseInt(message[1 + i])];
                            String role = i < roles.length ? roles[i] : "";
                            if (role.isEmpty()) {
                                args[i] = subject;   // a bare slot is the acting side
                            }
                        }
                        String text = Nlg.format(tpl, (Object[]) args);
                        rendered = true;
                        checked++;
                        if (text.indexOf('{') >= 0 || text.indexOf('%') >= 0) {
                            issue(failures, lang, base + v.suffix(), "", "leftover_slot", "hard");
                        }
                        if (gluedSlot(tpl, args)) {
                            issue(failures, lang, base + v.suffix(), "", "glued_slot", "hard");
                        }
                    }
                    if (rendered) {
                        rows.put(v.suffix());
                    }
                }
                if (rows.length() > 0) {
                    agreement.put(base + ": " + rows.join(","));
                }
            }
            report.put("agreement", agreement);

            // the enchantment (weapon glyph) names: <Kind>_Name agrees with
            // the weapon's gender through the same closest-first lookup -
            // every kind over the three genders; a leftover slot or an empty
            // name is hard. A locale without the base falls back to the en
            // text invisibly: nlg_migrate_templates.py --check reports that
            JSONArray enchantNames = new JSONArray();
            for (String kind : ENCHANT_KINDS) {
                for (int gender : new int[]{Utils.NEUTER, Utils.MASCULINE, Utils.FEMININE}) {
                    String text = Nlg.msg(kind + "_Name", gender, "W");
                    checked++;
                    if (text.isEmpty() || text.indexOf('{') >= 0 || text.indexOf('%') >= 0) {
                        issue(failures, lang, kind + "_Name", "", "leftover_slot", "hard");
                    }
                }
                enchantNames.put(kind + ": " + Nlg.msg(kind + "_Name", Utils.MASCULINE, "W"));
            }
            report.put("enchantNames", enchantNames);

            // model v2 E: the open roles - probe every kind through each role
            // the live language derives (articles from the gender, pronouns,
            // the plural). A derived form differs from the nominative; a
            // language that promises a role (a rule) but stays bare over a
            // kind of unknown gender is a soft finding - the gap the gender
            // data (bd un1x) closes
            JSONArray roleProbes = new JSONArray();
            int uninflectedRoles = 0;
            String[] OPEN_ROLES = {"indef", "def", "pron", "poss", "refl", "pl"};
            for (String role : OPEN_ROLES) {
                int missing = 0;
                if (Nlg.ruled(lang, role)) {
                    for (Named kind : kinds) {
                        String nom = kind.nameForm(null);
                        if (kind.nameForm(role).equals(nom)) {
                            missing++;
                        }
                    }
                }
                if (missing > 0) {
                    roleProbes.put(role + " x" + missing);
                    uninflectedRoles += missing;
                }
            }
            report.put("roleProbes", roleProbes);
            report.put("roleProbed", kinds.size() * OPEN_ROLES.length);
            if (uninflectedRoles > 0) {
                issue(failures, lang, "open_roles", "", "uninflected_role", "soft");
            }

            // counts: every count slot of the language must render to a non-empty text
            JSONArray countSamples = new JSONArray();
            int countRendered = 0;
            for (String key : COUNT_KEYS) {
                String tpl = StringsManager.getVar(key);
                if (tpl.indexOf("#") < 0) {
                    continue;
                }
                String one = null, many = null;
                for (long n : COUNTS) {
                    String text = Nlg.format(tpl, n, n, n, n);
                    countRendered++;
                    if (text.isEmpty() || text.indexOf('{') >= 0 || text.indexOf('%') >= 0
                            || text.indexOf("#") >= 0) {
                        issue(failures, lang, key, String.valueOf(n), "leftover_slot", "hard");
                    }
                    if (n == 1) {
                        one = text;
                    } else if (n == 5) {
                        many = text;
                    }
                }
                countSamples.put(key + " | 1: " + one + " | 5: " + many);
            }
            report.put("countRendered", countRendered);
            report.put("countSamples", countSamples);
            report.put("kinds", kinds.size());
            report.put("checked", checked);
            report.put("failures", failures);
            report.put("samples", samples);
            report.put("hard", count(failures, "hard"));
            report.put("soft", count(failures, "soft"));
        } catch (Exception e) {
            // a literal error body: android's org.json declares the checked
            // JSONException on every put/toString, so no JSONObject may be
            // built outside the guarded region
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                "{\"error\":\"sweep failed: " + String.valueOf(e).replace('"', '\'') + "\"}");
        }
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                report.toString());
    }

    private static String template(String baseKey, int gender) {
        return Nlg.template(baseKey, gender, false);
    }

    /**
     * A slot whose rendered value ends in a letter and is followed by a letter
     * of the template ("{0:obj}za" -> "szczuraza"). Skipped for the scripts
     * that glue their particles to the word - and for Greek, whose articles
     * (Ο {0} πέταξε) glue to the name by design.
     */
    private static boolean gluedSlot(String tpl, Named[] args) {
        String base = Nlg.language().split("-")[0];
        if ("ja".equals(base) || "zh".equals(base) || "ko".equals(base) || "el".equals(base)) {
            return false;
        }
        int from = 0;
        while (true) {
            int open = tpl.indexOf('{', from);
            if (open < 0) {
                return false;
            }
            int close = tpl.indexOf('}', open);
            if (close < 0) {
                return false;
            }
            from = close + 1;
            String token = tpl.substring(open + 1, close);
            int colon = token.indexOf(':');
            int idx;
            try {
                idx = Integer.parseInt(colon < 0 ? token : token.substring(0, colon));
            } catch (NumberFormatException e) {
                continue;
            }
            if (idx >= args.length || from >= tpl.length()) {
                continue;
            }
            String role = colon < 0 ? null : token.substring(colon + 1);
            String value = role != null && role.startsWith("#") ? "1" : args[idx].nameForm(role);
            if (!value.isEmpty() && Character.isLetter(value.charAt(value.length() - 1))
                    && Character.isLetter(tpl.charAt(from))) {
                return true;
            }
        }
    }

    private static void issue(JSONArray into, String lang, String message, String kind, String what, String severity) {
        // android's org.json throws the checked JSONException on every put -
        // a report row is diagnostic, never worth failing the sweep over
        try {
            into.put(new JSONObject().put("lang", lang).put("message", message).put("kind", kind)
                    .put("what", what).put("severity", severity));
        } catch (Exception ignored) {
        }
    }

    private static int count(JSONArray failures, String severity) {
        int n = 0;
        for (int i = 0; i < failures.length(); i++) {
            if (severity.equals(failures.optJSONObject(i).optString("severity"))) {
                n++;
            }
        }
        return n;
    }
}
