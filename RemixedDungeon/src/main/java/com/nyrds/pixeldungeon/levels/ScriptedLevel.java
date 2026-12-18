package com.nyrds.pixeldungeon.levels;

import com.nyrds.pixeldungeon.ml.BuildConfig;
import com.watabou.pixeldungeon.levels.Level.Feeling;
import com.watabou.pixeldungeon.levels.Patch;
import com.watabou.pixeldungeon.levels.RegularLevel;

/**
 * Instantiable anchor for regular built-in levels on the kind-script path
 * (bd 0p9e): every per-level surface lives on the CustomLevel/RegularLevel
 * machinery - textures and props from the desc() table, water/grass Patch
 * params, decorate/mob/item hooks, visuals map. Exists as a concrete class
 * only because DungeonGenerator instantiates levels reflectively.
 */
public class ScriptedLevel extends RegularLevel {

	public ScriptedLevel() {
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
	protected void createMobs() {
		super.createMobs();
		runHook("onCreateMobs", this);
	}

	@Override
	protected void createItems() {
		super.createItems();
		runHook("onCreateItems", this);
	}
}
