package com.watabou.pixeldungeon.levels;

import com.nyrds.pixeldungeon.items.common.ItemFactory;
import com.nyrds.pixeldungeon.levels.LevelTools;
import com.nyrds.pixeldungeon.levels.ScriptedBossLevel;
import com.nyrds.pixeldungeon.levels.objects.LevelObjectsFactory;
import com.nyrds.pixeldungeon.levels.objects.Trap;
import com.watabou.pixeldungeon.items.Heap;
import com.watabou.pixeldungeon.levels.Room.Type;
import com.watabou.pixeldungeon.levels.painters.Painter;
import com.watabou.utils.Graph;
import com.watabou.utils.Point;
import com.watabou.utils.Random;
import java.util.List;

/**
 * The Tengu arena (12-18 fold, bd 0p9e): the bespoke room layout, arena-door
 * wiring, poison-only traps and the key chest stay java; textures, colors,
 * tile texts, torch visuals and the arena press (desc "arenaExitRoom") ride
 * scripts/levels/PrisonBossLevel.lua.
 */
public class PrisonBossLevel extends ScriptedBossLevel {

	{
		_objectsKind = 1;
	}

	private Room anteroom;

	@Override
	protected boolean build() {

		initRooms();

		int distance;
		int retry = 0;

		do {

			if (retry++ > 10) {
				return false;
			}

			int innerRetry = 0;
			do {
				if (innerRetry++ > 10) {
					return false;
				}
				roomEntrance = Random.element( rooms );
			} while (roomEntrance.width() < 4 || roomEntrance.height() < 4);

			innerRetry = 0;
			do {
				if (innerRetry++ > 10) {
					return false;
				}
				setRoomExit(Random.element( rooms ));
			} while (
				getRoomExit() == roomEntrance ||
				getRoomExit().width() < 7 ||
				getRoomExit().height() < 7 ||
				getRoomExit().top == 0);

			Graph.buildDistanceMap( rooms, getRoomExit());
			distance = Graph.buildPath(roomEntrance, getRoomExit()).size();

		} while (distance < 3);

		roomEntrance.type = Type.ENTRANCE;
		getRoomExit().type = Type.PRISON_BOSS_EXIT;

		List<Room> path = Graph.buildPath(roomEntrance, getRoomExit());
		Graph.setPrice( path, roomEntrance.distance );

		Graph.buildDistanceMap( rooms, getRoomExit());
		path = Graph.buildPath(roomEntrance, getRoomExit());

		anteroom = path.get( path.size() - 2 );
		anteroom.type = Type.STANDARD;

		Room room = roomEntrance;
		for (Room next : path) {
			room.connect( next );
			room = next;
		}

		for (Room r : rooms) {
			if (r.type == Type.NULL && !r.connected.isEmpty()) {
				r.type = Type.PASSAGE;
			}
		}

		paint();

		Room r = (Room) getRoomExit().connected.keySet().toArray()[0];
		if (getRoomExit().connected.get( r ).y == getRoomExit().top) {
			return false;
		}

		paintWater();
		paintGrass();

		placeTraps();

		return true;
	}

	@Override
	protected void paintDoors( Room r ) {

		for (Room n : r.connected.keySet()) {

			if (r.type == Type.NULL) {
				continue;
			}

			Point door = r.connected.get( n );

			if (r.type == Room.Type.PASSAGE && n.type == Room.Type.PASSAGE) {

				Painter.set( this, door, Terrain.EMPTY );

			} else {

				Painter.set( this, door, Terrain.DOOR );

			}

		}
	}

	@Override
	protected void placeTraps() {

		int nTraps = nTraps();

		for (int i=0; i < nTraps; i++) {

			int trapPos = Random.Int( getLength() );

			if (map[trapPos] == Terrain.EMPTY) {
				addLevelObject(Trap.makeSimpleTrap(trapPos, LevelObjectsFactory.POISON_TRAP, true));
			}
		}
	}

	@Override
	protected void decorate() {

		for (int i=getWidth() + 1; i < getLength() - getWidth() - 1; i++) {
			if (map[i] == Terrain.EMPTY) {

				float c = 0.15f;
				if (map[i + 1] == Terrain.WALL && map[i + getWidth()] == Terrain.WALL) {
					c += 0.2f;
				}
				if (map[i - 1] == Terrain.WALL && map[i + getWidth()] == Terrain.WALL) {
					c += 0.2f;
				}
				if (map[i + 1] == Terrain.WALL && map[i - getWidth()] == Terrain.WALL) {
					c += 0.2f;
				}
				if (map[i - 1] == Terrain.WALL && map[i - getWidth()] == Terrain.WALL) {
					c += 0.2f;
				}

				if (Random.Float() < c) {
					map[i] = Terrain.EMPTY_DECO;
				}
			}
		}

		LevelTools.northWallDecorate(this, 10, 2);

		placeEntranceSign();

		Point door = getRoomExit().entrance();
		arenaDoor = door.x + door.y * getWidth();
		Painter.set( this, arenaDoor, Terrain.LOCKED_DOOR );

		Painter.fill( this,
			getRoomExit().left + 2,
			getRoomExit().top + 2,
			getRoomExit().width() - 3,
			getRoomExit().height() - 3,
			Terrain.INACTIVE_TRAP );
	}

	@Override
	protected void createItems() {

		int keyPos = anteroom.random(this);
		while (!passable[keyPos]) {
			keyPos = anteroom.random(this);
		}
		drop( ItemFactory.itemByName("IronKey"), keyPos, Heap.Type.CHEST);

		dropBones();
	}
}
