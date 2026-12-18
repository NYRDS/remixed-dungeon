package com.nyrds.pixeldungeon.effects.emitters;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.platform.gl.Gl;
import com.watabou.noosa.Group;
import com.watabou.noosa.particles.PixelParticle;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.DungeonTilemap;
import com.watabou.utils.PointF;
import com.watabou.utils.RandomVisual;

/**
 * The Halls fire-stream visual (was a private inner class of HallsLevel,
 * moved to the emitters package 12-18 so the level kind-script visuals map
 * can reference it: WATER = "Stream").
 */
public class Stream extends Group {

	private final int pos;

	private float delay;

	public Stream(int pos) {
		super();

		this.pos = pos;

		delay = RandomVisual.Float(2);
	}

	@Override
	public void update() {

		if (setVisible(Dungeon.isCellVisible(pos))) {

			super.update();

			if ((delay -= GameLoop.elapsed) <= 0) {

				delay = RandomVisual.Float(2);

				PointF p = DungeonTilemap.tileToWorld(pos);
				((FireParticle) recycle(FireParticle.class)).reset(
						p.x + RandomVisual.Float(DungeonTilemap.SIZE),
						p.y + RandomVisual.Float(DungeonTilemap.SIZE));
			}
		}
	}

	@Override
	public void draw() {
		Gl.blendSrcAlphaOne();
		super.draw();
		Gl.blendSrcAlphaOneMinusAlpha();
	}

	public static class FireParticle extends PixelParticle.Shrinking {

		public FireParticle() {
			super();

			color(0xEE7722);
			lifespan = 1f;

			acc.set(0, +80);
		}

		public void reset(float x, float y) {
			revive();

			this.setX(x);
			this.setY(y);

			left = lifespan;

			speed.set(0, -40);
			size = 4;
		}

		@Override
		public void update() {
			super.update();
			float p = left / lifespan;
			am = p > 0.8f ? (1 - p) * 5 : 1;
		}
	}
}
