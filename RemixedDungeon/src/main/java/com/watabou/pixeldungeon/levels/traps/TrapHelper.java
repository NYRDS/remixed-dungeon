package com.watabou.pixeldungeon.levels.traps;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.levels.objects.LevelObject;
import com.nyrds.pixeldungeon.windows.ScriptedWindow;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.levels.TerrainFlags;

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

	public static void heroTriggerTrap( final Hero hero ) {
		ScriptedWindow.show("stepOnTrap", hero);
	}

	public static void heroPressed(){
		stepConfirmed = false;
	}

}
