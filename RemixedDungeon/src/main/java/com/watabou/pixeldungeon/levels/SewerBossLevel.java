
package com.watabou.pixeldungeon.levels;

import com.nyrds.pixeldungeon.levels.ScriptedBossLevel;
import com.watabou.pixeldungeon.levels.Room.Type;
import com.watabou.utils.Graph;
import com.watabou.utils.Random;
import java.util.ArrayList;

/**
 * The Goo arena. Was a full BossLevel subclass (12-18 fold, bd 0p9e): only
 * the bespoke room-layout generation stays java (blobs ruling - room layout
 * gen is computational), the rest rides scripts/levels/SewerBossLevel.lua -
 * textures, patch params, the boss-exit wall decoration, tile texts, water
 * sinks and the arena press (desc "arenaExitRoom").
 */
public class SewerBossLevel extends ScriptedBossLevel {

	@Override
	protected boolean build() {

		if(!initRooms()){
			return false;
		}

		int distance;
		int retry = 0;
		int minDistance = (int)Math.sqrt( rooms.size() );
		do {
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
			} while (getRoomExit() == roomEntrance || getRoomExit().width() < 6 || getRoomExit().height() < 6 || getRoomExit().top == 0);

			Graph.buildDistanceMap( rooms, getRoomExit());
			distance = roomEntrance.distance();

			if (retry++ > 10) {
				return false;
			}

		} while (distance < minDistance);

		roomEntrance.type = Type.ENTRANCE;
		getRoomExit().type = Type.SEWER_BOSS_EXIT;

		placeSecondaryExits();

		buildPath(roomEntrance, getRoomExit());

		java.util.Set<Room.Type> ignoredRooms = java.util.Collections.singleton(Type.NULL);

		connectRooms(ignoredRooms);

		for (Room r : rooms) {
			if (r.type == Type.NULL && !r.connected.isEmpty()) {
				r.type = Type.TUNNEL;
			}
		}

		placeKingRoom();

		paint();

		paintWater();

		paintGrass();

		placeTraps();

		return true;
	}

	private void placeKingRoom() {
		ArrayList<Room> candidates = new ArrayList<>();
		for (Room r : getRoomExit().neighbours) {
			if (!getRoomExit().connected.containsKey( r ) &&
				(getRoomExit().left == r.right || getRoomExit().right == r.left || getRoomExit().bottom == r.top) &&
				!(r.type == Type.EXIT)) {
				candidates.add( r );
			}
		}

		if (!candidates.isEmpty()) {
			Room kingsRoom = Random.element( candidates );
			kingsRoom.connect(getRoomExit());
			kingsRoom.type = Type.RAT_KING;
		}
	}
}
