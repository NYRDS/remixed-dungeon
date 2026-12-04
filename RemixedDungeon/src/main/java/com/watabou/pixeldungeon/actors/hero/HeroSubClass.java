
package com.watabou.pixeldungeon.actors.hero;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.items.common.ItemFactory;
import com.nyrds.pixeldungeon.mechanics.LuaScript;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKind;
import com.nyrds.pixeldungeon.mechanics.spells.Spell;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.JsonHelper;
import com.nyrds.util.ModError;
import com.nyrds.util.ModdingMode;
import com.watabou.noosa.Image;
import com.watabou.pixeldungeon.Assets;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.buffs.CharModifier;
import com.watabou.pixeldungeon.items.armor.ClassArmor;
import com.watabou.pixeldungeon.sprites.CharSprite;
import com.watabou.pixeldungeon.ui.BuffIndicator;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.utils.Bundle;

import org.jetbrains.annotations.NotNull;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.SneakyThrows;


/**
 * Former enum, now a data-backed registry: kinds load from
 * heroesDesc/&lt;Kind&gt;.json (entries carrying "subClassOf") + optional
 * scripts/heroes/&lt;Kind&gt;.lua for the CharModifier powers. Mods add
 * subclasses by shipping a heroesDesc json. Old saves restore by name via
 * valueOf. NONE has no json - it marks "no subclass picked".
 */
public class HeroSubClass implements CharModifier {

    private static final String SUBCLASS = "subClass";

    private static final String HEROES_DESC = "heroesDesc";

    // vanilla kinds, registry order = the old enum ordinal order; mod kinds
    // found in heroesDesc are appended after these.
    private static final String[] VANILLA_ORDER = {
            "NONE", "GLADIATOR", "BERSERKER", "WARLOCK", "BATTLEMAGE",
            "ASSASSIN", "FREERUNNER", "SNIPER", "WARDEN", "SCOUT",
            "SHAMAN", "LICH", "WITCHDOCTOR", "GUARDIAN"};

    private static final Map<String, HeroSubClass> kinds = new HashMap<>();
    private static HeroSubClass[] valuesCache;

    static {
        Map<String, JSONObject> scanned = new HashMap<>();
        for (String file : ModdingMode.listResources(HEROES_DESC, (dir, name) -> name.endsWith(".json"))) {
            String kind = file.replace(".json", Utils.EMPTY_STRING);
            if (!isSubClassDesc(kind)) {
                continue; // classes belong to the HeroClass registry
            }
            scanned.put(kind, JsonHelper.readJsonFromAsset(HEROES_DESC + "/" + file));
        }

        List<HeroSubClass> ordered = new ArrayList<>();
        for (String vanilla : VANILLA_ORDER) {
            if (vanilla.equals("NONE")) {
                ordered.add(new HeroSubClass("NONE", "HeroSubClass_NameNone", "HeroSubClass_DescNone", "ClassArmor", null));
                continue;
            }
            JSONObject desc = scanned.remove(vanilla);
            if (desc == null) {
                throw new ModError("heroesDesc/" + vanilla + ".json is missing");
            }
            ordered.add(fromDesc(vanilla, desc));
        }
        List<String> modKinds = new ArrayList<>(scanned.keySet());
        Collections.sort(modKinds);
        for (String modKind : modKinds) {
            ordered.add(fromDesc(modKind, scanned.get(modKind)));
        }

        for (int i = 0; i < ordered.size(); i++) {
            kinds.put(ordered.get(i).name(), ordered.get(i));
        }
        valuesCache = ordered.toArray(new HeroSubClass[0]);
    }

    private final String kind;
    private final String titleId; // string id
    private final String descId;  // string id
    private final String armorKind;
    private final String parentClass; // HeroClass kind this belongs to, null for NONE

    private final Set<String> immunities = new HashSet<>();
    private final Set<String> resistances = new HashSet<>();

    private LuaScript script;
    private boolean scriptTried;

