package com.nyrds.platform.util;


import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.util.ModdingMode;
import com.watabou.pixeldungeon.utils.Utils;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.SneakyThrows;
import org.apache.commons.io.input.BOMInputStream;
import org.jetbrains.annotations.NotNull;
import org.json.JSONArray;
import org.json.JSONException;

@LuaInterface
public class StringsManager {

    @NotNull
    private static final Map<Integer, String> stringMap = new HashMap<>();

    @NotNull
    private static final Map<Integer, String[]> stringsMap = new HashMap<>();

    private static final Map<String, String> sStringMap = new HashMap<>();
    // the string ids the CURRENT locale (or a mod) defines itself - not the
    // ones strings_en.json filled in as a fallback (bd mu2f): a stored form
    // the locale never wrote must read as absent, not as the English text
    private static final Set<String> localKeys = new HashSet<>();
    private static boolean trackLocal;

    /**
     * Whether the current locale defines {@code id} itself. false means the
     * value {@link #getVar(String)} returns for it is the English fallback.
     */
    public static boolean hasLocalString(String id) {
        return localKeys.contains(id);
    }
    private static final Map<String, String[]> sStringsMap = new HashMap<>();

    private static final Map<String, Integer> keyToInt = new HashMap<>();

    // bd 8hcd: the format-spec auto-quote used to run as a fresh
    // Pattern.compile + full-string scan on EVERY getVar/getVars call
    // (~40MB of regex churn per 8min gameplay session). Precompiled, and
    // pre-applied at parse time: the maps hold the quoted form. sStringsMap
    // intentionally keeps the RAW form - getVars(String) has always returned
    // its arrays unprocessed, and allChars keeps the raw chars (font
    // coverage must not grow a '"' glyph).
    private static final Pattern FORMAT_SPEC =
            Pattern.compile("(?<!\\\")(%(\\d+\\$)?[-+ 0-9.,#()]*[doxXfFeEgGaA])");

    private static String quoteFormatSpecs(String value) {
        return FORMAT_SPEC.matcher(value).replaceAll("\"$1\"");
    }

    public static Set<String> missingStrings = new HashSet<>();

    static {
        addMappingForClass(R.string.class);
        addMappingForClass(R.array.class);
    }

    @SneakyThrows
    private static void addMappingForClass(@NotNull Class<?> clazz) {
        for (Field f : clazz.getDeclaredFields()) {
            if (f.isSynthetic()) {
                continue;
            }
            int key = f.getInt(null);
            String name = f.getName();

            keyToInt.put(name, key);
        }
    }

    private static void clearModStrings() {
        stringMap.clear();
        stringsMap.clear();

        sStringMap.clear();
        localKeys.clear();
        sStringsMap.clear();
        allChars.clear();
        valueToKey = null;
    }

    // ---- text metrics (UiAudit / TextMetricsDump) ----

    // every string key: the R.string names plus any mod-layer key
    public static Set<String> keys() {
        Set<String> ret = new HashSet<>(keyToInt.keySet());
        ret.addAll(sStringMap.keySet());
        return ret;
    }

    // the reverse index behind keyOf(): current value -> key
    private static Map<String, String> valueToKey;

    // the key whose current value is exactly this text, or null. Quotes are
    // ignored on both sides: getVar auto-quotes format specs and the color
    // markup quotes are stripped before layout, so the text a live Text
    // carries is not byte-identical to the table value
    public static String keyOf(String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        if (valueToKey == null) {
            Map<String, String> index = new HashMap<>();
            for (String key : keys()) {
                String v = getVar(key);
                if (!v.isEmpty()) {
                    index.putIfAbsent(v.replace("\"", ""), key);
                }
            }
            valueToKey = index;
        }
        return valueToKey.get(value.replace("\"", ""));
    }

