package com.watabou.pixeldungeon.levels.traps;

import com.nyrds.LuaInterface;
import com.nyrds.lua.LuaEngine;
import com.nyrds.pixeldungeon.levels.objects.LevelObject;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.levels.TerrainFlags;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;

@LuaInterface
public class TrapHelper {

	@LuaInterface
	public static boolean stepConfirmed = false;

	public static boolean isVisibleTrap(Level level, int cell){

		int cellType = level.map[cell];

		if(TerrainFlags.is(cellType, TerrainFlags.TRAP) && !TerrainFlags.is(cellType, TerrainFlags.SECRET)) {
			return true;
		}

		LevelObject lo = level.getTopLevelObject(cell);
		if(lo != null) {
			return lo.avoid();
		}
		return false;
	}

	// the question itself is scripts/windows/stepOnTrap.lua (Wnd migration r3);
	// window modules are direct-called: module.show(hero), no self
	public static void heroTriggerTrap( final Hero hero ) {
		LuaEngine.require("scripts/windows/stepOnTrap").get("show").call(CoerceJavaToLua.coerce(hero));
	}

	public static void heroPressed(){
		stepConfirmed = false;
	}

}
