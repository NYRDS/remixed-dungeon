package com.watabou.noosa.particles;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.platform.gl.Gl;
import com.watabou.noosa.Gizmo;
import com.watabou.noosa.Group;
import com.watabou.noosa.Visual;
import com.watabou.utils.PointF;
import com.watabou.utils.RandomVisual;
import org.jetbrains.annotations.NotNull;

@LuaInterface
public class Emitter extends Group {

	protected boolean lightMode = false;

	public float x;
	public float y;
	public float width;
	public float height;

	protected Visual target;

	protected float interval;
	protected int quantity;

	public boolean on = false;

	public boolean autoKill = true;

	protected int count;
	protected float time;

	protected Factory factory;

	public void pos( float x, float y ) {
		pos( x, y, 0, 0 );
	}

	public void pos( PointF p ) {
		pos( p.x, p.y, 0, 0 );
	}

	public void pos( float x, float y, float width, float height ) {
		this.x = x;
		this.y = y + (isometricShift ? Gizmo.isometricShift() : 0);
		this.width = width;
		this.height = height;

		target = null;
	}

	public void pos( Visual target ) {
		this.target = target;
		x = target.x;
		y = target.y;
	}

	public void burst( Factory factory, int quantity ) {
		start( factory, 0, quantity );
	}

	public void pour( Factory factory, float interval ) {
		start( factory, interval, 0 );
	}

	public void start(@NotNull Factory factory, float interval, int quantity ) {

		if(!alive) {
			return;
		}

		this.factory = factory;
		this.lightMode = factory.lightMode();

		this.interval = interval;
		this.quantity = quantity;

		count = 0;
		time = RandomVisual.Float( interval );

		on = true;
	}

	@Override
	public void update() {

		if (on) {
			time += GameLoop.elapsed;
			while (time > interval) {
				time -= interval;
				emit( count );
				if (quantity > 0 && ++count >= quantity) {
					on = false;
					break;
				}
			}
		} else if (autoKill && countLiving() == 0) {
			kill();
		}

		super.update();
	}

	protected void emit( int index ) {
		if (target == null) {
			factory.emit(
					this,
					index,
					x + RandomVisual.Float( width ),
					y + RandomVisual.Float( height ) );
		} else {
			factory.emit(
					this,
					index,
					target.x + target.visualOffsetX() + RandomVisual.Float( target.visualWidth() ),
					target.y + target.visualOffsetY() + RandomVisual.Float( target.visualHeight() ) );
		}
	}

	@Override
	public void draw() {
		if (lightMode) {
			Gl.blendSrcAlphaOne();
			super.draw();
			Gl.blendSrcAlphaOneMinusAlpha();
		} else {
			super.draw();
		}
	}

	public void setIsometricShift(boolean isometricShift) {
        super.setIsometricShift(isometricShift);
    }

	abstract public static class Factory {

		abstract public void emit( Emitter emitter, int index, float x, float y );

		public boolean lightMode() {
			return false;
		}
	}
}
