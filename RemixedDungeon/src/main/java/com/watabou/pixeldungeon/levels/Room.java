
package com.watabou.pixeldungeon.levels;

import com.nyrds.platform.EventCollector;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.levels.painters.ArmoryPainter;
import com.watabou.pixeldungeon.levels.painters.BlacksmithPainter;
import com.watabou.pixeldungeon.levels.painters.CryptPainter;
import com.watabou.pixeldungeon.levels.painters.EntrancePainter;
import com.watabou.pixeldungeon.levels.painters.ExitPainter;
import com.watabou.pixeldungeon.levels.painters.GardenPainter;
import com.watabou.pixeldungeon.levels.painters.LaboratoryPainter;
import com.watabou.pixeldungeon.levels.painters.LibraryPainter;
import com.watabou.pixeldungeon.levels.painters.MagicWellPainter;
import com.watabou.pixeldungeon.levels.painters.PassagePainter;
import com.watabou.pixeldungeon.levels.painters.PitPainter;
import com.watabou.pixeldungeon.levels.painters.PoolPainter;
import com.watabou.pixeldungeon.levels.painters.PrisonBossExitPainter;
import com.watabou.pixeldungeon.levels.painters.RatKingPainter;
import com.watabou.pixeldungeon.levels.painters.SewerBossExitPainter;
import com.watabou.pixeldungeon.levels.painters.ShopPainter;
import com.watabou.pixeldungeon.levels.painters.SokobanPainter;
import com.watabou.pixeldungeon.levels.painters.StandardPainter;
import com.watabou.pixeldungeon.levels.painters.StatuePainter;
import com.watabou.pixeldungeon.levels.painters.StoragePainter;
import com.watabou.pixeldungeon.levels.painters.TrapsPainter;
import com.watabou.pixeldungeon.levels.painters.TreasuryPainter;
import com.watabou.pixeldungeon.levels.painters.TunnelPainter;
import com.watabou.pixeldungeon.levels.painters.VaultPainter;
import com.watabou.pixeldungeon.levels.painters.WarehousePainter;
import com.watabou.pixeldungeon.levels.painters.WeakFloorPainter;
import com.watabou.utils.Bundlable;
import com.watabou.utils.Bundle;
import com.watabou.utils.Graph;
import com.watabou.utils.Point;
import com.watabou.utils.Random;
import com.watabou.utils.Rect;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;

public class Room extends Rect implements Graph.Node, Bundlable {

	public final HashSet<Room>       neighbours = new HashSet<>();
	public final HashMap<Room, Door> connected  = new HashMap<>();

	public int distance;
	public int price = 1;

	// stable identity for the hash-based room structures above: Rect's
	// identity hashCode made their iteration order vary between JVM runs,
	// which reshuffled the level-gen draw sequence (different maps from one
	// seed). Construction order during a gen is deterministic, so a plain
	// counter gives every room of a build a unique stable index.
	private static int nextIndex;
	private final int index;

	public Room() {
		index = nextIndex++;
	}

	// called before every room build so indices restart from a fixed value
	public static void resetIndexing() {
		nextIndex = 0;
	}

	@Override
	public int hashCode() {
		return index;
	}

	@Override
	public boolean equals(Object obj) {
		return obj instanceof Room && ((Room) obj).index == index;
	}

	public enum Type {
		NULL( null ),
		STANDARD	( StandardPainter::paint ),
		ENTRANCE	( EntrancePainter::paint ),
		EXIT		( ExitPainter::paint ),
		SEWER_BOSS_EXIT	( SewerBossExitPainter::paint ),
		PRISON_BOSS_EXIT( PrisonBossExitPainter::paint ),
		TUNNEL		( TunnelPainter::paint ),
		PASSAGE		( PassagePainter::paint ),
		SHOP		( ShopPainter::paint ),
		BLACKSMITH	( BlacksmithPainter::paint ),
		TREASURY	( TreasuryPainter::paint ),
		ARMORY		( ArmoryPainter::paint ),
		LIBRARY		( LibraryPainter::paint ),
		LABORATORY	( LaboratoryPainter::paint ),
		VAULT		( VaultPainter::paint ),
		TRAPS		( TrapsPainter::paint ),
		STORAGE		( StoragePainter::paint ),
		MAGIC_WELL	( MagicWellPainter::paint ),
		GARDEN		( GardenPainter::paint ),
		CRYPT		( CryptPainter::paint ),
		STATUE		( StatuePainter::paint ),
		POOL		( PoolPainter::paint ),
		RAT_KING	( RatKingPainter::paint ),
		WEAK_FLOOR	( WeakFloorPainter::paint ),
		PIT			( PitPainter::paint ),
		WAREHOUSE	( WarehousePainter::paint ),
		SOKOBAN		( SokobanPainter::paint );

		// direct references instead of Class.getMethod(): TeaVM's JS backend
		// only exposes reflective methods for classes in its reflection scope,
		// and painters are not part of it
		private interface RoomPainter {
			void paint(Level level, Room room);
		}

		private final RoomPainter painter;

		Type(RoomPainter painter) {
			this.painter = painter;
		}

		public void paint( Level level, Room room ) {
			if(painter==null){
				EventCollector.logException("no painter for " + this.name());
				return;
			}

			painter.paint( level, room );
		}
	}

	public static final ArrayList<Type> SPECIALS = new ArrayList<>(Arrays.asList(
			Type.WEAK_FLOOR,
			Type.MAGIC_WELL,
			Type.CRYPT,
			Type.POOL,
			Type.GARDEN,
			Type.LIBRARY,
			Type.ARMORY,
			Type.TREASURY,
			Type.TRAPS,
			Type.STORAGE,
			Type.STATUE,
			Type.LABORATORY,
			Type.VAULT,
			Type.WAREHOUSE,
			Type.SOKOBAN
	));

