
package com.watabou.pixeldungeon.actors.hero;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.items.common.ItemFactory;
import com.nyrds.pixeldungeon.items.common.MasteryItem;
import com.nyrds.pixeldungeon.items.common.UnknownItem;
import com.nyrds.pixeldungeon.mechanics.LuaScript;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKind;
import com.nyrds.pixeldungeon.mechanics.spells.Spell;
import com.nyrds.pixeldungeon.mechanics.spells.SpellFactory;
import com.nyrds.pixeldungeon.mobs.common.MobFactory;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.JsonHelper;
import com.nyrds.util.ModError;
import com.nyrds.util.ModdingBase;
import com.nyrds.util.ModdingMode;
import com.nyrds.util.Util;
import com.watabou.noosa.Image;
import com.watabou.pixeldungeon.Assets;
import com.watabou.pixeldungeon.Badges;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.Facilitations;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.buffs.CharModifier;
import com.watabou.pixeldungeon.items.EquipableItem;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.sprites.CharSprite;
import com.watabou.pixeldungeon.ui.BuffIndicator;
import com.watabou.pixeldungeon.ui.QuickSlot;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.utils.Bundle;
import com.watabou.utils.Random;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.SneakyThrows;
import lombok.val;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.json.JSONArray;
import org.json.JSONObject;


/**
 * Former enum, now a data-backed registry: kinds load from heroesDesc/&lt;Kind&gt;.json
 * (+ optional scripts/heroes/&lt;Kind&gt;.lua for the CharModifier powers, the Priest
 * precedent). Mods add playable classes by shipping a heroesDesc json + an
 * initHeroes.json loadout section. Old saves restore by name via valueOf.
 * NONE has no json - it marks "no active game".
 */
public class HeroClass implements CharModifier, NamedEntityKind {

    private static final String FORBIDDEN_ACTIONS = "forbiddenActions";
    private static final String FRIENDLY_MOBS = "friendlyMobs";

    private static final String COMMON = "common";
    private static final String NON_EXPERT = "non_expert";
    private static final String HEROES_DESC = "heroesDesc";

    public static final String QUICKSLOT = "quickslot";
    public static final String KNOWN_ITEMS = "knownItems";
    public static final String ALLIES = "allies";
    public static final String KIND = "kind";
    public static final String SPELL = "spell";
    public static final String BONE_SAW = "BoneSaw";

    private static final String CLASS = "class";
    private static final String SPELL_AFFINITY = "affinity";

    static public final JSONObject initHeroes = JsonHelper.readJsonFromAsset(Util.isDebug() && !ModdingBase.inMod() ? "hero/initHeroesDebug.json" : "hero/initHeroes.json");

    // vanilla kinds, registry order = the old enum ordinal order (save-file
    // tags, GamePreferences.lastClass indices and avatar sprite frames depend
    // on it); mod kinds found in heroesDesc are appended after these.
    private static final String[] VANILLA_ORDER = {
            "NONE", "WARRIOR", "MAGE", "ROGUE", "HUNTRESS",
            "ELF", "NECROMANCER", "GNOLL", "PRIEST", "DOCTOR"};

    private static final Map<String, HeroClass> kinds = new HashMap<>();
    private static HeroClass[] valuesCache;

