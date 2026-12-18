package com.nyrds.pixeldungeon.levels;

import com.watabou.pixeldungeon.actors.hero.Hero;
import com.nyrds.pixeldungeon.levels.ScriptedBossLevel;

/**
 * The Shadow Lord arena (12-18 fold, bd 0p9e): the maze build (LevelTools
 * helper) and the anywhere-arena press stay java; textures, colors, view
 * distance and objects kind ride scripts/levels/ShadowLordLevel.lua.
 */
public class ShadowLordLevel extends ScriptedBossLevel {
	@Override
	protected boolean build() {
		LevelTools.makeShadowLordLevel(this);
		return true;
	}


	@Override
	protected void pressHero(int cell, Hero ch) {

		super.pressHero( cell, ch );

		if (!enteredArena) {
			enteredArena = true;
			spawnBoss(cell(width/2,height / 2));
		}
	}

	@Override
	protected void createMobs() {
        super.createMobs();
    }

	@Override
	protected void createItems() {
	}
}
