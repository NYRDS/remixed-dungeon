package com.nyrds.pixeldungeon.levels;

import com.nyrds.lua.LuaEngine;
import com.nyrds.platform.EventCollector;
import com.nyrds.pixeldungeon.ml.BuildConfig;
import com.nyrds.pixeldungeon.utils.DungeonGenerator;
import com.nyrds.util.JsonHelper;
import com.nyrds.util.ModdingMode;
import com.watabou.noosa.Gizmo;
import com.watabou.noosa.Scene;
import com.watabou.pixeldungeon.levels.CommonLevel;
import com.watabou.pixeldungeon.levels.Terrain;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.utils.Bundle;

import org.json.JSONObject;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;

import lombok.val;

/**
 * Created by mike on 13.11.2016.
 */

public abstract class CustomLevel extends CommonLevel {

	@NotNull
	protected JSONObject mLevelDesc = new JSONObject();

	@Nullable
	protected String     mDescFile;

	private final String DESC_FILE = "descFile";

	// --- kind-script plumbing (bd 0p9e, blobs pattern) -----------------------
	//
	// Built-in levels whose per-level surface moved to lua carry a kind script
	// scripts/levels/<Kind>.lua; the computational machinery (room layout
	// generation, Patch noise, terrain init) stays in the java chain. All
	// plumbing below is inert while module == null (Predesigned/Random/legacy
	// java levels keep their own paths).

	public static final String SCRIPT_DIR = "scripts/levels/";

	private static final String TAG_KIND   = "levelKind";
	private static final String TAG_SCRIPT = "levelScript";
	private static final String TAG_STATE  = "levelScriptState";

	// the stable kind tag ("SewerLevel", ...): class simple names died with
	// the level fold, and scripts (Skeleton.lua necro5 gate, Imp.lua
	// CityBossLevel gate, Pickaxe.lua) plus the story chapter map key off it
	@Nullable
	protected String levelKindTag;

	@Nullable
	private String scriptFile;

	@Nullable
	private transient LuaTable module;

	@Override
	public String levelKind() {
		return levelKindTag != null ? levelKindTag : super.levelKind();
	}

	private void initKindScript(@NotNull String kind) {
		levelKindTag = kind;
		String candidate = SCRIPT_DIR + kind;
		if (!ModdingMode.isResourceExist(candidate + ".lua")) {
			return; // non-scripted kind (legacy java classes, Predesigned, ...)
		}
		scriptFile = candidate;
		try {
			module = LuaEngine.require(scriptFile);
		} catch (Exception e) {
			throw ModdingMode.modException(e);
		}

		LuaValue colors = desc().rawget("colors");
		if (colors.istable()) {
			color1 = colors.rawget("top").optint(color1);
			color2 = colors.rawget("bottom").optint(color2);
		}

		int objectsKind = descInt("objectsKind", _objectsKind);
		_objectsKind = objectsKind;

		int viewDistance = descInt("viewDistance", -1);
		if (viewDistance > 0) {
			this.viewDistance = viewDistance;
		} else {
			// halls-style formula: shrinks with depth, floor 1
			int viewDistanceBase = descInt("viewDistanceBase", -1);
			if (viewDistanceBase > 0) {
				this.viewDistance = Math.max(viewDistanceBase - com.watabou.pixeldungeon.Dungeon.depth, 1);
			}
		}
	}

	// the kind's desc table (textures, patch params, visuals); empty outside
	// a script context
	@NotNull
	protected LuaTable desc() {
		LuaTable m = module;
		if (m == null) {
			return new LuaTable();
		}
		LuaValue d = m.rawget("desc");
		if (d.isfunction()) {
			LuaValue ret = d.call();
			if (ret.istable()) {
				return ret.checktable();
			}
		}
		return new LuaTable();
	}

	protected float descFloat(String key, float defVal) {
		return (float) desc().rawget(key).optdouble(defVal);
	}

	protected int descInt(String key, int defVal) {
		return desc().rawget(key).optint(defVal);
	}

	// call an optional kind-script hook with coerced args, returning the lua
	// result (NIL when the hook is absent)
	protected LuaValue callHook(String hook, Object... args) {
		LuaTable m = module;
		if (m == null) {
			return LuaValue.NIL;
		}
		LuaValue f = m.rawget(hook);
		if (!f.isfunction()) {
			return LuaValue.NIL;
		}
		LuaValue[] luaArgs = new LuaValue[args.length];
		for (int i = 0; i < args.length; i++) {
			luaArgs[i] = CoerceJavaToLua.coerce(args[i]);
		}
		return f.invoke(LuaValue.varargsOf(luaArgs)).arg1();
	}

	// call an optional kind-script hook with coerced args
	protected void runHook(String hook, Object... args) {
		callHook(hook, args);
	}

	@Override
	public void create(int w, int h) {
		if (levelKindTag == null) {
			initKindScript(DungeonGenerator.getLevelKind(levelId));
		}
		super.create(w, h);
	}

	@Override
	public boolean getProperty(String key, boolean defVal) {
		LuaValue v = desc().rawget(key);
		if (v.isboolean()) {
			return v.checkboolean();
		}
		return mLevelDesc.optBoolean(key, defVal);
	}

	@Override
	public float getProperty(String key, float defVal) {
		LuaValue v = desc().rawget(key);
		if (v.isnumber()) {
			return (float) v.checkdouble();
		}
		return (float) mLevelDesc.optDouble(key, defVal);
	}

	@Override
	public String getProperty(String key, String defVal) {
		LuaValue v = desc().rawget(key);
		if (v.isstring()) {
			return v.tojstring();
		}
		return mLevelDesc.optString(key, defVal);
	}

	// painter decisions ride the onDecorate hook; no java body is left here
	@Override
	protected void decorate() {
		runHook("onDecorate", this);
	}

