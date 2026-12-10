package com.nyrds.pixeldungeon.items.common;

import com.nyrds.lua.LuaEngine;
import com.nyrds.platform.EventCollector;
import com.watabou.pixeldungeon.actors.Char;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;

/**
 * The alchemy model lives in scripts/lib/alchemy.lua (recipes data +
 * matching + execution, moved out of the java AlchemyRecipes class). This
 * is the single java->lua door for the engine side: the AC_ALCHEMY action
 * gate in Item.actions, the ItemButton alchemy indicator, and the
 * /debug/alchemy endpoints (callJson).
 */
public class AlchemyBridge {

	/**
	 * Can this hero brew some recipe that uses itemKind as an ingredient
	 * right now? (the alchemy action / indicator visibility gate)
	 */
	public static boolean itemCanBrew(Char chr, String itemKind) {
		try {
			return LuaEngine.require("scripts/lib/alchemy").get("itemCanBrew")
					.call(CoerceJavaToLua.coerce(chr), LuaValue.valueOf(itemKind)).toboolean();
		} catch (Throwable t) {
			EventCollector.logException(t);
			return false;
		}
	}

	/**
	 * Call an alchemy.lua function that answers with a JSON string (the
	 * /debug/alchemy endpoint api* functions). Returns null on a lua error.
	 */
	public static String callJson(String fn, Object... args) {
		try {
			LuaValue[] luaArgs = new LuaValue[args.length];
			for (int i = 0; i < args.length; i++) {
				luaArgs[i] = args[i] instanceof Integer
						? LuaValue.valueOf((Integer) args[i])
						: CoerceJavaToLua.coerce(args[i]);
			}
			LuaValue ret = LuaEngine.require("scripts/lib/alchemy").get(fn).invoke(luaArgs).arg1();
			return ret.isstring() ? ret.tojstring() : null;
		} catch (Throwable t) {
			EventCollector.logException(t);
			return null;
		}
	}
}
