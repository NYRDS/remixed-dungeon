
package com.watabou.pixeldungeon.levels;

import com.nyrds.pixeldungeon.levels.ScriptedLevel;
import com.watabou.pixeldungeon.QuestBridge;
import com.watabou.pixeldungeon.levels.Room.Type;
import com.watabou.utils.Graph;
import com.watabou.utils.Random;
import java.util.List;

/**
 * The imp-shop at the end of the dungeon (12-18 fold, bd 0p9e): the bespoke
 * shop-room layout stays java; decoration, tile texts, textures, city smoke
 * visuals and the no-mob/no-respawn flags ride
 * scripts/levels/LastShopLevel.lua.
 */
public class LastShopLevel extends ScriptedLevel {
	@Override
	protected boolean build() {
		
		initRooms();
		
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
			distance = Graph.buildPath(roomEntrance, getRoomExit()).size();
			
			if (retry++ > 10) {
				return false;
			}
			
		} while (distance < minDistance);
		
		roomEntrance.type = Type.ENTRANCE;
		getRoomExit().type = Type.EXIT;
		
		Graph.buildDistanceMap( rooms, getRoomExit());
		List<Room> path = Graph.buildPath(roomEntrance, getRoomExit());
		
		Graph.setPrice( path, roomEntrance.distance );
		
		Graph.buildDistanceMap( rooms, getRoomExit());
		path = Graph.buildPath(roomEntrance, getRoomExit());
		
		Room room = roomEntrance;
		for (Room next : path) {
			room.connect( next );
			room = next;
		}
		
		Room roomShop = null;
		int shopSquare = 0;
		for (Room r : rooms) {
			if (r.type == Type.NULL && !r.connected.isEmpty()) {
				r.type = Type.PASSAGE; 
				if (r.square() > shopSquare) {
					roomShop = r;
					shopSquare = r.square();
				}
			}
		}
		
		if (roomShop == null || shopSquare < 30) {
			return false;
		} else {
			// imp quest completed flag lives in scripts/lib/quest.lua (batch 16c)
			roomShop.type = QuestBridge.isCompleted("imp") ? Room.Type.SHOP : Room.Type.STANDARD;
		}
		
		paint();
		
		paintWater();
		paintGrass();
		
		return true;
	}
	
	
	
	
	
	
	


	
}
