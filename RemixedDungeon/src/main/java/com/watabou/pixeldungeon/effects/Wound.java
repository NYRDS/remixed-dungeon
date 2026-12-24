
package com.watabou.pixeldungeon.effects;

import com.nyrds.LuaInterface;
import com.watabou.noosa.Group;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.scenes.GameScene;

public class Wound extends CellFadeImage {

	public Wound() {
		super( Effects.Type.WOUND );
	}

	@LuaInterface
	public static void hit( Char ch ) {
		hit( ch.getPos() );
	}

	@LuaInterface
	public static void hit( Char ch, float angle ) {
		hit( ch.getPos(), angle );
	}

	@LuaInterface
	public static void hit( int pos ) {
		hit( pos, 0 );
	}

	@LuaInterface
	public static void hit( int pos, float angle ) {
		Group layer = GameScene.getMobsLayer();
		if (layer==null) {
			return;
		}

		Wound w = (Wound)layer.recycle( Wound.class );
		layer.bringToFront( w );
		w.reset( pos );
		w.setAngle(angle);
	}
}
