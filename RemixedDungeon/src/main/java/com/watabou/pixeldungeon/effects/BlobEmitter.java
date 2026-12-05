
package com.watabou.pixeldungeon.effects;

import com.nyrds.LuaInterface;
import com.watabou.noosa.Gizmo;
import com.watabou.noosa.particles.Emitter;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.DungeonTilemap;
import com.watabou.pixeldungeon.actors.blobs.Blob;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.utils.RandomVisual;

@LuaInterface
public class BlobEmitter extends Emitter {
	
	private final Blob blob;
	
	public BlobEmitter( Blob blob ) {
		this.blob = blob;
		blob.use( this );
	}
	
	@Override
	protected void emit( int index ) {

		//GLog.debug("%s %d", blob.getEntityKind(), blob.getVolume());

		if (blob.getVolume() <= 0) {
			return;
		}

		float size = DungeonTilemap.SIZE;
		final Level level = Dungeon.level;

		if(blob.cur.length != level.getLength()) {
			blob.reinit();
			return;
		}

		for (int i = 0; i < level.getLength(); i++) {
			if (blob.cur[i] > 0 && Dungeon.isCellVisible(i)) {
				float x = ((level.cellX(i)) + RandomVisual.Float()) * size;
				float y = ((level.cellY(i)) + RandomVisual.Float()) * size;

				y+= Gizmo.isometricShift();
				factory.emit( this, index, x, y );
			}
		}
	}
}
