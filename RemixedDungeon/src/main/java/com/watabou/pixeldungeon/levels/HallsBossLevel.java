
package com.watabou.pixeldungeon.levels;

import com.nyrds.pixeldungeon.levels.ScriptedBossLevel;
import com.nyrds.pixeldungeon.mobs.common.MobFactory;
import com.nyrds.platform.EventCollector;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.effects.CellEmitter;
import com.watabou.pixeldungeon.effects.particles.FlameParticle;
import com.watabou.pixeldungeon.levels.painters.Painter;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.utils.Random;

public class HallsBossLevel extends ScriptedBossLevel {
	

	

	@Override
	protected boolean build() {
		
		for (int i=0; i < 5; i++) {
			
			int top = Random.IntRange( 2, _RoomTop() - 1 );
			int bottom = Random.IntRange( _RoomBottom() + 1, 22 );
			Painter.fill( this, 2 + i * 4, top, 4, bottom - top + 1, Terrain.EMPTY );
			
			if (i == 2) {
				setExit((i * 4 + 3) + (top - 1) * getWidth(),0);
			}
			
			for (int j=0; j < 4; j++) {
				if (Random.Int( 2 ) == 0) {
					int y = Random.IntRange( top + 1, bottom - 1 );
					map[i*4+j + y*getWidth()] = Terrain.WALL_DECO;
				}
			}
		}
		
		map[getExit(0)] = Terrain.LOCKED_EXIT;
		
		Painter.fill( this, _RoomLeft() - 1, _RoomTop() - 1, 
			_RoomRight() - _RoomLeft() + 3, _RoomBottom() - _RoomTop() + 3, Terrain.WALL );
		Painter.fill( this, _RoomLeft(), _RoomTop(), 
			_RoomRight() - _RoomLeft() + 1, _RoomBottom() - _RoomTop() + 1, Terrain.EMPTY );
		
		entrance = Random.Int( _RoomLeft() + 1, _RoomRight() - 1 ) + 
			Random.Int( _RoomTop() + 1, _RoomBottom() - 1 ) * getWidth();
		map[entrance] = Terrain.ENTRANCE;
		
		boolean[] patch = Patch.generate(this, 0.45f, 6 );
		for (int i=0; i < getLength(); i++) {
			if (map[i] == Terrain.EMPTY && patch[i]) {
				map[i] = Terrain.WATER;
			}
		}
		
		return true;
	}
	

	@Override
	protected void pressHero(int cell, Hero hero) {
		
		super.pressHero( cell, hero );
		
		if (!enteredArena && hero == Dungeon.hero() && cell != entrance) {
			
			enteredArena = true;
			
			for (int i=_RoomLeft()-1; i <= _RoomRight() + 1; i++) {
				doMagic( (_RoomTop() - 1) * getWidth() + i );
				doMagic( (_RoomBottom() + 1) * getWidth() + i );
			}
			for (int i=_RoomTop(); i < _RoomBottom() + 1; i++) {
				doMagic( i * getWidth() + _RoomLeft() - 1 );
				doMagic( i * getWidth() + _RoomRight() + 1 );
			}
			GameScene.updateMap();

			Dungeon.observe();
			
			// YogsEye is data now (batch 17d-2) - the eye's own lua spawn
			// hook places its organs; kind must never resolve to java.
			var boss = MobFactory.mobByName(MobFactory.YOGS_EYE);

			// caveman: bounded pick — the old do/while could accept nothing
			// (hero FOV over the whole hall) and spin the update thread forever
			// (levelsTest ice5 hang 2026-11-02); also indexes the row above
			// only when it exists.
			int pos = randomCell(
					(lvl, c) -> c >= getWidth() && lvl.passable[c] && lvl.passable[c - getWidth()] && !Dungeon.isCellVisible(c),
					(lvl, c) -> c >= getWidth() && lvl.passable[c] && lvl.passable[c - getWidth()]);

			if (pos == INVALID_CELL) {
				EventCollector.logException("HallsBossLevel: no spawn cell for YogsEye");
				return;
			}

			boss.setPos(pos);
			spawnMob(boss);
		}
	}

	private void doMagic( int cell ) {
		set( cell, Terrain.EMPTY_SP );
		CellEmitter.get( cell ).start( FlameParticle.FACTORY, 0.1f, 3 );
	}

	
	

	private int _RoomLeft() {
		return getWidth() / 2 - 1;
	}

	private int _RoomRight() {
		return getWidth() / 2 + 1;
	}

	private int _RoomTop() {
		return getHeight() / 2 - 1;
	}

	private int _RoomBottom() {
		return getHeight() / 2 + 1;
	}

}
