
package com.watabou.pixeldungeon.effects;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.platform.EventCollector;
import com.watabou.noosa.Visual;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.sprites.CharSprite;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.utils.PointF;
import org.jetbrains.annotations.NotNull;

public class Pushing extends Actor {

	private final Char ch;
	private final int from;
	private final int to;
	
	private Effect effect;
	
	public Pushing(@NotNull Char ch, int from, int to ) {
		this.ch = ch;
		this.from = from;
		this.to = to;
	}
	
	@Override
	protected void act() {
		if (effect == null) {
			effect = new Effect();
		}
		if (!Dungeon.realtime() && ch.valid()) {
			// MP lockstep (bd cvrq): the pushed char lands HERE, in queue
			// order - Level.spawnMob relies on this landing to move the mob
			// off fromCell, and a frame-paced one made that transient stretch
			// over wall-clock frames (c996 class). The glide below is
			// presentation-only. (Headless chars have no sprite: the old
			// Effect guard skipped the landing entirely.)
			ch.placeTo(to);
		}
		deactivateActor();
	}

	private class Effect extends Visual {

		private static final float DELAY = 0.15f;
		
		private PointF end;
		
		private float delay;
		
		Effect() {
			super( 0, 0, 0, 0 );

			if(ch==null) {
				EventCollector.logException("pushing null char");
				Actor.remove( Pushing.this );
				return;
			}

			if(!ch.valid()) {
				EventCollector.logException("pushing dummy char");
				Actor.remove( Pushing.this );
				return;
			}

			Actor.add(ch);
			if(!ch.hasSprite() ||ch.getSprite().getParent()==null) {
				EventCollector.logException("pushing orphaned char");
				Actor.remove( Pushing.this );
				return;
			}

			GLog.debug("pushing %s (%d) %d->%d", ch, ch.getPos(), from, to);
			CharSprite sprite = ch.getSprite();

			sprite.point(point( sprite.worldToCamera( from ) ));
			end = sprite.worldToCamera( to );
			
			speed.set( 2 * (end.x - getX()) / DELAY, 2 * (end.y - getY()) / DELAY );
			acc.set( -speed.x / DELAY, -speed.y / DELAY );
			
			delay = 0;

			GameScene.addToMobLayer( this );
		}
		
		@Override
		public void update() {
			super.update();
			CharSprite sprite = ch.getSprite();
			if ((delay += GameLoop.elapsed) < DELAY) {
				sprite.setX(getX());
				sprite.setY(getY());
			} else {
				GLog.debug("pushing %s (%d) %d->%d complete", ch, ch.getPos(), from, to);
				killAndErase();
				Actor.remove( Pushing.this );
				if (Dungeon.realtime()) {
					// legacy frame-paced landing (see Pushing.act)
					ch.placeTo(to);
					sprite.place(to);
					next();
				} else {
					// MP lockstep: landed in Pushing.act already - snap the
					// sprite to the destination and go
					sprite.place(to);
				}
			}
		}
	}

}
