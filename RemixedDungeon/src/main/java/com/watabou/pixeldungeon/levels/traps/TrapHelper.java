package com.watabou.pixeldungeon.levels.traps;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.levels.objects.LevelObject;
import com.nyrds.pixeldungeon.windows.ScriptedWindow;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.levels.TerrainFlags;

@LuaInterface
public class TrapHelper {

	// the visible-trap answer lives on the hero now (bd w78k): the static
	// stepConfirmed was a process-global the sim read - per-hero state keeps
	// two clients in lockstep and lets the confirm order name its hero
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

	public static void heroPressed(Hero hero){
		hero.setStepConfirmed(false);
	}

}
