
package com.watabou.pixeldungeon.levels.painters;

import com.nyrds.pixeldungeon.items.Treasury;
import com.nyrds.pixeldungeon.items.common.ItemFactory;
import com.nyrds.pixeldungeon.levels.objects.LevelObjectsFactory;
import com.watabou.pixeldungeon.items.Heap;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.levels.Room;
import com.watabou.pixeldungeon.levels.Terrain;
import com.watabou.utils.Point;
import com.watabou.utils.Random;

public class ArmoryPainter extends Painter {

	public static void paint( Level level, Room room ) {

		fill( level, room, Terrain.WALL );
		fill( level, room, 1, Terrain.EMPTY );
		
		Room.Door entrance = room.entrance();
		Point statue = innerPointOppositeEntrance( room );
		if (statue != null) {
			set(level, statue, Terrain.EMPTY);
			level.putLevelObject(LevelObjectsFactory.STATUE, level.cell(statue.x, statue.y));
		}
		
		int n = Random.IntRange( 2, 3 );
		for (int i=0; i < n; i++) {
			int pos;
			do {
				pos = room.random(level);
			} while (!level.isCellSafeForPrize(pos) || level.getHeap( pos ) != null);
			level.drop( prize(level), pos, Heap.Type.HEAP );
		}
		
		entrance.set( Room.Door.Type.LOCKED );
		level.addItemToSpawn( ItemFactory.itemByName("IronKey") );
	}
	
	private static Item prize(Level level) {
		return Treasury.weaponOrArmorPrize(1);
	}
}
