package com.nyrds.pixeldungeon.levels;

import com.nyrds.pixeldungeon.ai.MobAi;
import com.nyrds.pixeldungeon.levels.objects.LevelObjectsFactory;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.mobs.common.MobFactory;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.util.StringsManager;
import com.watabou.noosa.Scene;
import com.watabou.pixeldungeon.Assets;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.actors.mobs.Bestiary;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.nyrds.pixeldungeon.levels.ScriptedBossLevel;
import com.watabou.pixeldungeon.levels.Terrain;
import com.watabou.pixeldungeon.levels.painters.Painter;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.utils.Random;
import java.util.HashSet;
import lombok.val;

public class IceCavesBossLevel extends ScriptedBossLevel {
	
	private static final int TOP			= 2;
	private static final int HALL_WIDTH		= 11;
	private static final int HALL_HEIGHT	= 9;
	private static final int CHAMBER_HEIGHT	= 1;



	

	@Override
	protected boolean build() {

		Painter.fill( this, _Left(), TOP, HALL_WIDTH, HALL_HEIGHT, Terrain.EMPTY_SP );
		Painter.fill( this, _Left(), TOP, HALL_WIDTH, TOP, Terrain.EMPTY );
		Painter.fill( this, _Left(), HALL_HEIGHT, HALL_WIDTH, TOP, Terrain.EMPTY );


		val statues = new HashSet<Integer>();

		for (int i = 0; i < 10; i++) {

			int pos = getRandomTerrainCell(Terrain.EMPTY_SP);

			if(cellValid(pos) && !statues.contains(pos)) {
				statues.add(pos);
			}
		}

		for(val pos: statues) {
			putLevelObject(LevelObjectsFactory.STATUE, pos);
		}
		
		arenaDoor = (TOP + HALL_HEIGHT) * getWidth() + _Center();
		map[arenaDoor] = Terrain.DOOR;
		
		Painter.fill( this, _Left(), TOP + HALL_HEIGHT + 1, HALL_WIDTH, CHAMBER_HEIGHT, Terrain.EMPTY );
		
		entrance = (TOP + HALL_HEIGHT + 2 + Random.Int( CHAMBER_HEIGHT - 1 )) * getWidth() + _Left() + (/*1 +*/ Random.Int( HALL_WIDTH-2 )); 
		map[entrance] = Terrain.ENTRANCE;
		setExit((TOP - 1) * getWidth() + _Center(),0);
		map[getExit(0)] = Terrain.LOCKED_EXIT;
		return true;
	}
	
	@Override
	protected void decorate() {

		LevelTools.northWallDecorate(this, 10, 5);
	}
	
	public int pedestal( boolean left ) {
		if (left) {
			return (TOP + HALL_HEIGHT / 2) * getWidth() + _Center() - 2;
		} else {
			return (TOP + HALL_HEIGHT / 2) * getWidth() + _Center() + 2;
		}
	}

	@Override
	public void pressHero(int cell, Hero hero ) {
		
		super.pressHero( cell, hero );
		
		if (!enteredArena && outsideEntranceRoom( cell ) ) {
			
			enteredArena = true;
			
			Mob boss = Bestiary.mob(this);
			Mob guard = MobFactory.mobByName(MobFactory.ICE_GUARDIAN);

			Mob mob = boss;

			for (int i = 0; i < 2; i++){
				mob.setState(MobAi.getStateByTag("Hunting"));

				// caveman: bounded pick — the old do/while could accept nothing
				// (chasm fall lands the hero mid-arena, whole hall in FOV) and
				// spin the update thread forever (levelsTest ice5 hang 2026-11-02)
				int mobPos = randomCell(
						(lvl, c) -> lvl.passable[c] && outsideEntranceRoom(c) && !Dungeon.isCellVisible(c),
						(lvl, c) -> lvl.passable[c] && outsideEntranceRoom(c));

				if (mobPos == INVALID_CELL) {
					EventCollector.logException("IceCavesBossLevel: no passable arena cell for " + mob.getEntityKind());
					continue;
				}

				mob.setPos(mobPos);
				spawnMob(mob);
				mob = guard;
			}

			seal();
		}
	}

	private boolean outsideEntranceRoom(int cell ) {
		return cell / getWidth() < arenaDoor / getWidth();
	}




	private int _Left() {
		return (getWidth() - HALL_WIDTH) / 2;
	}

	private int _Center() {
		return _Left() + HALL_WIDTH / 2;
	}
}
