package com.watabou.pixeldungeon.effects;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.watabou.noosa.Image;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.DungeonTilemap;

/**
 * Shared body of the one-shot cell overlays (Wound/DeathStroke/Devour): an
 * Image centered on a cell that fades and stretches horizontally over
 * TIME_TO_FADE. The static hit() entry points stay on the concrete classes -
 * they pick different layers and null-guards.
 */
public abstract class CellFadeImage extends Image {

	private static final float TIME_TO_FADE = 0.8f;

	private float time;

	protected CellFadeImage(Effects.Type type) {
		super( Effects.get( type ) );
		setOrigin( width / 2, height / 2 );
	}

	public void reset( int p ) {
		revive();

		setX((Dungeon.level.cellX(p)) * DungeonTilemap.SIZE + (DungeonTilemap.SIZE - width) / 2);
		setY((Dungeon.level.cellY(p)) * DungeonTilemap.SIZE + (DungeonTilemap.SIZE - height) / 2);

		time = TIME_TO_FADE;
	}

	@Override
	public void update() {
		super.update();

		if ((time -= GameLoop.elapsed) <= 0) {
			kill();
		} else {
			float p = time / TIME_TO_FADE;
			alpha( p );
			setScaleX( 1 + p );
		}
	}
}