	@Override
	public String tileName(int tile) {
		LuaTable m = module;
		if (m != null) {
			LuaValue f = m.rawget("tileName");
			if (f.isfunction()) {
				LuaValue ret = f.call(LuaValue.valueOf(tile));
				if (ret.isstring()) {
					return ret.tojstring();
				}
			}
		}
		return super.tileName(tile);
	}

	@Override
	public String tileDesc(int tile) {
		LuaTable m = module;
		if (m != null) {
			LuaValue f = m.rawget("tileDesc");
			if (f.isfunction()) {
				LuaValue ret = f.call(LuaValue.valueOf(tile));
				if (ret.isstring()) {
					return ret.tojstring();
				}
			}
		}
		return super.tileDesc(tile);
	}

	// visuals: desc-driven terrain->emitter map, replaces the per-level
	// addVisuals cell loops ("visuals": { WALL_DECO = "WaterSink" })
	@Override
	public void addVisuals(Scene scene) {
		super.addVisuals(scene);

		LuaValue visuals = desc().rawget("visuals");
		if (!visuals.istable()) {
			return;
		}

		LuaValue[] keys = visuals.checktable().keys();
		for (LuaValue key : keys) {
			String terrainName = key.tojstring();
			String emitterName = visuals.rawget(terrainName).tojstring();

			int terrain = terrainByName(terrainName);
			if (terrain < 0) {
				EventCollector.logException("unknown terrain in visuals: " + terrainName);
				continue;
			}

			Constructor<?> ctor;
			try {
				Class<?> emitter = Class.forName("com.nyrds.pixeldungeon.effects.emitters." + emitterName);
				ctor = emitter.getConstructor(int.class);
			} catch (Exception e) {
				EventCollector.logException("bad emitter in visuals: " + emitterName);
				continue;
			}

			for (int cell = 0; cell < getLength(); cell++) {
				if (map[cell] == terrain) {
					try {
						scene.add((Gizmo) ctor.newInstance(cell));
					} catch (Exception e) {
						EventCollector.logException(e);
					}
				}
			}
		}
	}

	private static int terrainByName(String name) {
		try {
			Field field = Terrain.class.getField(name);
			return field.getInt(null);
		} catch (Exception e) {
			return -1;
		}
	}

	protected void readDescFile(String descFile) {

		//remove extension
		val baseFile = descFile.substring(0, descFile.lastIndexOf("."));

		if(descFile.endsWith(".json")) {

			if(BuildConfig.FLAVOR_platform.equals("desktop") && ModdingMode.isResourceExistInMod(baseFile+"_desktop.json")) {
				mLevelDesc = JsonHelper.readJsonFromAsset(baseFile+"_desktop.json");
				return;
			}

			mLevelDesc = JsonHelper.readJsonFromAsset(descFile);
			return;
		}

		if(descFile.endsWith(".lua")) {
			if(BuildConfig.FLAVOR_platform.equals("desktop") && ModdingMode.isResourceExistInMod(baseFile+"_desktop.lua")) {
				LuaEngine.runScriptFile(baseFile+"_desktop.lua");
			} else {
				LuaEngine.runScriptFile(descFile);
			}
			String desc = LuaEngine.call("getJson").tojstring();
			try {
				mLevelDesc = JsonHelper.readJsonFromStream(new ByteArrayInputStream(desc.getBytes()),descFile);
			} catch (Exception e) {
				throw ModdingMode.modException(e);
			}
		}
	}

	// --- persistence ---------------------------------------------------------

	@Override
	public void storeInBundle(Bundle bundle) {
		super.storeInBundle(bundle);
		if(mDescFile!=null) {
			bundle.put(DESC_FILE, mDescFile);
		}

		if (levelKindTag != null) {
			bundle.put(TAG_KIND, levelKindTag);
		}
		if (scriptFile != null) {
			bundle.put(TAG_SCRIPT, scriptFile);
		}
		if (module != null) {
			LuaValue serialize = module.rawget("serialize");
			if (serialize.isfunction()) {
				bundle.put(TAG_STATE, serialize.call().optjstring(Utils.EMPTY_STRING));
			}
		}
	}

	@Override
	public void restoreFromBundle(Bundle bundle) {
		levelKindTag = bundle.optString(TAG_KIND, null);
		scriptFile = bundle.optString(TAG_SCRIPT, null);

		if (scriptFile == null && levelKindTag == null) {
			// legacy save of a now-scripted kind: the stored class name is the
			// only kind carrier - re-tag from it (bd 0p9e slice 1)
			levelKindTag = legacyKindFromBundle(bundle);
		}

		if (scriptFile == null && levelKindTag != null && ModdingMode.isResourceExist(SCRIPT_DIR + levelKindTag + ".lua")) {
			scriptFile = SCRIPT_DIR + levelKindTag;
		}

		if (scriptFile != null && module == null) {
			try {
				module = LuaEngine.require(scriptFile);
			} catch (Exception e) {
				throw ModdingMode.modException(e);
			}
		}

		super.restoreFromBundle(bundle);

		if (bundle.contains(DESC_FILE)) {
			mDescFile = bundle.getString(DESC_FILE);
			readDescFile(mDescFile);
		}

		if (module != null) {
			LuaValue restore = module.rawget("restore");
			if (restore.isfunction()) {
				restore.call(LuaValue.valueOf(bundle.optString(TAG_STATE, Utils.EMPTY_STRING)));
			}
		}
	}

	@NotNull
	private static String legacyKindFromBundle(Bundle bundle) {
		String className = bundle.optString("__className", Utils.UNKNOWN);
		int lastDot = className.lastIndexOf('.');
		if (lastDot >= 0) {
			className = className.substring(lastDot + 1);
		}
		return className;
	}
}
