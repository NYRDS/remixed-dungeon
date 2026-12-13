package com.nyrds.pixeldungeon.items.common;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.mobs.common.MobFactory;
import com.nyrds.pixeldungeon.windows.ScriptedWindow;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.storage.FileSystem;
import com.nyrds.platform.util.TrackedRuntimeException;
import com.nyrds.util.JsonHelper;
import com.nyrds.util.ModdingBase;
import com.watabou.noosa.Image;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.sprites.ItemSprite;
import com.watabou.pixeldungeon.ui.Window;
import com.watabou.pixeldungeon.utils.Utils;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import lombok.SneakyThrows;
import org.jetbrains.annotations.NotNull;
import org.json.JSONObject;

/**
 * Created by mike on 30.04.2017.
 * This file is part of Remixed Pixel Dungeon.
 */

public class Library {
    public static final String ITEM = "item";
    public static final String MOB = "mob";

    private static Map<String, Map<String, Integer>> mKnowledgeLevel = new HashMap<>();

    private final static String LIBRARY_FILE = "library.json";
    private static boolean saveNeeded = false;

    static {
        loadLibrary();
    }

    @SneakyThrows
    public static void saveLibrary() {
        byte[] data = saveLibraryBytes();
        if (data == null) {
            return;
        }
        OutputStream output = FileSystem.getOutputStream(getLibraryFile());
        output.write(data);
        output.close();
    }

    /**
     * Take the pending library state as save bytes (null when nothing changed).
     * The caller hands the bytes to SaveIO - the saveNeeded flag is cleared at
     * take time, so a change made while the write is in flight triggers the
     * next save. Runs under stepLock.
     */
    @SneakyThrows
    public static byte[] saveLibraryBytes() {
        if (!saveNeeded) {
            return null;
        }
        saveNeeded = false;
        JSONObject json = knowledgeMapToJson(mKnowledgeLevel);
        return json.toString(2).getBytes();
    }

    @Deprecated
    private static void loadOldLibrary() {
        try {
            if (FileSystem.getInternalStorageFile(LIBRARY_FILE).exists()) {
                JSONObject json = JsonHelper.readJsonFromStream(FileSystem.getInputStream(LIBRARY_FILE), LIBRARY_FILE);
                mKnowledgeLevel = jsonToKnowledgeMap(json);
            }
        } catch (Exception e) {
            EventCollector.logException(e, "library restore failed");
        }
    }

    private static void loadLibrary() {
        mKnowledgeLevel = new HashMap<>();
        try {
            String libraryFile = getLibraryFile();
            if (FileSystem.getInternalStorageFile(libraryFile).exists()) {
                JSONObject json = JsonHelper.readJsonFromStream(FileSystem.getInputStream(libraryFile), libraryFile);
                mKnowledgeLevel = jsonToKnowledgeMap(json);
            }
        } catch (Exception e) {
            loadOldLibrary();
        }
    }

    @SneakyThrows
    private static JSONObject knowledgeMapToJson(Map<String, Map<String, Integer>> map) {
        JSONObject root = new JSONObject();
        for (Map.Entry<String, Map<String, Integer>> categoryEntry : map.entrySet()) {
            JSONObject categoryObj = new JSONObject();
            for (Map.Entry<String, Integer> itemEntry : categoryEntry.getValue().entrySet()) {
                categoryObj.put(itemEntry.getKey(), itemEntry.getValue());
            }
            root.put(categoryEntry.getKey(), categoryObj);
        }
        return root;
    }

    private static Map<String, Map<String, Integer>> jsonToKnowledgeMap(JSONObject json) {
        Map<String, Map<String, Integer>> map = new HashMap<>();
        Iterator<String> categoryKeys = json.keys();
        while (categoryKeys.hasNext()) {
            String category = categoryKeys.next();
            JSONObject categoryObj = json.optJSONObject(category);
            if (categoryObj != null) {
                Map<String, Integer> categoryMap = new HashMap<>();
                Iterator<String> itemKeys = categoryObj.keys();
                while (itemKeys.hasNext()) {
                    String item = itemKeys.next();
                    categoryMap.put(item, categoryObj.optInt(item, 0));
                }
                map.put(category, categoryMap);
            }
        }
        return map;
    }

    @LuaInterface
    static public void identify(String category, String clazz) {
        int knowledgeLevel = getKnowledgeLevel(category, clazz);

        if (knowledgeLevel < 10) {
            getCategory(category).put(clazz, knowledgeLevel + 1);
            saveNeeded = true;
        }
    }

    private static int getKnowledgeLevel(String category, String clazz) {
        int knowledgeLevel = 0;
        if (getCategory(category).containsKey(clazz)) {
            knowledgeLevel = getCategory(category).get(clazz);
        }
        return knowledgeLevel;
    }

    private static Map<String, Integer> getCategory(String category) {
        if (!mKnowledgeLevel.containsKey(category)) {
            mKnowledgeLevel.put(category, new HashMap<>());
        }
        return mKnowledgeLevel.get(category);
    }

    @LuaInterface
    public static Map<String, Integer> getKnowledgeMap(String category) {
        // defensive copy, not Collections.unmodifiableMap: the unmodifiable
        // wrapper is a private class, and luaj cannot reflect its methods on
        // JVMs that do not open java.util. Only the map's own methods are
        // lua-callable - iterating it (entrySet/keySet views) still lands on
        // private inner classes, use getKnowledgeIds for that.
        return new HashMap<>(getCategory(category));
    }

    /**
     * The identified kinds of a category, in no particular order - the
     * lua-safe way to walk the knowledge: String[] avoids the
     * private-inner-class reflection trap that entrySet()/keySet() views
     * hit on JVMs that do not open java.util.
     */
    @LuaInterface
    public static String[] getKnowledgeIds(String category) {
        return getCategory(category).keySet().toArray(new String[0]);
    }


    public static boolean isValidCategory(String category) {
        if (category.equals(ITEM)) {
            return true;
        }

        if (category.equals(MOB)) {
            return true;
        }

        return false;
    }

    @NotNull
    @LuaInterface
    public static EntryHeader infoHeader(String category, String clazz) {
        if (category.equals(ITEM)) {
            try {
                if (ItemFactory.isValidItemClass(clazz)) {
                    Item item = ItemFactory.itemByName(clazz);
                    return new EntryHeader(
                            Utils.capitalize(item.name()),
                            new ItemSprite(item));
                }
            } catch (Exception e) {
                EventCollector.logException(e, "Issue with item entry: " + clazz);
            }
        }

        if (category.equals(MOB)) {
            if (MobFactory.hasMob(clazz)) {
                Mob mob = MobFactory.mobByName(clazz);
                return new EntryHeader(
                        Utils.capitalize(mob.getName()),
                        mob.newSprite().avatar());
            }
        }

        return new EntryHeader(Utils.EMPTY_STRING, null);
    }

    @LuaInterface
    public static Window infoWindow(String category, String clazz) {
        if (category.equals(ITEM)) {
            return ScriptedWindow.show("infoItem", ItemFactory.itemByName(clazz));
        }

        if (category.equals(MOB)) {
            var mob = MobFactory.mobByName(clazz);
            return ScriptedWindow.show("charWnd", mob, mob);
        }
        throw new TrackedRuntimeException("unknown category: " + category);
    }

    public static String getLibraryFile() {
        return ModdingBase.activeMod() + "_" + LIBRARY_FILE;
    }

    public static class EntryHeader {
        public final String header;
        public final Image icon;

        public EntryHeader(String hdr, Image icn) {
            header = hdr;
            icon = icn;
        }
    }
}
