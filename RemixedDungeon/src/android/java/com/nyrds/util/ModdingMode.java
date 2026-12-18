package com.nyrds.util;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.game.RemixedDungeon;
import com.nyrds.platform.gfx.BitmapData;
import com.nyrds.platform.storage.Assets;
import com.nyrds.platform.storage.FileSystem;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Utils;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FilenameFilter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.SneakyThrows;
import org.jetbrains.annotations.NotNull;
import org.json.JSONObject;


public class ModdingMode extends ModdingBase{
	public static boolean useRetroHeroSprites = false;

	private static final Set<String> pathsChecked = new HashSet<>();
	private static final Map<String, Boolean> assetsExistenceCache = new HashMap<>();

	private static final Map<String, String> resourcesRemap = new HashMap<>();

	private static final Map<String, String> rewardVideoIds = new HashMap<>();
	private static final Map<String, String> interstitialIds = new HashMap<>();

	static {
		rewardVideoIds.put(THE_EPIC_DUNGEON, "R-M-7590884-4");
		rewardVideoIds.put(REMIXED_RPG, "R-M-7590884-5");

		interstitialIds.put(THE_EPIC_DUNGEON, "R-M-7590884-6");
		interstitialIds.put(REMIXED_RPG, "R-M-7590884-7");
	}


	static private boolean mTextRenderingMode = false;

	/**
	 * Activates a mod stack. {@code mod} is a single mod name or a "|"-joined
	 * list, highest priority first (e.g. "Remixed RPG|HiFi DLC"). Entries whose
	 * directory does not exist are dropped with a warning; if none survive the
	 * game stays on the base game. Kept the single-arg single-mod name for
	 * compat with the ~dozen launchers calling it.
	 */
	public static void selectMod(String mod) {
		try {
			useRetroHeroSprites = false;

			assetsExistenceCache.clear();

			List<String> layers = new ArrayList<>();
			for (String part : mod.split("\\|")) {
				String layer = part.trim();
				if (layer.isEmpty() || layer.equals(ModdingMode.REMIXED)) {
					continue;
				}
				File modPath = FileSystem.getExternalStorageFile(layer);
				if (modPath.exists() && modPath.isDirectory()) {
					layers.add(layer);
				} else {
					GLog.w("mod layer missing, dropped: %s", layer);
				}
			}

			ModdingBase.setModStack(layers);

			if(!ModdingBase.activeMod().equals(ModdingMode.REMIXED)) {
				useRetroHeroSprites = hasRetroSpriteOverrides() && !hasModernHeroSpriteOverrides();
			}
		} catch (Exception e) {
			EventCollector.logException(e);
			ModdingBase.setModStack(Collections.emptyList());
		}
	}

	/**
	 * Checks if the active mod provides retro hero sprite overrides.
	 * Returns true if the mod has any PNG files under the "hero/" directory (recursive).
	 */
	public static boolean hasRetroSpriteOverrides() {
		if (ModdingBase.activeMod().equals(REMIXED)) {
			return false;
		}
		List<String> pngFiles = listResources("hero", (dir, name) -> name.toLowerCase().endsWith(".png"));
		return !pngFiles.isEmpty();
	}

	/**
	 * Checks if the active mod provides modern hero sprite overrides.
	 */
	public static boolean hasModernHeroSpriteOverrides() {
		if (ModdingBase.activeMod().equals(REMIXED)) {
			return false;
		}
		return isResourceExistInMod("hero_modern/");
	}

	public static int activeModVersion() {
		if (ModdingBase.activeMod().equals(ModdingMode.REMIXED)) {
			return GameLoop.versionCode;
		}

		JSONObject version = JsonHelper.tryReadJsonFromAssets("version.json");
		return version.optInt("version");
	}

	public static String getSoundById(String id) {

		String candidate = id + ".ogg";

		if(ModdingMode.isResourceExistInMod(candidate)) {
			return candidate;
		}

		candidate = id + ".mp3";

		if(ModdingMode.isResourceExistInMod(candidate)) {
			return candidate;
		}

		candidate = id + ".ogg";

		if(ModdingMode.isAssetExist(candidate)) {
			return candidate;
		}

		candidate = id + ".mp3";
		if(ModdingMode.isAssetExist(candidate)) {
			return candidate;
		}

		if(id.contains(".mp3")) {
			return getSoundById(id.replace(".mp3",""));
		}

		if(id.contains(".ogg")) {
			return getSoundById(id.replace(".ogg",""));
		}

		return Utils.EMPTY_STRING;
	}

	public static boolean isSoundExists(String id) {
		String resourceId = "sound/"+id;
		String foundId = getSoundById(resourceId);
		GLog.debug("sound: %s -> %s", id, foundId);
		return !foundId.isEmpty();
	}

	public static boolean isAssetExist(String resName) {
		Boolean isExist = assetsExistenceCache.get(resName);

		if(isExist != null) {
			return isExist;
		}

		boolean res = Assets.isAssetExits(resName);
		assetsExistenceCache.put(resName, res);
		return res;
	}

	public static boolean isResourceExists(String resName) {
		return isAssetExist(resName) || isResourceExistInMod(resName);
	}

	// first active layer providing the file, top of the stack wins
	public static boolean isResourceExistInMod(String resName) {
		for (String mod : ModdingBase.activeMods()) {
			if (FileSystem.getExternalStorageFile(mod + "/" + resName).exists()) {
				return true;
			}
		}
		return false;
	}

