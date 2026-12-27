package com.nyrds.pixeldungeon.items.common;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.items.CustomItem;
import com.nyrds.pixeldungeon.items.Treasury;
import com.nyrds.pixeldungeon.mobs.common.MobFactory;
import com.nyrds.pixeldungeon.utils.ItemsList;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.game.Game;
import com.nyrds.platform.util.TrackedRuntimeException;
import com.nyrds.util.JsonHelper;
import com.nyrds.util.ModdingMode;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.items.EquipableItem;
import com.watabou.pixeldungeon.items.Gold;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.items.bags.Bag;
import com.watabou.pixeldungeon.plants.Seed;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.utils.Bundle;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.json.JSONException;
import org.json.JSONObject;


public class ItemFactory {

    public static final String GOLD = "Gold";
    // carcass composite kinds: "Carcass of <mobKind>" (was Carcass.java constants)
    public static final String CARCASS = "Carcass";
    public static final String CARCASS_OF = "Carcass of ";
    public static final String AMULET = "Amulet";
    public static final String CANDY_OF_DEATH = "CandyOfDeath";
    public static final String SPELL_BOOK = "SpellBook";
    public static final String CHAOS_SHIELD = "ChaosShield";
    public static final String TENGU_LIVER = "TenguLiver";
    public static final String RAW_FISH = "RawFish";
    public static final String REMIXED_PICKAXE = "RemixedPickaxe";

    static private final Map<String, Class<? extends Item>> mItemsList = new HashMap<>();
    static private final Map<Class<? extends Item>, String> mNamesList = new HashMap<>();
    // data kinds served by a kind-parameterized framework class (Food, ...):
    // kind string -> constructor taking the kind. Checked before mItemsList so
    // a framework kind can never fall into the CustomItem tail.
    static private final Map<String, Function<String, Item>> mKindFactories = new HashMap<>();

    static {
        initItemsMap();

        for(String itemFile: ModdingMode.listResources("scripts/items", (dir, name) -> name.endsWith(".lua"))) {
            String kind = itemFile.replace(".lua", Utils.EMPTY_STRING);
            if (mKindFactories.containsKey(kind)) {
                continue; // framework kinds carry their scripts/items/<Kind>.lua for Food, not as CustomItems
            }
            mItemsList.put(kind, CustomItem.class);
        }
    }

    private static void registerItemClass(Class<? extends Item> itemClass) {
        registerItemClassByName(itemClass, itemClass.getSimpleName());
    }

    private static void registerItemClassByName(Class<? extends Item> itemClass, String name) {
        mItemsList.put(name, itemClass);
        mNamesList.put(itemClass, name);
    }

    /**
     * Registers a data kind served by a kind-parameterized framework class
     * (e.g. Food): the factory receives the kind string and returns the
     * configured instance. Per-kind data/behavior lives in
     * scripts/items/<Kind>.lua.
     */
    private static void registerItemKind(@NotNull String kind, @NotNull Function<String, Item> factory) {
        mKindFactories.put(kind, factory);
    }

