package com.nyrds.pixeldungeon.effects;

import com.nyrds.LuaInterface;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.effects.CellFadeImage;
import com.watabou.pixeldungeon.effects.Effects;

public class Devour extends CellFadeImage {

	public Devour() {
		super( Effects.Type.DEVOUR );
	}

	@LuaInterface
	public static void hit( Char ch ) {
		hit( ch, 0 );
	}
	
	public static void hit( Char ch, float angle ) {
		Devour w = (Devour)ch.getSprite().getParent().recycle( Devour.class );
		ch.getSprite().getParent().bringToFront( w );
		w.reset( ch.getPos() );
		w.setAngle(angle);
	}
}
