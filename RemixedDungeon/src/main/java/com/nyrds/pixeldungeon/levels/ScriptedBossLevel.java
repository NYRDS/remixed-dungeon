package com.nyrds.pixeldungeon.levels;

import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.levels.BossLevel;
import com.watabou.pixeldungeon.levels.Level.Feeling;
import com.watabou.pixeldungeon.levels.Patch;

/**
 * Boss flavor of the kind-script anchor ({@link ScriptedLevel}): the
 * seal/unseal arena machinery and boss spawn stay in {@link BossLevel}
 * (save-bundle state + cell mechanics - computational), the per-boss surface
 * rides scripts/levels/&lt;Kind&gt;.lua. The standard arena press (first
 * step into the exit room spawns the boss and seals the doors) is driven by
 * the desc flag "arenaExitRoom"; bosses with bespoke arena flows
 * (Prison/Caves/Halls/City) keep their own pressHero overrides.
 */
public class ScriptedBossLevel extends BossLevel {

	public ScriptedBossLevel() {
	}

	@Override
	protected boolean[] water() {
		float amount = getFeeling() == Feeling.WATER ? descFloat("waterFeelAmount", 0.60f) : descFloat("waterAmount", 0.45f);
		return Patch.generate(this, amount, descInt("waterPasses", 5));
	}

	@Override
	protected boolean[] grass() {
		float amount = getFeeling() == Feeling.GRASS ? descFloat("grassFeelAmount", 0.60f) : descFloat("grassAmount", 0.40f);
		return Patch.generate(this, amount, descInt("grassPasses", 4));
	}

	@Override
	protected void pressHero(int cell, Hero ch) {
		super.pressHero(cell, ch);

		if (getProperty("arenaExitRoom", false) && !enteredArena && getRoomExit().inside(cell)) {
			enteredArena = true;
			runHook("onEnterArena", this, cell);
			spawnBoss(getEmptyCellFromRoom(getRoomExit()));
		}
	}
}