    static {
        Map<String, JSONObject> scanned = new HashMap<>();
        for (String file : ModdingMode.listResources(HEROES_DESC, (dir, name) -> name.endsWith(".json"))) {
            String kind = file.replace(".json", Utils.EMPTY_STRING);
            if (HeroSubClass.isSubClassDesc(kind)) {
                continue; // subclass entries belong to the HeroSubClass registry
            }
            scanned.put(kind, JsonHelper.readJsonFromAsset(HEROES_DESC + "/" + file));
        }

        List<HeroClass> ordered = new ArrayList<>();
        for (String vanilla : VANILLA_ORDER) {
            if (vanilla.equals("NONE")) {
                ordered.add(new HeroClass("NONE", null, null, "ClassArmor", null));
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
            ordered.get(i).index = i;
            kinds.put(ordered.get(i).name(), ordered.get(i));
        }
        valuesCache = ordered.toArray(new HeroClass[0]);
    }

    private final String kind;
    private final String titleId;      // string id, nullable
    private final String perksId;      // string-array id, nullable (classes only)
    private final String armorKind;
    private final String masteryBadgeName; // Badges.Badge enum name, nullable
    // the enum era defaulted every class but the Huntress to masculine; the
    // registry must keep that, or ru/uk/pl show the neuter verb for the hero
    private int gender = Utils.MASCULINE;
    private String tag;

    // false = the class has its own mastery item (or none) - the generic
    // TomeOfMastery does not serve it
    private boolean tomeGivesMastery = true;

    private final Set<String> forbiddenActions = new HashSet<>();
    private final Set<String> friendlyMobs = new HashSet<>();
    private final Set<String> immunities = new HashSet<>();
    private final Set<String> resistances = new HashSet<>();

    private String magicAffinity = Utils.EMPTY_STRING;

    private int index;
    private LuaScript script;
    private boolean scriptTried;

    // the vanilla constants, resolved from the registry - identity comparison
    // (== HeroClass.WARRIOR) keeps working everywhere it did before
    public static final HeroClass NONE = byName("NONE");
    public static final HeroClass WARRIOR = byName("WARRIOR");
    public static final HeroClass MAGE = byName("MAGE");
    public static final HeroClass ROGUE = byName("ROGUE");
    public static final HeroClass HUNTRESS = byName("HUNTRESS");
    public static final HeroClass ELF = byName("ELF");
    public static final HeroClass NECROMANCER = byName("NECROMANCER");
    public static final HeroClass GNOLL = byName("GNOLL");
    public static final HeroClass PRIEST = byName("PRIEST");
    public static final HeroClass DOCTOR = byName("DOCTOR");

    private HeroClass(@NotNull String kind, @Nullable String titleId, @Nullable String perksId, @NotNull String armorKind, @Nullable String masteryBadgeName) {
        this.kind = kind;
        this.titleId = titleId;
        this.perksId = perksId;
        this.armorKind = armorKind;
        this.masteryBadgeName = masteryBadgeName;
        this.gender = Utils.MASCULINE;
        this.tag = kind.toLowerCase();
    }

    @SneakyThrows
    private static HeroClass fromDesc(@NotNull String kind, @NotNull JSONObject desc) {
        HeroClass hc = new HeroClass(kind,
                desc.optString("title", Utils.EMPTY_STRING),
                desc.optString("perks", Utils.EMPTY_STRING),
                desc.optString("armorKind", "ClassArmor"),
                desc.has("masteryBadge") ? desc.getString("masteryBadge") : null);

        if (desc.has("gender") && "FEMININE".equals(desc.getString("gender"))) {
            hc.gender = Utils.FEMININE;
        }
        hc.tag = desc.optString("tag", kind.toLowerCase());
        hc.tomeGivesMastery = desc.optBoolean("tomeGivesMastery", true);

        JsonHelper.readStringSet(desc, FORBIDDEN_ACTIONS, hc.forbiddenActions);
        JsonHelper.readStringSet(desc, FRIENDLY_MOBS, hc.friendlyMobs);
        JsonHelper.readStringSet(desc, Char.IMMUNITIES, hc.immunities);
        JsonHelper.readStringSet(desc, Char.RESISTANCES, hc.resistances);
        return hc;
    }

    private static HeroClass byName(String name) {
        HeroClass ret = kinds.get(name);
        if (ret == null) {
            throw new IllegalStateException("HeroClass registry is not initialized: " + name);
        }
        return ret;
    }

    @NotNull
    @LuaInterface
    public static HeroClass[] values() {
        return valuesCache;
    }

    public static HeroClass valueOf(@NotNull String name) {
        HeroClass ret = kinds.get(name);
        if (ret == null) {
            throw new IllegalArgumentException("No such hero class: " + name);
        }
        return ret;
    }

    public static HeroClass random() {
        return valuesCache[Random.Int(valuesCache.length)];
    }

    @LuaInterface
    public boolean allowed() {
        return initHeroes.has(name());
    }

    public void initHero(Hero hero) {
        hero.setHeroClass(this);
        initCommon(hero);
        initForClass(hero, hero.getHeroClass().name());

        if (Badges.isUnlocked(masteryBadge()) && hero.getDifficulty() < 3) {
            {
                var tomeOfMastery = ItemFactory.itemByName("TomeOfMastery");
                if (MasteryItem.tomeGivesMasteryTo(hero)) {
                    tomeOfMastery.collect(hero);
                }
            }
        }
        hero.updateAwareness();
    }

    @SneakyThrows
    private void initForClass(Hero hero, String className) {
        if (initHeroes.has(className)) {
            try {
                JSONObject classDesc = initHeroes.getJSONObject(className);

                hero.getBelongings().setupFromJson(classDesc);

                if (classDesc.has(ALLIES)) {
                    val allies = classDesc.getJSONArray(ALLIES);
                    for (int i = 0; i < allies.length(); ++i) {
                        val desc = allies.getJSONObject(i);
                        if (desc.has(KIND)) {
                            var mob = MobFactory.mobByName(desc.getString(KIND));
                            mob.fromJson(desc);
                            mob.makePet(hero);
                            hero.initialAlies.add(mob);
                        }
                    }
                }

                if (classDesc.has(QUICKSLOT)) {
                    int slot = 0;
                    JSONArray quickslots = classDesc.getJSONArray(QUICKSLOT);
                    for (int i = 0; i < quickslots.length(); ++i) {

                        val desc = quickslots.getJSONObject(i);
                        if (desc.has(KIND)) {
                            Item item = ItemFactory.createItemFromDesc(desc);
                            if (item.valid()) {
                                item = hero.getItem(item.getEntityKind());
                                if (item.valid()) {
                                    QuickSlot.selectItem(item, slot);
                                    slot++;
                                }
                            }
                        }

                        if (desc.has(SPELL)) {
                            String spellKind = desc.getString(SPELL);
                            if (SpellFactory.hasSpellForName(spellKind)) {
                                Spell spell = SpellFactory.getSpellByName(spellKind);
                                QuickSlot.selectItem(spell.itemForSlot(), slot);
                                slot++;
                            }
                        }
                    }
                }

                if (classDesc.has(KNOWN_ITEMS)) {
                    JSONArray knownItems = classDesc.getJSONArray(KNOWN_ITEMS);
                    for (int i = 0; i < knownItems.length(); ++i) {
                        Item item = ItemFactory.createItemFromDesc(knownItems.getJSONObject(i));
                        if (item instanceof UnknownItem) {
                            ((UnknownItem) item).setKnown();
                        }
                    }
                }

                hero.STR(classDesc.optInt("str", hero.STR()));

                if (Dungeon.isFacilitated(Facilitations.SUPER_STRENGTH)) {
                    hero.STR(hero.STR() + 4);
                }

                hero.lvl(classDesc.optInt("lvl", hero.lvl()));

                hero.hp(hero.ht(classDesc.optInt("hp", hero.ht())));
                hero.getHeroClass().setMagicAffinity(classDesc.optString("magicAffinity", magicAffinity));
                hero.setMaxSkillPoints(classDesc.optInt("maxSp", hero.getSkillPointsMax()));
                hero.setSkillLevel(classDesc.optInt("sl", hero.skillLevel()));
                hero.setSkillPoints(classDesc.optInt("sp", classDesc.optInt("startingSp", hero.getSkillPoints())));

            } catch (Exception e) {
                throw ModdingMode.modException("bad InitHero.json", e);
            }
        }
    }

    private void initCommon(Hero hero) {
        QuickSlot.reset();
        initForClass(hero, COMMON);
        if (hero.getDifficulty() < 3) {
            initForClass(hero, NON_EXPERT);
        }
    }

    @LuaInterface
    public Badges.Badge masteryBadge() {
        if (masteryBadgeName == null) {
            return null;
        }
        return Badges.Badge.valueOf(masteryBadgeName);
    }

    @LuaInterface
    public String title() {
        if (titleId == null || titleId.isEmpty()) {
            return Utils.EMPTY_STRING;
        }
        return StringsManager.getVar(titleId);
    }

    @NotNull
    public String[] perks() {
        if (perksId == null || perksId.isEmpty()) {
            return new String[0];
        }
        return StringsManager.getVars(perksId);
    }

    @LuaInterface
    public String getDescription() {
        StringBuilder desc = new StringBuilder();
        for (val item : perks()) {
            desc.append("# ");
            desc.append(item);
            desc.append("\n\n");
        }

        return desc.toString();
    }

    public int getGender() {
        return gender;
    }

    // subclasses whose subClassOf names this kind, registry order
    @LuaInterface
    public List<String> getSubClasses() {
        return HeroSubClass.forClass(name());
    }

    // save-file key (games/<tag>.dat), keep per kind stable forever
    public String tag() {
        return tag;
    }

    public Set<String> getForbiddenActions() {
        return forbiddenActions;
    }

    public String getMagicAffinity() {
        return magicAffinity;
    }

    public void setMagicAffinity(String magicAffinity) {
        this.magicAffinity = magicAffinity;
    }

    public boolean tomeGivesMastery() {
        return tomeGivesMastery;
    }

    public void storeInBundle(Bundle bundle) {
        bundle.put(CLASS, toString());
        bundle.put(SPELL_AFFINITY, getMagicAffinity());
        bundle.put(FORBIDDEN_ACTIONS, forbiddenActions.toArray(new String[0]));
        bundle.put(FRIENDLY_MOBS, friendlyMobs.toArray(new String[0]));
        bundle.put(name() + Char.IMMUNITIES, immunities.toArray(new String[0]));
        bundle.put(name() + Char.RESISTANCES, resistances.toArray(new String[0]));
    }

    public static HeroClass restoreFromBundle(Bundle bundle) {
        String value = bundle.getString(CLASS);
        HeroClass ret = !value.isEmpty() ? valueOf(value) : ROGUE;

        ret.setMagicAffinity(bundle.getString(SPELL_AFFINITY));

        Collections.addAll(ret.forbiddenActions, bundle.getStringArray(FORBIDDEN_ACTIONS));
        Collections.addAll(ret.friendlyMobs, bundle.getStringArray(FRIENDLY_MOBS));
        Collections.addAll(ret.immunities, bundle.getStringArray(value + Char.IMMUNITIES));
        Collections.addAll(ret.resistances, bundle.getStringArray(value + Char.RESISTANCES));

        return ret;
    }

    @SneakyThrows
    public EquipableItem classArmor() {
        return (EquipableItem) com.nyrds.pixeldungeon.items.common.ItemFactory.itemByName(armorKind);
    }

    @LuaInterface
    public boolean forbidden(String action) {
        return forbiddenActions.contains(action);
    }

    public boolean friendlyTo(String mobClass) {
        return friendlyMobs.contains(mobClass);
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
    public int attackSkillBonus(Char chr) {
        if (script() == null) {
            return 0;
        }
        return script().runOptional("attackSkillBonus", 0, chr);
    }

    @Override
    public int defenceSkillBonus(Char chr) {
        if (script() == null) {
            return 0;
        }
        return script().runOptional("defenceSkillBonus", 0, chr);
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
    public String desc() {
        return name();
    }

    public int classIndex() {
        return index - 1;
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
    @LuaInterface
    public String getEntityKind() {
        return name();
    }

    @Override
    public String toString() {
        return name();
    }
}