    private static void initItemsMap() {

        registerItemClass(Gold.class);
        // direct-ctor factory for the gold fallback: Gold carries no lua
        // reflection metadata, so on TeaVM the mItemsList.newInstance() path
        // (Class.newInstance / getDeclaredConstructor) cannot serve it - and
        // itemByName's unknown-kind fallback IS Gold, which made the miss
        // recurse into itself (Maximum call stack size exceeded -> rescue
        // mode on every hero spawn, bd 2j9a).
        registerItemKind(GOLD, kind -> new Gold());

        // data keys and bags: Bag kind ctors, images from scripts
        registerItemClass(Bag.class);
        registerItemKind("Keyring", Bag::new);
        registerItemKind("PotionBelt", Bag::new);
        registerItemKind("Quiver", Bag::new);
        registerItemKind("ScrollHolder", Bag::new);
        registerItemKind("SeedPouch", Bag::new);
        registerItemKind("WandHolster", Bag::new);

        // root-family data kinds (potion/scroll/food/key/codex) route through
        // the desc "family" probe -> new Item(kind); their scripts/items/
        // <Kind>.lua declare the family via the lib builders

        // data rings: kind-parameterized EquipableItem + scripts/items/<Kind>.lua each
        // data wands: EquipableItem wand family + scripts/items/<Kind>.lua each
        // (routes by the desc "family" key; MagicMissile always-known;
        // Icebolt/Shadowbolt non-handler kinds; ChaosStaff has a kind script)
        // data melee weapons + bows: MeleeWeapon/KindOfBow frameworks +
        // scripts/items/<Kind>.lua each
        // with the mine flow; ShortSword is a reforger kind)
        // data missiles: MissileWeapon/Arrow/Dart frameworks + scripts each
        // caveman: the framework class itself must answer getEntityKind()
        // during construction (every dart drop hit "Unregistered entry")
        // data armors: EquipableItem armor/classArmor families + scripts each
        // (routes by the desc "family" key - see EquipableItem.probeFamily)
        // bare Armor/ClassArmor base-class FQNs from old saves land on stock
        // cloth / warrior armor
        Bundle.addKindAlias("ClothArmor", "com.watabou.pixeldungeon.items.armor.Armor");
        Bundle.addKindAlias("WarriorArmor", "com.watabou.pixeldungeon.items.armor.ClassArmor");
        // bare root-family base FQNs from per-class-era saves land on their
        // canonical kinds (the old no-arg ctor semantics: healing potion /
        // identify scroll / ration / iron key)
        Bundle.addKindAlias(Item.POTION_HEALING, "com.watabou.pixeldungeon.items.potions.Potion");
        Bundle.addKindAlias(Item.SCROLL_IDENTIFY, "com.watabou.pixeldungeon.items.scrolls.Scroll");
        Bundle.addKindAlias(Item.FOOD_RATION, "com.watabou.pixeldungeon.items.food.Food");
        Bundle.addKindAlias("IronKey", "com.watabou.pixeldungeon.items.keys.Key");
        // data seeds: one Seed framework + scripts/items/<Kind>.lua each
        // (dotted kinds load through the dofile/asInstance path - require's
        // searchpath maps every dot to a separator)
        registerItemKind("Rotberry.Seed", Seed::new);
        registerItemKind("Earthroot.Seed", Seed::new);
        registerItemKind("Firebloom.Seed", Seed::new);
        registerItemKind("Sungrass.Seed", Seed::new);
        registerItemKind("Dreamweed.Seed", Seed::new);
        registerItemKind("Sorrowmoss.Seed", Seed::new);
        registerItemKind("Icecap.Seed", Seed::new);
        registerItemKind("Fadeleaf.Seed", Seed::new);
        registerItemKind("Moongrace.Seed", Seed::new);

        // seeds moved to data kinds (batch 20/21): item kinds unchanged, but
        // untagged saves carry the old inner-class FQNs whose derived kind
        // ("Seed") misses the "<Plant>.Seed" registries — route the old FQNs
        // through the alias map
        Bundle.addKindAlias("Rotberry.Seed", "com.watabou.pixeldungeon.plants.Rotberry$Seed");
        Bundle.addKindAlias("Rotberry.Seed", "com.watabou.pixeldungeon.actors.mobs.npcs.WandMaker$Rotberry$Seed");
        Bundle.addKindAlias("Earthroot.Seed", "com.watabou.pixeldungeon.plants.Earthroot$Seed");
        Bundle.addKindAlias("Firebloom.Seed", "com.watabou.pixeldungeon.plants.Firebloom$Seed");
        Bundle.addKindAlias("Sungrass.Seed", "com.watabou.pixeldungeon.plants.Sungrass$Seed");
        Bundle.addKindAlias("Dreamweed.Seed", "com.watabou.pixeldungeon.plants.Dreamweed$Seed");
        Bundle.addKindAlias("Sorrowmoss.Seed", "com.watabou.pixeldungeon.plants.Sorrowmoss$Seed");
        Bundle.addKindAlias("Icecap.Seed", "com.watabou.pixeldungeon.plants.Icecap$Seed");
        Bundle.addKindAlias("Fadeleaf.Seed", "com.watabou.pixeldungeon.plants.Fadeleaf$Seed");
        Bundle.addKindAlias("Moongrace.Seed", "com.watabou.pixeldungeon.plants.Moongrace$Seed");
        // the rage aura is a script buff now: alias the old CorpseDust FQN to
        // its kind string
        Bundle.addKindAlias("RageBuff", "com.watabou.pixeldungeon.items.quest.CorpseDust$UndeadRageAuraBuff");
        // Pickaxe + ChaosStaff: old quest/staff saves restore as kind strings
        Bundle.addKindAlias("Pickaxe", "com.watabou.pixeldungeon.items.quest.Pickaxe");
        Bundle.addKindAlias("ChaosStaff", "com.nyrds.pixeldungeon.items.chaos.ChaosStaff");





        //registerItemClass(DummyItem.class);

    }