    // the vanilla constants, resolved from the registry - identity comparison
    // (== HeroSubClass.WARLOCK) keeps working everywhere it did before
    public static final HeroSubClass NONE = byName("NONE");
    public static final HeroSubClass GLADIATOR = byName("GLADIATOR");
    public static final HeroSubClass BERSERKER = byName("BERSERKER");
    public static final HeroSubClass WARLOCK = byName("WARLOCK");
    public static final HeroSubClass BATTLEMAGE = byName("BATTLEMAGE");
    public static final HeroSubClass ASSASSIN = byName("ASSASSIN");
    public static final HeroSubClass FREERUNNER = byName("FREERUNNER");
    public static final HeroSubClass SNIPER = byName("SNIPER");
    public static final HeroSubClass WARDEN = byName("WARDEN");
    public static final HeroSubClass SCOUT = byName("SCOUT");
    public static final HeroSubClass SHAMAN = byName("SHAMAN");
    public static final HeroSubClass LICH = byName("LICH");
    public static final HeroSubClass WITCHDOCTOR = byName("WITCHDOCTOR");
    public static final HeroSubClass GUARDIAN = byName("GUARDIAN");

    private HeroSubClass(@NotNull String kind, @NotNull String titleId, @NotNull String descId, @NotNull String armorKind, String parentClass) {
        this.kind = kind;
        this.titleId = titleId;
        this.descId = descId;
        this.armorKind = armorKind;
        this.parentClass = parentClass;
    }

    @SneakyThrows
    private static HeroSubClass fromDesc(@NotNull String kind, @NotNull JSONObject desc) {
        HeroSubClass sc = new HeroSubClass(kind,
                desc.getString("title"),
                desc.getString("desc"),
                desc.optString("armorKind", "ClassArmor"),
                desc.getString("subClassOf"));

        JsonHelper.readStringSet(desc, Char.IMMUNITIES, sc.immunities);
        JsonHelper.readStringSet(desc, Char.RESISTANCES, sc.resistances);
        return sc;
    }

    // a heroesDesc entry is a subclass def iff it names its parent class
    static boolean isSubClassDesc(String kind) {
        return JsonHelper.tryReadJsonFromAssets(HEROES_DESC + "/" + kind + ".json").has("subClassOf");
    }

    private static HeroSubClass byName(String name) {
        HeroSubClass ret = kinds.get(name);
        if (ret == null) {
            throw new IllegalStateException("HeroSubClass registry is not initialized: " + name);
        }
        return ret;
    }

    @NotNull
    public static HeroSubClass[] values() {
        return valuesCache;
    }

    public static HeroSubClass valueOf(@NotNull String name) {
        HeroSubClass ret = kinds.get(name);
        if (ret == null) {
            throw new IllegalArgumentException("No such hero subclass: " + name);
        }
        return ret;
    }

    // subclasses whose subClassOf equals the given class kind, registry order
    static List<String> forClass(String className) {
        List<String> out = new ArrayList<>();
        for (HeroSubClass sc : valuesCache) {
            if (className.equals(sc.parentClass)) {
                out.add(sc.name());
            }
        }
        return out;
    }

    public String title() {
        return StringsManager.getVar(titleId);
    }

    public String desc() {
        return StringsManager.getVar(descId);
    }

    public void storeInBundle(Bundle bundle) {
        bundle.put(SUBCLASS, toString());
        bundle.put(name() + Char.IMMUNITIES, immunities.toArray(new String[0]));
        bundle.put(name() + Char.RESISTANCES, resistances.toArray(new String[0]));
    }

    public static HeroSubClass restoreFromBundle(Bundle bundle) {
        HeroSubClass ret;
        String value = bundle.getString(SUBCLASS);

        try {
            ret = valueOf(value);
        } catch (Exception e) {
            ret = NONE;
        }

        Collections.addAll(ret.immunities, bundle.getStringArray(value + Char.IMMUNITIES));
        Collections.addAll(ret.resistances, bundle.getStringArray(value + Char.RESISTANCES));
        return ret;
    }

