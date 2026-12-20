package com.nyrds.pixeldungeon.items;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.items.common.ItemFactory;
import com.nyrds.platform.EventCollector;
import com.nyrds.pixeldungeon.utils.DungeonGenerator;
import com.nyrds.util.JsonHelper;
import com.nyrds.util.ModError;
import com.watabou.pixeldungeon.Challenges;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.items.EquipableItem;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.utils.Bundle;
import com.watabou.utils.Random;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import lombok.SneakyThrows;
import org.jetbrains.annotations.NotNull;
import org.json.JSONException;
import org.json.JSONObject;

public class Treasury {

    public enum Category {
        WEAPON,
        ARMOR,
        POTION,
        SCROLL,
        WAND,
        RING,
        SEED,
        FOOD,
        GOLD,
        RANGED,
        BULLETS,
        THROWABLE,
        UNIQUE
    }

    private static class CategoryItems {
        final ArrayList<String> names = new ArrayList<>();
        final ArrayList<Float>  probs = new ArrayList<>();
    }

    private final ArrayList<String>        names = new ArrayList<>();
    private final ArrayList<CategoryItems> items = new ArrayList<>();
    private final ArrayList<Float>         probs = new ArrayList<>();

    private float decayFactor = 1;

    private final Map<String, String> itemToCategory = new HashMap<>();

    private final Set<String> forbidden = new HashSet<>();

    private static Treasury defaultTreasury;
    private static final Map<String, Treasury> treasurySet = new HashMap<>();
    private static final String DECAYED_PROBS_IDS = "decayedProbsIds";
    private static final String DECAYED_PROBS = "decayedProbs";

    public static void reset() {
        defaultTreasury = null;
        // per-level instances cache decayed category weights (every draw
        // divides the category prob by decayFactor) - they must not leak into
        // the next game or its gen diverges from a fresh-seed replay
        treasurySet.clear();
    }

    /**
     * The decayed category weights are run state: every roll divides a
     * category's odds by the decay factor, so a reload that starts from fresh
     * odds rolls different loot than the uninterrupted run did. Saves carry
     * them per level id (floats as their int bits, comma separated); a save
     * without the node simply keeps the fresh odds.
     */
    public static void storeDecayedProbs(@NotNull Bundle bundle) {
        String[] ids = new String[treasurySet.size()];
        String[] probs = new String[ids.length];
        int n = 0;
        for (Map.Entry<String, Treasury> entry : treasurySet.entrySet()) {
            ids[n] = entry.getKey();
            StringBuilder sb = new StringBuilder();
            for (Float prob : entry.getValue().probs) {
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(Float.floatToIntBits(prob));
            }
            probs[n++] = sb.toString();
        }
        bundle.put(DECAYED_PROBS_IDS, ids);
        bundle.put(DECAYED_PROBS, probs);
    }

    public static void restoreDecayedProbs(@NotNull Bundle bundle) {
        String[] ids = bundle.getStringArray(DECAYED_PROBS_IDS);
        String[] probs = bundle.getStringArray(DECAYED_PROBS);
        for (int i = 0; i < ids.length && i < probs.length; i++) {
            if (ids[i].isEmpty() || probs[i].isEmpty()) {
                continue;
            }
            if (!treasurySet.containsKey(ids[i])) {
                treasurySet.put(ids[i], create(DungeonGenerator.getLevelProperty(ids[i], "treasury", "Treasury.json")));
            }
            Treasury treasury = treasurySet.get(ids[i]);
            String[] parts = probs[i].split(",");
            for (int c = 0; c < parts.length && c < treasury.probs.size(); c++) {
                treasury.probs.set(c, Float.intBitsToFloat(Integer.parseInt(parts[c])));
            }
        }
    }

    public static Treasury get() {
        if(defaultTreasury == null) {
            defaultTreasury = create("Treasury.json");
        }
        return defaultTreasury;

    }

    public static Treasury getLevelTreasury() {
        String id = Dungeon.levelId;

        if(!treasurySet.containsKey(id)) {
            treasurySet.put(id, create(DungeonGenerator.getLevelProperty(id, "treasury","Treasury.json")));
        }

        return treasurySet.get(id);
    }

    public static Treasury create(String file) {
        Treasury treasury = new Treasury();
        treasury.loadFromFile("levelsDesc/"+file);
        Challenges.forbidCategories(Dungeon.getChallenges(),treasury);
        return treasury;
    }

    @SneakyThrows
    private void loadFromFile(String file) {
        names.clear();
        items.clear();

        JSONObject treasury = JsonHelper.readJsonFromAsset(file);

        int version = treasury.optInt("version", 0);
        switch (version) {
            case 0:
                loadCategories(treasury);
            break;

            case 1:
                loadTreasury(treasury,version);
            break;
            default:
                throw new ModError("Unknown version in "+ file);
        }
    }

    private void loadTreasury(@NotNull JSONObject treasury, int version) throws JSONException {
        JSONObject categories = treasury.getJSONObject("categories");
        loadCategories(categories);

        JSONObject settings = treasury.getJSONObject("settings");

        JSONObject probabilities = settings.getJSONObject("probabilities");

        for (String name:names) {
            probs.add((float) probabilities.optDouble(name,0));
        }

        decayFactor = (float) settings.optDouble("decayFactor");
    }

