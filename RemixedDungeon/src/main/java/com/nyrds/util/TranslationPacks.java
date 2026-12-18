package com.nyrds.util;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.storage.FileSystem;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Utils;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.json.JSONObject;

/**
 * Translation packs are ordinary mod layers whose payload is a strings
 * table: a mod dir providing {@code strings_<lang>.json} (optionally with a
 * fonts/ dir) that is stacked BELOW content layers. Languages with full
 * built-in localization ("en", "ru") never get a pack layer; every other
 * selectable language rides the same multilayer resource search as mods.
 *
 * A dir counts as a translation pack when it carries a translation.json
 * marker or when it has a strings_XX.json but no scripts/ - the marker is
 * written on activation so packs assembled by hand stay recognisable.
 */
@LuaInterface
public class TranslationPacks {

    // languages that ship fully localized - never layered
    private static final List<String> builtinLanguages = List.of("en", "ru");

    public static boolean isBuiltinLanguage(@NotNull String lang) {
        return builtinLanguages.contains(lang);
    }

    // marker file schema: {"lang": "de"}
    public static final String MARKER = "translation.json";

    public static boolean isTranslationPack(@NotNull File modDir) {
        if (new File(modDir, MARKER).exists()) {
            return true;
        }
        // conservative heuristic for foreign packs: a strings table for a
        // non-builtin language and none of the content-catalog dirs. Content
        // mods legitimately ship strings_en/ru.json (own names) and sound/
        // hero dirs - those must never be stripped from a stack.
        if (new File(modDir, "scripts").exists()) {
            return false;
        }
        String[] files = modDir.list();
        if (files == null) {
            return false;
        }
        boolean foreignStrings = false;
        for (String f : files) {
            if (f.startsWith("strings_") && f.endsWith(".json")) {
                String code = f.substring("strings_".length(), f.length() - ".json".length());
                if (!builtinLanguages.contains(code)) {
                    foreignStrings = true;
                }
            }
        }
        if (!foreignStrings) {
            return false;
        }
        for (String content : new String[]{"mobsDesc", "itemsDesc", "levelsDesc",
                "heroesDesc", "sound", "hero", "hero_modern", "modsDesc", "plantsDesc"}) {
            if (new File(modDir, content).exists()) {
                return false;
            }
        }
        return true;
    }

    public static String packLanguage(@NotNull File modDir) {
        File markerFile = new File(modDir, MARKER);
        JSONObject marker = markerFile.exists() ? JsonHelper.readJsonFromFile(markerFile) : new JSONObject();
        String lang = marker.optString("lang", Utils.EMPTY_STRING);
        if (!lang.isEmpty()) {
            return lang;
        }
        // fall back to the strings_XX.json payload - a foreign-language table
        // names the pack; en/ru tables alone say nothing about the language
        String[] files = modDir.list();
        if (files != null) {
            for (String f : files) {
                if (f.startsWith("strings_") && f.endsWith(".json")) {
                    String candidate = f.substring("strings_".length(), f.length() - ".json".length());
                    if (!builtinLanguages.contains(candidate)) {
                        return candidate;
                    }
                }
            }
        }
        return Utils.EMPTY_STRING;
    }

    /**
     * All installed pack dirs whose payload matches {@code lang}.
     */
    @NotNull
    public static List<String> installedPacksFor(@NotNull String lang) {
        List<String> ret = new ArrayList<>();
        for (File dir : FileSystem.listExternalStorage()) {
            if (!dir.isDirectory() || !isTranslationPack(dir)) {
                continue;
            }
            if (packLanguage(dir).equals(lang)) {
                ret.add(dir.getName());
            }
        }
        return ret;
    }

    public static boolean hasPackFor(@NotNull String lang) {
        return !installedPacksFor(lang).isEmpty();
    }

    /**
     * Marks {@code packName} as a pack for {@code lang} (idempotent) and
     * returns true when the dir exists.
     */
    public static boolean markAsPack(@NotNull String packName, @NotNull String lang) {
        File dir = FileSystem.getExternalStorageFile(packName);
        if (!dir.isDirectory()) {
            return false;
        }
        JSONObject marker = new JSONObject();
        try (java.io.FileOutputStream out = new FileOutputStream(new File(dir, MARKER))) {
            marker.put("lang", lang);
            out.write(marker.toString(2).getBytes());
        } catch (Exception e) {
            EventCollector.logException(e);
            return false;
        }
        return true;
    }

    /**
     * Applies a language switch through the picker. Built-in languages and
     * languages with an installed pack switch immediately; a language with no
     * pack does not change anything (the caller offers the load dialog).
     */
    public static boolean selectLanguage(@NotNull String lang) {
        if (!isBuiltinLanguage(lang) && !hasPackFor(lang)) {
            return false;
        }
        // picker intent: re-stack packs even when the language pref is
        // already this one (boot in language X, pack installed afterwards)
        syncActive(lang);
        GamePreferences.uiLanguage(lang);
        return true;
    }

    /**
     * Rebuilds the stack for {@code lang}: stale translation layers are
     * removed, the first installed pack for a non-builtin language is stacked
     * at the bottom (above the base game, below every content layer). Returns
     * true when the stack changed.
     */
    public static boolean syncActive(@NotNull String lang) {
        List<String> stack = new ArrayList<>(ModdingBase.activeMods());

        // drop dead layers (pack dir deleted underneath a running stack) and
        // stale translation packs
        stack.removeIf(layer -> {
            File layerDir = FileSystem.getExternalStorageFile(layer);
            return !layerDir.isDirectory() || isTranslationPack(layerDir);
        });

        if (!isBuiltinLanguage(lang)) {
            for (String pack : installedPacksFor(lang)) {
                if (!stack.contains(pack)) {
                    stack.add(pack);
                }
                break; // one pack per language, first found wins
            }
        }

        String joined = String.join("|", stack);
        if (joined.equals(GamePreferences.activeMods())) {
            return false;
        }

        GamePreferences.activeMods(joined.isEmpty() ? ModdingBase.REMIXED : joined);
        return true;
    }
}