    @SneakyThrows
    private static void parseStrings(String resource) {
        PUtil.slog("Strings", "Parsing Strings from " + resource);
        InputStream fis = ModdingMode.getInputMergedInputStream(resource);
        InputStreamReader isr = new InputStreamReader(new BOMInputStream(fis), StandardCharsets.UTF_8);
        BufferedReader br = new BufferedReader(isr);

        String line;

        while ((line = br.readLine()) != null) {
            try {
                JSONArray entry = new JSONArray(line);

                String keyString = entry.getString(0);
                Integer key = keyToInt.get(keyString);

                if (entry.length() == 2) {
                    String value = entry.getString(1);
                    String quoted = quoteFormatSpecs(value);

                    if (key != null) {
                        stringMap.put(key, quoted);
                    }

                    sStringMap.put(keyString, quoted);
            if (trackLocal) {
                localKeys.add(keyString);
            }

                    for (char c : value.toCharArray()) {
                        allChars.add(c);
                    }
                }

                if (entry.length() > 2) {
                    String[] values = new String[entry.length() - 1];
                    String[] quotedValues = new String[values.length];
                    for (int i = 1; i < entry.length(); i++) {
                        values[i - 1] = entry.getString(i);
                        quotedValues[i - 1] = quoteFormatSpecs(values[i - 1]);
                    }

                    if (key != null) {
                        stringsMap.put(key, quotedValues);
                    }

                    sStringsMap.put(keyString, values);
            if (trackLocal) {
                localKeys.add(keyString);
            }

                    for (String s : values) {
                        for (char c : s.toCharArray()) {
                            allChars.add(c);
                        }
                    }
                }
            } catch (JSONException e) {

                PUtil.slog("linw", "bad json("+ e.getMessage() + ") in:" + line);
            }
        }
        br.close();
    }

    public static final Set<Character> allChars = new HashSet<>();

    // the enabled UI-language names (beta.8 parity, 18 entries) - keep in
    // sync with scripts/windows/wndSettings.lua (windows r2 s6 moved the
    // settings window to lua; this desktop font-coverage set stays java)
    private static final String[] langNames = {"English",
            "Русский", "Français", "Polski", "Español", "한국말", "Português brasileiro", "Italiano", "Deutsch", "简体中文","繁體中文", "Türkçe", "Украї́нська","Bahasa Melayu","Magyar Nyelv","Bahasa Indonesia","Ελληνικά","日本語"};

    public static String getAllCharsAsString() {
        for (String lang : langNames) {
            for (char c : lang.toCharArray()) {
                allChars.add(c);
            }
        }

        StringBuilder sb = new StringBuilder();
        for (Character c : allChars) {
            sb.append(c);
        }

        return sb.toString();
    }


    public static void useLocale(Locale ignoredLocale, String lang) {
        clearModStrings();

        if(!lang.equals("en")) {
            trackLocal = false;
            parseStrings("strings_en.json");
        }

        String modStrings = Utils.format("strings_%s.json", lang);

        trackLocal = true;
        parseStrings(modStrings);
    }

    public static String getVar(int id) {
        String value = stringMap.get(id);
        if (value != null) {
            return value;
        }

        return Utils.EMPTY_STRING;
    }

    public static String @NotNull [] getVars(int id) {
        // pre-quoted at parse time; still a fresh array per call
        String[] modStrings = stringsMap.get(id);
        if (modStrings == null) {
            return Utils.EMPTY_STRING_ARRAY;
        }

        return modStrings.clone();
    }

    public static String getVar(String id) {
        String value = sStringMap.get(id);
        if (value != null) {
            return value;
        }

        if (keyToInt.containsKey(id)) {
            return getVar(keyToInt.get(id));
        }

        return Utils.EMPTY_STRING;
    }


    public static String maybeId(String maybeId, int index) {
        String[] ret = getVars(maybeId);
        if (ret.length > index) {
            missingStrings.add(maybeId);
            return ret[index];
        }
        return Utils.format("%s[%d]", maybeId, index);
    }

    public static String maybeId(String maybeId) {

        String ret = getVar(maybeId);
        if (ret.isEmpty()) {
            missingStrings.add(maybeId);
            return maybeId;
        }
        return ret;
    }

    public static String @NotNull [] getVars(String id) {
        String[] modStrings = Utils.EMPTY_STRING_ARRAY;
        String[] baseStrings = Utils.EMPTY_STRING_ARRAY;

        if (sStringsMap.containsKey(id)) {
            modStrings = sStringsMap.get(id);
        }

        if (keyToInt.containsKey(id)) {
            baseStrings = getVars(keyToInt.get(id));
        }

        if (baseStrings.length > modStrings.length) {
            return baseStrings;
        }

        return modStrings;
    }
}