    private void loadCategories(@NotNull JSONObject treasury) throws JSONException {
        Iterator<String> cats = treasury.keys();

        while (cats.hasNext()) {
            String cat = cats.next();
            CategoryItems currentCategory = new CategoryItems();
            names.add(cat);
            items.add(currentCategory);

            JSONObject catData = treasury.getJSONObject(cat);
            Iterator<String> items = catData.keys();
            while (items.hasNext()) {
                String item = items.next();

                if(item.equals("categoryChance")) {
                    probs.add((float) catData.getDouble(item));
                    continue;
                }

                if(ItemFactory.isValidItemClass(item)) {
                    currentCategory.names.add(item);
                    currentCategory.probs.add((float) catData.getDouble(item));
                    itemToCategory.put(item, cat);
                } else {
                    ModError.doReport(item,new Exception("Treasury: unknown item: "+ item));
                }
            }
        }
    }

    public Item worstOf(Category cat, int n) {
        Item ret = random(cat);

        for (int i=1; i < n; i++) {
            Item another = random(cat);

            if (another.level() < ret.level()) {
                ret = another;
            }
        }
        return ret;
    }

    @LuaInterface
    public Item worstOf(String cat, int n) {
        return worstOf(Category.valueOf(cat), n);
    }

    @LuaInterface
    public Item bestOf(String cat, int n) {
        return bestOf(Category.valueOf(cat), n);
    }

    // quest-reward roll (SadGhost): best-of-n weapons, missiles excluded -
    // class-family check is not reachable from lua (no luajava.instanceof)
    @LuaInterface
    public Item bestWeapon(int n) {
        Item ret;
        do {
            ret = bestOf(Category.WEAPON, n);
        } while (EquipableItem.isMissileFamily(ret));
        return ret;
    }

    public Item bestOf(Category cat, int n) {
        Item ret = random(cat);

        for (int i=1; i < n; i++) {
            Item another = random(cat);

            if (another.level() > ret.level()) {
                ret = another;
            }
        }
        return ret;
    }

    public Item random() {
        if(probs.isEmpty()) {
            // a treasury without categoryChance entries (or with an empty
            // probabilities block) cannot roll a category - mint gold instead
            // of crashing on Random.chances over an empty array
            // (Crashlytics a9c92c38: Shopkeeper interact -> generateNewItem)
            ModError.doReport("Treasury", new Exception("no category chances in the treasury json, every roll yields gold"));
            return ItemFactory.itemByName(ItemFactory.GOLD);
        }
        int categoryIndex = Random.chances(probs);
        String categoryName = names.get(categoryIndex);

        return random(categoryName);
    }

    public boolean isForbidden(@NotNull String itemClass) {
        if(forbidden.contains(itemClass)) {
            return true;
        }

        if(itemToCategory.containsKey(itemClass)) {
            return forbidden.contains(itemToCategory.get(itemClass));
        }

        return false;
    }

    public Item check(@NotNull Item item) {
        if(isForbidden(item.getEntityKind())) {
            GLog.debug("Forbidden item: %s",item.getEntityKind());
            // price 0 (unsellable items) must not mint an empty Gold - a
            // zero-quantity item is invalid and would strand a ghost heap
            return ItemFactory.itemByName(ItemFactory.GOLD).quantity(Math.max(1, item.price()));
        }
        return item;
    }

    public Item random(@NotNull Category category){
        if(!names.contains(category.name())) {
            return randomItem(ItemFactory.GOLD);
        }
        return random(category.name());
    }

    private Item randomItem(String itemName) {
        return check(ItemFactory.itemByName(itemName).random());
    }

    @LuaInterface
    public Item random(String categoryOrItem) {

        if(forbidden.contains(categoryOrItem)) {
            GLog.debug("Forbidden category or item: %s",categoryOrItem);
            return ItemFactory.itemByName(ItemFactory.GOLD);
        }

        if(!names.contains(categoryOrItem) && !ItemFactory.isValidItemClass(categoryOrItem)) {
            // neither a category of this treasury nor a known item kind -
            // itemByName would ModError through its CustomItem tail (observed:
            // SpiderEgg random("SEED") on a level whose treasury has no SEED
            // category). Gold is the universal fallback.
            EventCollector.logException(new Exception(
                    "Treasury.random: unknown category or item \"" + categoryOrItem + "\", yielding gold"));
            return ItemFactory.itemByName(ItemFactory.GOLD);
        }

        for(int i = 0;i<names.size();++i) {
            if(names.get(i).equals(categoryOrItem)) {
                if(decayFactor > 0) { // a missing/zero decayFactor must not NaN the probs out
                    probs.set(i,probs.get(i)/decayFactor);
                }
                CategoryItems category = items.get(i);

                if(category.probs.isEmpty()) {
                    return ItemFactory.itemByName(ItemFactory.GOLD);
                }

                int itemIndex = Random.chances(category.probs);
                String itemName = category.names.get(itemIndex);
                return randomItem(itemName);
            }
        }

        return randomItem(categoryOrItem);
    }

    @SneakyThrows
    public Item random(Class<? extends Item> cl) {
        return check(cl.newInstance().random());
    }

    public void forbid(String itemOrCat) {
        forbidden.add(itemOrCat);

        for(int i = 0;i<names.size();++i) {
            if(names.get(i).equals(itemOrCat)) {
                CategoryItems category = items.get(i);
                forbidden.addAll(category.names);
                return;
            }
        }
    }

    public static Item weaponOrArmorPrize(int level) {
        Item prize = getLevelTreasury().random( Random.oneOf(
                Category.WEAPON,
                Category.ARMOR
        ) );

        for (int i=0; i < level; i++) {
            Item another = getLevelTreasury().random( Random.oneOf(
                    Category.WEAPON,
                    Category.ARMOR
            ) );
            if (another.level() > prize.level()) {
                prize = another;
            }
        }
        return prize;
    }
}
