package com.nyrds.platform.lua;

import com.nyrds.lua.LuaSandbox;
import com.nyrds.platform.app.RemixedDungeonApp;
import com.nyrds.util.ModError;
import com.nyrds.util.ModdingMode;
import java.util.HashMap;
import java.util.Map;
import org.luaj.vm2.lib.jse.LuajavaLib;

/**
 * Created by mike on 01.11.2017.
 * This file is part of Remixed Pixel Dungeon.
 *
 * No luajava.createProxy here or anywhere: java.lang.reflect.Proxy has no
 * TeaVM implementation, so it is unavailable on EVERY platform. A mod hands
 * lua closures to java through @LuaInterface bridge classes instead
 * (LuaWndBagListener takes the closure directly).
 */
public class PlatformLuajavaLib extends LuajavaLib {


	final static Map<String, String> classRemap = new HashMap<>();

	static {
		classRemap.put("com.watabou.pixeldungeon.RemixedDungeon", "com.nyrds.platform.game.RemixedDungeon");
		classRemap.put("com.watabou.noosa.audio.Sample", "com.nyrds.platform.audio.Sample");
		classRemap.put("com.watabou.noosa.audio.Music", "com.nyrds.platform.audio.MusicManager");
		classRemap.put("com.watabou.noosa.StringsManager", "com.nyrds.platform.util.StringsManager");
		classRemap.put("com.nyrds.platform.Input", "com.nyrds.platform.app.Input");
		classRemap.put("com.nyrds.platform.audio.Music", "com.nyrds.platform.audio.MusicManager");
	}

	public PlatformLuajavaLib() {
		super();
	}

	@Override
	protected Class<?> classForName(String name) {
		ClassLoader classLoader = RemixedDungeonApp.getContext().getClassLoader();

		String actualClassName = name;

		if (classRemap.containsKey(name)) {
			actualClassName = classRemap.get(name);
		}

		LuaSandbox.warnIfNotAllowed(actualClassName, "<class>", "class");

		try {
			Class<?> clazz = Class.forName(actualClassName, true, classLoader);
			return clazz;
		} catch (ClassNotFoundException e) {
			ModError.doReport("Failed to load class ["+classLoader.toString() + "] in mod "+ ModdingMode.activeMod(), e);
			return Object.class;
		}
	}
}
