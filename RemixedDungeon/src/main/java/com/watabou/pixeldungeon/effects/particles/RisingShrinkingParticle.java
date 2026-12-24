package com.watabou.pixeldungeon.effects.particles;

import com.watabou.noosa.particles.PixelParticle;

/**
 * Shared body of the rising shrinking sparks (Elmo/Flame): drift upward and
 * fade near the end of life. The emitter factory and the color stay on the
 * concrete classes (the factory is type-keyed).
 */
public abstract class RisingShrinkingParticle extends PixelParticle.Shrinking {

	protected RisingShrinkingParticle(int color) {
		color( color );
		lifespan = 0.6f;

		acc.set( 0, -80 );
	}

	public void reset( float x, float y ) {
		revive();

		this.setX(x);
		this.setY(y);

		left = lifespan;

		size = 4;
		speed.set( 0 );
	}

	@Override
	public void update() {
		super.update();
		float p = left / lifespan;
		am = p > 0.8f ? (1 - p) * 5 : 1;
	}
}