    @SneakyThrows
    public ClassArmor classArmor() {
        return (ClassArmor) ItemFactory.itemByName(armorKind);
    }

    private LuaScript script() {
        if (!scriptTried) {
            scriptTried = true;
            if (ModdingMode.isResourceExists("scripts/heroes/" + kind + ".lua")) {
                script = new LuaScript("scripts/heroes/" + kind, this);
            }
        }
        return script;
    }

    @Override
    public int drBonus(Char chr) {
        if (script() == null) {
            return 0;
        }
        return script().runOptional("drBonus", 0, chr);
    }

    @Override
    public int stealthBonus(Char chr) {
        if (script() == null) {
            return 0;
        }
        return script().runOptional("stealthBonus", 0, chr);
    }

    @Override
    public float speedMultiplier(Char chr) {
        if (script() == null) {
            return 1;
        }
        return script().runOptional("speedMultiplier", 1.f, chr);
    }

    @Override
    public int defenceProc(Char defender, Char enemy, int damage) {
        if (script() == null) {
            return damage;
        }
        return script().runOptional("defenceProc", damage, defender, enemy, damage);
    }

    @Override
    public int attackProc(Char attacker, Char defender, int damage) {
        if (script() == null) {
            return damage;
        }
        return script().runOptional("attackProc", damage, attacker, defender, damage);
    }

    @Override
    public int charGotDamage(int damage, NamedEntityKind src, Char target) {
        if (script() == null) {
            return damage;
        }
        return script().runOptional("damage", damage, damage, src, target);
    }

    @Override
    public void afterDamage(int damage, NamedEntityKind src, Char target) {
        if (script() != null) {
            script().runOptionalNoRet("afterDamage", damage, src, target);
        }
    }

    @Override
    public int regenerationBonus(Char chr) {
        if (script() == null) {
            return 0;
        }
        return script().runOptional("regenerationBonus", 0, chr);
    }

    @Override
    public int manaRegenerationBonus(Char chr) {
        if (script() == null) {
            return 0;
        }
        return script().runOptional("manaRegenerationBonus", 0, chr);
    }

    @Override
    public void charAct(Char chr) {
        if (script() != null) {
            script().runOptionalNoRet("charAct", chr);
        }
    }

    @Override
    public void spellCasted(Char caster, Spell spell) {
        if (script() != null) {
            script().runOptionalNoRet("spellCasted", caster, spell);
        }
    }

    @Override
    public int dewBonus(Char chr) {
        if (script() == null) {
            return 0;
        }
        return script().runOptional("dewBonus", 0, chr);
    }

    @Override
    public int defenceSkillBonus(Char chr) {
        if (script() == null) {
            return 0;
        }
        return script().runOptional("defenceSkillBonus", 0, chr);
    }

    @Override
    public int attackSkillBonus(Char chr) {
        if (script() == null) {
            return 0;
        }
        return script().runOptional("attackSkillBonus", 0, chr);
    }

    @Override
    public Set<String> resistances(Char chr) {
        return resistances;
    }

    @Override
    public Set<String> immunities(Char chr) {
        return immunities;
    }

    @Override
    public CharSprite.State charSpriteStatus() {
        return CharSprite.State.NONE;
    }

    @Override
    public int icon() {
        return BuffIndicator.NONE;
    }

    @Override
    public String name() {
        return kind;
    }

    @Override
    public String textureSmall() {
        return Assets.BUFFS_SMALL;
    }

    @Override
    public String textureLarge() {
        return Assets.BUFFS_LARGE;
    }

    @Override
    public Image smallIcon() {
        return null;
    }

    @Override
    public float hasteLevel(Char chr) {
        if (script() == null) {
            return 0;
        }
        return script().runOptional("hasteLevel", 0.f, chr);
    }

    @Override
    public String toString() {
        return name();
    }
}
