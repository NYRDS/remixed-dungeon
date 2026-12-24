package com.nyrds.pixeldungeon.effects;

import com.nyrds.LuaInterface;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.effects.CellFadeImage;
import com.watabou.pixeldungeon.effects.Effects;

@LuaInterface
public class DeathStroke extends CellFadeImage {

	public DeathStroke() {
		super( Effects.Type.DEATHSTROKE );
	}

	@LuaInterface
	public static void hit( Char ch ) {
		hit( ch, 0 );
	}

	@LuaInterface
	public static void hit( Char ch, float angle ) {
		if (ch.getSprite().hasParent()) {
			DeathStroke w = (DeathStroke)ch.getSprite().getParent().recycle( DeathStroke.class );
			ch.getSprite().getParent().bringToFront( w );
			w.reset( ch.getPos() );
			w.setAngle(angle);
		}
	}
}