    public static boolean isValidItemClass(String itemClass) {
        return mKindFactories.containsKey(itemClass) || mItemsList.containsKey(itemClass);
    }

    /**
     * Strict gate for save-restore: java registration, a lua item def, or a
     * Carcass composite kind. Explicitly excludes the CustomItem/Gold tail of
     * {@link #itemByName} - an unknown kind must resolve to null, never Gold.
     */
    public static boolean hasItem(@NotNull String itemClass) {
        if (mKindFactories.containsKey(itemClass)) {
            return true;
        }
        if (isValidItemClass(itemClass)) {
            return true;
        }
        if (itemClass.startsWith(CARCASS_OF)) {
            return MobFactory.hasMob(itemClass.substring(CARCASS_OF.length()));
        }
        return ModdingMode.isResourceExists("scripts/items/" + itemClass + ".lua");
    }

    /**
     * Gated resolver for save-restore: null unless {@link #hasItem} passes.
     */
    @Nullable
    public static Item tryByName(@NotNull String itemClass) {
        if (!hasItem(itemClass)) {
            return null;
        }

        try {
            Function<String, Item> kindFactory = mKindFactories.get(itemClass);
            if (kindFactory != null) {
                return kindFactory.apply(itemClass);
            }
            Class<? extends Item> itemJavaClass = mItemsList.get(itemClass);
            if (itemJavaClass != null && itemJavaClass != CustomItem.class) {
                return itemJavaClass.newInstance();
            }
            if (itemClass.startsWith(CARCASS_OF)) {
                return makeCarcass(itemClass.substring(CARCASS_OF.length()));
            }
            // kinds whose desc declares a family are family-served:
            // root families (potion/scroll/food/key/codex) -> Item,
            // equipable families (melee/bow/.../wand) -> EquipableItem;
            // everything else is a CustomItem
            String family = Item.probeFamily(itemClass);
            if (family != null) {
                if (Item.isRootFamily(family)) {
                    return new Item(itemClass);
                }
                return new EquipableItem(itemClass);
            }
            return new CustomItem(itemClass);
        } catch (Exception e) {
            EventCollector.logException(e, itemClass);
            return null;
        }
    }

    @NotNull
    public static Item  itemByName(@NotNull String selectedItemClass) {
        try {
            {
                Function<String, Item> kindFactory = mKindFactories.get(selectedItemClass);
                if (kindFactory != null) {
                    return kindFactory.apply(selectedItemClass);
                }

                Class<? extends Item> itemClass = mItemsList.get(selectedItemClass);

                // framework classes with kind-arg ctors (MeleeWeapon,
                // KindOfBow, ...) are registered for name lookup only - fall
                // through to the CustomItem tail instead of throwing
                if (itemClass != null && itemClass != CustomItem.class
                        && isInstantiableKind(itemClass)) {
                    return itemClass.newInstance();
                }
            }

            if (selectedItemClass.startsWith(CARCASS_OF))  {
                return makeCarcass(selectedItemClass.substring(CARCASS_OF.length()));
            }

            String family = Item.probeFamily(selectedItemClass);
            if (family != null) {
                if (Item.isRootFamily(family)) {
                    return new Item(selectedItemClass);
                }
                return new EquipableItem(selectedItemClass);
            }

            try {
                return new CustomItem(selectedItemClass);
            } catch (Exception e){
                EventCollector.logException(e,selectedItemClass);
                Game.toast("Unknown item: [%s], spawning Gold instead", selectedItemClass);
                if (GOLD.equals(selectedItemClass)) {
                    // the fallback IS the lookup: never recurse (belt and
                    // suspenders on top of the Gold kind factory)
                    return new Gold();
                }
                return itemByName(GOLD);
            }

        } catch (InstantiationException | IllegalAccessException e) {
            throw new TrackedRuntimeException("itemFactory", e);
        }
    }

