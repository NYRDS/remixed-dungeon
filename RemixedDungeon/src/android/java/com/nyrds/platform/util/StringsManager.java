package com.nyrds.platform.util;

import android.annotation.SuppressLint;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;
import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.app.RemixedDungeonApp;
import com.nyrds.platform.game.Game;
import com.nyrds.util.ModError;
import com.nyrds.util.ModdingMode;
import com.nyrds.util.Util;
import com.watabou.pixeldungeon.utils.GLog;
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
import org.jetbrains.annotations.NotNull;
import org.json.JSONArray;
import org.json.JSONException;

@LuaInterface
public class StringsManager {

	@SuppressLint("UseSparseArrays")
	@NotNull
	private static final Map<Integer, String>   stringMap  = new HashMap<>();
	@SuppressLint("UseSparseArrays")
	@NotNull
	private static final Map<Integer, String[]> stringsMap = new HashMap<>();

	private static final Map<String, String>   sStringMap  = new HashMap<>();
	private static final Map<String, String[]> sStringsMap = new HashMap<>();

	private static final Map<String, Integer> keyToInt = new HashMap<>();

	// bd 8hcd: the format-spec auto-quote used to run as a fresh
	// Pattern.compile + full-string scan on EVERY getVar/getVars call
	// (~40MB of regex churn per 8min gameplay session). Precompiled, and
	// pre-applied at parse time: the maps hold the quoted form. The
	// Resource-backed fallbacks (no parse stage) cache their processed
	// values per id instead, cleared with the string tables.
	private static final Pattern FORMAT_SPEC =
			Pattern.compile("(?<!\\\")(%(\\d+\\$)?[-+ 0-9.,#()]*[doxXfFeEgGaA])");

	private static String quoteFormatSpecs(String value) {
		return FORMAT_SPEC.matcher(value).replaceAll("\"$1\"");
	}

	private static final Map<Integer, String> resourceStringCache = new HashMap<>();
	private static final Map<Integer, String[]> resourceArrayCache = new HashMap<>();

    private static final Set<String> nonModdable = new HashSet<>();


    public static final Set<String> missingStrings = new HashSet<>();

	static {
		addMappingForClass(R.string.class);
		addMappingForClass(R.array.class);

		nonModdable.add("easyModeAdUnitId");
		nonModdable.add("saveLoadAdUnitId");
		nonModdable.add("iapKey");
		nonModdable.add("ownSignature");
		nonModdable.add("appodealRewardAdUnitId");
		nonModdable.add("admob_publisher_id");
		nonModdable.add("admob_app_id");
		nonModdable.add("fabric_api_key");
		nonModdable.add("pollfish_key");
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
		sStringsMap.clear();
		resourceStringCache.clear();
		resourceArrayCache.clear();
	}

	@SneakyThrows
	private static void parseStrings(String resource) {
		String line = Utils.EMPTY_STRING;

		try {
			InputStream fis = ModdingMode.getInputStream(resource);
			InputStreamReader isr = new InputStreamReader(fis, StandardCharsets.UTF_8);
			BufferedReader br = new BufferedReader(isr);

			while ((line = br.readLine()) != null) {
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

					sStringsMap.put(keyString, quotedValues);
				}
			}
			br.close();
		} catch (JSONException e) {
			Game.toast("malformed json: [%s] in [%s] ignored ", line, resource);
		} catch (ModError ignored) {
        }
	}

	private static Locale userSelectedLocale;

	private static void ensureCorrectLocale() {
		if(userSelectedLocale==null) {
			return;
		}

		Configuration config = getResources().getConfiguration();

		if(!getResources().getConfiguration().locale.equals(userSelectedLocale)) {
			if(Util.isDebug()){
				GLog.i("Locale is messed up! Restoring");
			}
			config.locale = userSelectedLocale;
			getResources().updateConfiguration(config,
					getResources().getDisplayMetrics());
		}
	}

	public static void useLocale(Locale locale, String lang) {
		userSelectedLocale = locale;

		Configuration config = getResources().getConfiguration();

		GLog.i("context locale: %s -> %s", config.locale, locale);

		if(Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN_MR1) {
			config.locale = locale;
		} else {
			config.setLocale(locale);
		}
		getResources().updateConfiguration(config,
				getResources().getDisplayMetrics());

		clearModStrings();

		String modStrings = Utils.format("strings_%s.json", lang);

		if (ModdingMode.isResourceExistInMod(modStrings)) {
			parseStrings(modStrings);
		} else if (ModdingMode.isResourceExistInMod("strings_en.json")) {
			parseStrings("strings_en.json");
		}
	}

	public static String getVar(int id) {
		String value = stringMap.get(id);
		if (value != null) {
			return value;
		}

		String cached = resourceStringCache.get(id);
		if (cached != null) {
			return cached;
		}

		try {
			ensureCorrectLocale();
			String processed = quoteFormatSpecs(getResources().getString(id));
			resourceStringCache.put(id, processed);
			return processed;
		} catch (Resources.NotFoundException notFound) {
			GLog.w("resource not found: %s", notFound.getMessage());
		}
		return Utils.EMPTY_STRING;
	}

	public static String @NotNull [] getVars(int id) {
		String[] cached = resourceArrayCache.get(id);
		if (cached != null) {
			return cached.clone();
		}

		String[] baseArray = getResources().getStringArray(id);
		String[] modStrings = stringsMap.get(id);

		String[] result;
		if(modStrings == null || baseArray.length > modStrings.length) {
			ensureCorrectLocale();
			String[] processed = new String[baseArray.length];
			for (int i = 0; i < baseArray.length; i++) {
				processed[i] = quoteFormatSpecs(baseArray[i]);
			}
			result = processed;
		} else {
			result = modStrings.clone();
		}
		resourceArrayCache.put(id, result);
		return result.clone();
	}

	public static String getVar(String id) {
		if(nonModdable.contains(id)) {
			return Utils.EMPTY_STRING;
		}

		String value = sStringMap.get(id);
		if (value != null) {
			return value;
		}

		if(keyToInt.containsKey(id)) {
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

		if(keyToInt.containsKey(id)) {
			baseStrings =  getVars(keyToInt.get(id));
		}

		if(baseStrings.length > modStrings.length) {
			return baseStrings;
		}

		// pre-quoted at parse time; still a fresh array per call
		return modStrings.clone();
	}

	public static Resources getResources() {
		return RemixedDungeonApp.getContext().getResources();
	}
}
