
package com.watabou.pixeldungeon.effects.particles;

import com.nyrds.LuaInterface;
import com.watabou.noosa.particles.Emitter;
import com.watabou.noosa.particles.Emitter.Factory;

@LuaInterface
public class FlameParticle extends RisingShrinkingParticle {
	
	public static final Emitter.Factory FACTORY = new Factory() {	
		@Override
		public void emit( Emitter emitter, int index, float x, float y ) {
			((FlameParticle)emitter.recycle( FlameParticle.class )).reset( x, y );
		}
		@Override
		public boolean lightMode() {
			return true;
		}
	};
	
	public FlameParticle() {
		super( 0xEE7722 );
	}
}