	@NotNull
	public static List<String> listResources(String path, FilenameFilter filter) {
        pathsChecked.clear();

	    var list = _listResources(path, filter);

		for (int i = 0;i<list.size();++i) {
			list.set(i,list.get(i).replaceFirst(path+"/",""));
		}

		return list;
	}

	@SneakyThrows
	@NotNull
	private static List<String> _listResources(String path, FilenameFilter filter) {
		if(pathsChecked.contains(path)) {
			return new ArrayList<>();
		}

		pathsChecked.add(path);

		Set<String> resList = new HashSet<>();

		String[] fullList = Assets.listAssets(path);

		collectResources(path, filter, resList, fullList);

		if(inMod()) {
			for (String mod : ModdingBase.activeMods()) {
				String resourcesPath = mod + "/" + path;
				if(FileSystem.getExternalStorageFile(resourcesPath).exists()) {
					String[] modList = FileSystem.getExternalStorageFile(resourcesPath).list();
					collectResources(path, filter, resList, modList);
				}
			}
		}

		return Arrays.asList(resList.toArray(new String[0]));
	}

	private static void collectResources(String path, FilenameFilter filter, Set<String> resList, String[] fullList) {
		if(fullList==null) {
			return;
		}
		for(String resource : fullList) {
			if(filter.accept(null, resource)) {
				resList.add(path+"/"+resource);
			} else {
				resList.addAll(_listResources(path+"/"+resource,filter));
			}
		}
	}

	public static boolean isResourceExist(String resName) {
		if (isResourceExistInMod(resName)) {
			return true;
		} else {
			return isAssetExist(resName);
		}
	}

	public static File getFile(String resName) {
		if (!ModdingBase.activeMod().equals(REMIXED)) {
			return FileSystem.getExternalStorageFile(ModdingBase.activeMod() + "/" + resName);
		}
		return null;
	}

	public static String getResource(String resName) {

		StringBuilder resource = new StringBuilder();

		try(BufferedReader reader = new BufferedReader(new InputStreamReader(getInputStream(resName)))) {
			String line = reader.readLine();

			while (line != null) {
				resource.append(line);
				line = reader.readLine();
			}
		} catch (IOException | SecurityException e) {
			EventCollector.logException(e, resName);
		}

		return resource.toString();
	}

	public static @NotNull InputStream getInputStreamBuiltIn(String resName) {
		try {
			if(resourcesRemap.containsKey(resName)) {
				resName = resourcesRemap.get(resName);
			}

			return Assets.getStream(resName);
		} catch (IOException | SecurityException e) {
			throw new ModError("Missing file: "+resName + " in Remixed",e);
		}
	}

	public static @NotNull InputStream getInputStream(String resName) {
		try {
			if (isModdingAllowed(resName)) {
				for (String mod : ModdingBase.activeMods()) {
					File file = FileSystem.getExternalStorageFile(mod + "/" + resName);
					if (file.exists()) {
						return new FileInputStream(file);
					}
				}
			}

			return getInputStreamBuiltIn(resName);
		} catch (IOException | SecurityException | ModError e) {
			throw new ModError("Missing file: " + resName + " in: " + activeMod() + " " + activeModVersion(),e);
		}
	}

	private static boolean isModdingAllowed(@NotNull String resName) {

		if(resName.startsWith("scripts/services")) {
			return false;
		}

		return trustedMod() || !(resName.contains("accessories") || resName.contains("banners"));
	}

	public static void setClassicTextRenderingMode(boolean val) {
		mTextRenderingMode = val;
	}

	public static boolean getClassicTextRenderingMode() {
		return mTextRenderingMode;
	}

	public static RuntimeException modException(Exception e) {
		return new ModError(mActiveMod,e);
	}

	public static RuntimeException modException(String s, Exception e) {
		return new ModError(mActiveMod + ":" + s, e);
	}

	@SneakyThrows
	public static @NotNull BitmapData getBitmapData(Object src) {
		if (src instanceof String) {
			String resName = (String) src;

			BitmapData modAsset = BitmapData.decodeStream(getInputStream(resName));

			if(modAsset.bmp==null) {
				throw new ModError("Bad bitmap: "+ resName);
			}

			if(sizeAgnosticFiles.contains(resName)) {
				return modAsset;
			}

			// true only when the decode above came from a mod dir;
			// otherwise it already IS the builtin asset and re-decoding
			// the same file just to compare pixel areas is pure waste
			boolean decodedFromMod = !ModdingBase.activeMod().equals(REMIXED) && isModdingAllowed(resName)
					&& isResourceExistInMod(resName);

			if(decodedFromMod && isAssetExist(resName)) {
				BitmapData baseAsset = BitmapData.decodeStream(getInputStreamBuiltIn(resName));

				if(baseAsset.bmp==null) {
					throw new ModError("Bad builtin bitmap: "+ resName);
				}

				if (modAsset.getHeight() * modAsset.getWidth() < baseAsset.getWidth() * baseAsset.getHeight()) {
					RemixedDungeon.toast("%s image in %s smaller than in Remixed, using base version", resName, activeMod());
					// the unused decode is a native Gdx2DPixmap with no finalizer -
					// dropping it here leaks w*h*4 bytes per texture per scene switch
					modAsset.dispose();
					return baseAsset;
				}

				// same for the mod copy when the base version wins or matches
				baseAsset.dispose();
			}

			return modAsset;
		} else if (src instanceof BitmapData) {
			return (BitmapData) src;
		}

		throw new ModError("Bad resource source for Bitmap "+ src.getClass().getName());
	}
}
