package com.nyrds.pixeldungeon.levels;

import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.levels.Level.Feeling;
import com.watabou.pixeldungeon.levels.Patch;
import com.watabou.pixeldungeon.levels.RegularLevel;
import com.watabou.pixeldungeon.levels.Room;
import com.watabou.utils.Random;

import org.luaj.vm2.LuaValue;

/**
 * Instantiable anchor for regular built-in levels on the kind-script path
 * (bd 0p9e): every per-level surface lives on the CustomLevel/RegularLevel
 * machinery - textures and props from the desc() table, water/grass Patch
 * params, build/decorate/mob/item hooks, visuals map. Exists as a concrete
 * class only because DungeonGenerator instantiates levels reflectively.
 *
 * desc flags understood here:
 *   onBuild hook       - full bespoke build (fixed layouts), returns success
 *   passageTunnels     - TUNNEL rooms become PASSAGE after assignRoomType
 *   blacksmithRoom     - depth>11: a connected STANDARD room becomes the
 *                        blacksmith's (quest roll via QuestBridge, once/run)
 *   minRoomSize        - RegularLevel room splitter floor (Halls uses 6)
 *   nMobsBase          - random mob budget base (default 3, Guts uses 12)
 *   boss_level         - boss semantics: no treasury/feeling passes, no
 *                        respawner actor, randomRespawnCell -> INVALID_CELL
 *   noMobs / noRandomItems / noRespawn - suppress the corresponding base pass
 * hooks: onBuild(level)->bool, onDecorate(level), onCreateMobs(level) [post],
 *        onCreateItems(level) [pre], onHeroDescend(level, cell)
 */
public class ScriptedLevel extends RegularLevel {

	public ScriptedLevel() {
	}

	@Override
	public void create(int w, int h) {
		minRoomSize = descInt("minRoomSize", minRoomSize);
		super.create(w, h);
	}

	@Override
	protected boolean build() {
		LuaValue ret = callHook("onBuild", this);
		if (!ret.isnil()) {
			return ret.checkboolean();
		}
		return super.build();
	}

	@Override
	protected void assignRoomType() {
		super.assignRoomType();

		if (getProperty("passageTunnels", false)) {
			for (Room r : rooms) {
				if (r.type == Room.Type.TUNNEL) {
					r.type = Room.Type.PASSAGE;
				}
			}
		}

		// blacksmith: roll + once-per-run state live in scripts/lib/quest.lua
		// via QuestBridge; the room scan and type mutation stay java - level
		// painting, not quest logic
		if (getProperty("blacksmithRoom", false) && com.watabou.pixeldungeon.Dungeon.depth > 11) {
			for (Room room : rooms) {
				if (room.type == Room.Type.STANDARD && room.width() > 4 && room.height() > 4) {
					if (com.watabou.pixeldungeon.QuestBridge.trySpawn("blacksmith", 15)) {
						room.type = Room.Type.BLACKSMITH;
					}
					break;
				}
			}
		}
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
	public int nMobs() {
		return descInt("nMobsBase", 3) + com.watabou.pixeldungeon.Dungeon.depth % 5 + Random.Int(4);
	}

	@Override
	protected void createMobs() {
		if (getProperty("noMobs", false)) {
			return;
		}
		super.createMobs();
		runHook("onCreateMobs", this);
	}

	@Override
	protected void createItems() {
		// pre-super: items added here ride the base drop pass (dew vial,
		// Halls torch)
		runHook("onCreateItems", this);
		if (getProperty("noRandomItems", false)) {
			return;
		}
		super.createItems();
	}

	@Override
	public int randomRespawnCell() {
		if (getProperty("noRespawn", false)) {
			return INVALID_CELL;
		}
		return super.randomRespawnCell();
	}

	@Override
	public boolean isBossLevel() {
		// boss_level in desc() is the scripted analogue of the java boss
		// levels' hardwired flag - gates the treasury/feeling passes, the
		// respawner actor and randomRespawnCell (FakeLastLevel)
		return getProperty("boss_level", false) || super.isBossLevel();
	}

	@Override
	public Actor respawner() {
		if (getProperty("noRespawner", false)) {
			return null;
		}
		return super.respawner();
	}

	@Override
	public void onHeroDescend(int cell) {
		super.onHeroDescend(cell);
		runHook("onHeroDescend", this, cell);
	}
}
