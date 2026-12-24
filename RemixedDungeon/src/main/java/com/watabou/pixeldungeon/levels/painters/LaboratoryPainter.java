
package com.watabou.pixeldungeon.levels.painters;

import com.nyrds.pixeldungeon.items.Treasury;
import com.nyrds.pixeldungeon.items.common.ItemFactory;
import com.nyrds.pixeldungeon.utils.ItemsList;
import com.watabou.pixeldungeon.actors.blobs.Blob;
import com.watabou.pixeldungeon.actors.blobs.BlobFactory;
import com.watabou.pixeldungeon.items.Heap;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.levels.Room;
import com.watabou.pixeldungeon.levels.Terrain;
import com.watabou.utils.Point;
import com.watabou.utils.Random;

public class LaboratoryPainter extends Painter {

	public static void paint( Level level, Room room ) {

		fill( level, room, Terrain.WALL );
		fill( level, room, 1, Terrain.EMPTY_SP );
		
		Room.Door entrance = room.entrance();
		
		Point pot = innerPointOppositeEntrance( room );
		set( level, pot, Terrain.ALCHEMY );

		Blob alchemy = BlobFactory.byKind("Alchemy");
		alchemy.seed( pot.x + level.getWidth() * pot.y, 1 );
		level.blobPut( "Alchemy", alchemy );
		
		int n = Random.IntRange( 2, 3 );
		for (int i=0; i < n; i++) {
			int pos;
			do {
				pos = room.random(level);
			} while (
				level.map[pos] != Terrain.EMPTY_SP || 
				level.getHeap( pos ) != null);
			level.drop( prize( level ), pos, Heap.Type.HEAP );
		}
		
		lockAndAddIronKey( level, entrance );
	}
	
	private static Item prize( Level level ) {
		return familyPrize( level, Item::isPotionFamily, Treasury.Category.POTION );
	}
}