	public Type type = Type.NULL;
	
	public int random(Level level) {
		return random(level, 0 );
	}
	
	public int random(Level level, int m ) {
		int x = Random.Int( left + 1 + m, right - m );
		int y = Random.Int( top + 1 + m, bottom - m );
		return level.cell(x, y);
	}
	
	public void addNeighbor(Room other ) {
		
		Rect i = intersect( other );
		if ((i.width() == 0 && i.height() >= 3) || 
			(i.height() == 0 && i.width() >= 3)) {
			neighbours.add( other );
			other.neighbours.add( this );
			neighboursArray = null;
			other.neighboursArray = null;
		}
		
	}

	// iteration snapshot for Graph - the distance map walks the same rooms
	// hundreds of times per build, and a fresh HashSet iterator per visit was
	// its main cost. Rebuilt when a neighbour was added behind our back.
	private Graph.Node[] neighboursArray;

	@Override
	public Graph.Node[] edgesArray() {
		if (neighboursArray == null || neighboursArray.length != neighbours.size()) {
			Room[] array = new Room[neighbours.size()];
			neighbours.toArray(array);
			neighboursArray = array;
		}
		return neighboursArray;
	}
	
	public void connect( Room room ) {
		if (!connected.containsKey( room )) {	
			connected.put( room, null );
			room.connected.put( this, null );
			// one more edge: every room's reachability answer is stale
			connectedVersion++;
		}
	}

	// Reachability cache for isRoomIsolatedFrom. It is a pure query over the
	// `connected` graph, whose edges only ever get added (in connect), so a
	// room only needs to remember which search marked it and at which graph
	// version - no per-call visited set on a map with hundreds of rooms.
	private static int connectedVersion;
	private static int nextReachMark;
	private int reachMarkVersion = -1;
	private int reachMark;

	protected boolean isRoomIsolatedFrom(Room tgt) {

		if (tgt.reachMarkVersion != connectedVersion) {
			int mark = ++nextReachMark;
			tgt.reachMark = mark;
			tgt.reachMarkVersion = connectedVersion;

			ArrayList<Room> frontier = new ArrayList<>();
			tgt.addConnected(frontier);

			while (!frontier.isEmpty()) {
				Room currentRoom = frontier.remove(frontier.size() - 1);

				if (currentRoom.reachMarkVersion == connectedVersion
						&& currentRoom.reachMark == mark) {
					continue;
				}

				currentRoom.reachMark = mark;
				currentRoom.reachMarkVersion = connectedVersion;
				currentRoom.addConnected(frontier);
			}
		}

		return reachMarkVersion != connectedVersion || reachMark != tgt.reachMark;
	}

	private void addConnected(ArrayList<Room> out) {
		for (Room roomToCheck : connected.keySet()) {
			if (roomToCheck.reachMarkVersion != connectedVersion
					|| roomToCheck.reachMark != reachMark) {
				out.add(roomToCheck);
			}
		}
	}

	public Door entrance() {
		return connected.values().iterator().next();
	}


	public boolean inside( int p ) {
		return inside(Dungeon.level, p);
	}

	public boolean inside(Level level, int p ) {
		int x = level.cellX(p);
		int y = level.cellY(p);
		return x > left && y > top && x < right && y < bottom;
	}
	
	public Point center() {
		return new Point( 
			(left + right) / 2 + (((right - left) & 1) == 1 ? Random.Int( 2 ) : 0),
			(top + bottom) / 2 + (((bottom - top) & 1) == 1 ? Random.Int( 2 ) : 0) );
	}
	
	// **** Graph.Node interface ****

	@Override
	public int distance() {
		return distance;
	}

	@Override
	public void distance( int value ) {
		distance = value;
	}
	
	@Override
	public int price() {
		return price;
	}

	@Override
	public void price( int value ) {
		price = value;
	}

	@SuppressWarnings("unchecked")
	@Override
	public Collection<Room> edges() {
		return neighbours;
	} 
	
	@Override
	public void storeInBundle( Bundle bundle ) {
		bundle.put( "type",   type.toString() );
	}
	
	@Override
	public void restoreFromBundle( Bundle bundle ) {
		type   = bundle.getEnum("type", Type.class, Type.STANDARD);
	}
	
	public boolean dontPack() {
		return false;
	}
	
	public static void shuffleTypes() {
		// Collections.shuffle would consume its own unseeded Random and bypass
		// the deterministic game stream
		Random.shuffle(SPECIALS);
	}
	
	public static void useType( Type type ) {
		if (SPECIALS.remove( type )) {
			SPECIALS.add( type );
		}
	}
	
	private static final String ROOMS	= "rooms";
	
	public static void restoreRoomsFromBundle( Bundle bundle ) {
		if (bundle.contains( ROOMS )) {
			SPECIALS.clear();
			for (String type : bundle.getStringArray( ROOMS )) {
				SPECIALS.add( Type.valueOf( type ));
			}
		} else {
			shuffleTypes();
		}
	}
	
	public static void storeRoomsInBundle( Bundle bundle ) {
		String[] array = new String[SPECIALS.size()];
		for (int i=0; i < array.length; i++) {
			array[i] = SPECIALS.get( i ).toString();
		}
		bundle.put( ROOMS, array );
	}
	
	public static class Door extends Point {
		
		public enum Type {
			EMPTY, TUNNEL, REGULAR, UNLOCKED, HIDDEN, BARRICADE, LOCKED
		}
		public Type type = Type.EMPTY;
		
		public Door( int x, int y ) {
			super( x, y );
		}
		
		public void set( Type type ) {
			if (type.compareTo( this.type ) > 0) {
				this.type = type;
			}
		}
	}
}