    /**
     * The carcass data kind: scripts/items/Carcass.lua via CustomItem, with
     * the source char wired in (java Carcass ctor parity: registered as an
     * actor that ticks its ttl). Unknown mob kinds fall back to a snail.
     */
    @NotNull
    private static Item makeCarcass(@NotNull String mobKind) {
        Mob src = MobFactory.hasMob(mobKind)
                ? MobFactory.mobByName(mobKind)
                : new Mob(MobFactory.SNAIL);
        Item item = new CustomItem(CARCASS);
        ((CustomItem) item).runScriptVoid("setSrc", src);
        Actor.add(item);
        item.spend(10);
        return item;
    }

    /**
     * Kind-based carcass check for the remaining java sites (was
     * {@code instanceof Carcass}): "Carcass" itself and every
     * "Carcass of <mobKind>" composite.
     */
    @LuaInterface
    public static boolean isCarcass(@NotNull Item item) {
        return item.getEntityKind().startsWith(CARCASS);
    }

    public static String itemNameByClass(Class<? extends Item> clazz) {

        String ret = mNamesList.get(clazz);
        if (ret == null) {
            EventCollector.logException("Unregistered entry " + clazz.getCanonicalName());
            ret = "NoItem";
        }
        return ret;
    }

    @LuaInterface
    public static Item createItem(String itemClass, String jsonDesc) throws JSONException {
        Item item = itemByName(itemClass);
        item.fromJson(JsonHelper.readJsonFromString(jsonDesc));
        return item;
    }

    @NotNull
    public static Item createItemFromDesc(@NotNull JSONObject itemDesc) throws  JSONException {
        String kind = itemDesc.getString("kind");

        if (kind.equals("NoItem")) {
            return ItemsList.DUMMY;
        }

        Item item = ItemFactory.itemByName(kind);
        item.fromJson(itemDesc);

        return Treasury.get().check(item);
    }

    public static Item virtual(Item sourceItem) {
        Item item = itemByName(sourceItem.getEntityKind());
        item.quantity(0);
        item.setImage(sourceItem.image());
        item.setCustomImage(sourceItem.getCustomImage());
        return item;
    }

    public static List<Item> allItems() {
        List<Item> items = new ArrayList<>();

        for(String itemClass:mItemsList.keySet()) {
            GLog.debug("Spawning: %s",itemClass);
            items.add(itemByName(itemClass));
        }

        return items;
    }

    /**
     * Framework classes registered for name lookup only (MeleeWeapon,
     * KindOfBow, ...) carry kind-arg ctors - they can't be default-instantiated.
     */
    private static boolean isInstantiableKind(Class<?> itemClass) {
        if (Modifier.isAbstract(itemClass.getModifiers())) {
            return false;
        }
        try {
            itemClass.getDeclaredConstructor();
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    // the catalog kinds for scripts/windows/catalogus.lua (r7d): "Potion" or
    // "Scroll" -> known + unknown kinds (known first). Lives here: binding the
    // Potion/Scroll classes from lua re-enters LuaEngine during their static
    // init (they load their kind scripts).
    @LuaInterface
    public static List<String> catalogKinds(@NotNull String category) {
        List<String> out = new ArrayList<>();
        if (category.equals("Scroll")) {
            out.addAll(Item.getKnownScrolls());
            out.addAll(Item.getUnknownScrolls());
        } else {
            out.addAll(Item.getKnownPotions());
            out.addAll(Item.getUnknownPotions());
        }
        return out;
    }

    @LuaInterface
    public static List<String> getItemNames() {
        Set<String> names = new HashSet<>();
        for (var entry : mItemsList.entrySet()) {
            // skip framework classes registered for name lookup only -
            // enumerators want spawnable kinds
            if (entry.getValue() != CustomItem.class && !isInstantiableKind(entry.getValue())) {
                continue;
            }
            names.add(entry.getKey());
        }
        names.addAll(mKindFactories.keySet());
        return new ArrayList<>(names);
    }
}
