
package com.watabou.pixeldungeon.sprites;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.mechanics.buffs.BuffFactory;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.audio.Sample;
import com.nyrds.platform.gl.NoosaScript;
import com.watabou.gltextures.TextureCache;
import com.watabou.noosa.Image;
import com.watabou.noosa.MovieClip;
import com.watabou.noosa.TextureFilm;
import com.watabou.pixeldungeon.Assets;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.DungeonTilemap;
import com.watabou.pixeldungeon.effects.CellEmitter;
import com.watabou.pixeldungeon.effects.Speck;
import com.watabou.pixeldungeon.items.Gold;
import com.watabou.pixeldungeon.items.Heap;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.utils.PointF;
import com.watabou.utils.RandomVisual;
import lombok.val;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

@LuaInterface
public class ItemSprite extends MovieClip {

	public static final int SIZE = 16;

	private static final float DROP_INTERVAL = 0.4f;

	protected TextureFilm film;

	protected Heap heap;

	// mimic heap revealed by mind vision swaps its chest look for a "?" -
	// cached to avoid re-viewing every frame
	private boolean mimicExposed;

	@Nullable
	private Glowing glowing;

	private Image overlay;

	private float   phase;
	private boolean glowUp;

	private float dropInterval;

	public ItemSprite() {
		this(Assets.ITEMS, ItemSpriteSheet.SMTH, null);
	}

	public ItemSprite(@NotNull Item item) {
		super();
		view(item);
	}

	public ItemSprite(String file, int imageIndex, Glowing glowing) {
		super();
		view(file, imageIndex, glowing);
	}

	public ItemSprite(Heap heap) {
		super();
		setIsometricShift(true);
		link(heap);
	}

	private void updateTexture(String file) {
		texture(file);
		film = TextureCache.getFilm(texture, SIZE, SIZE);
	}

	protected void originToCenter() {
		setOrigin(scale.x * SIZE / 2, scale.y * SIZE / 2);
	}

	public void link(@NotNull Heap heap) {
		this.heap = heap;
		float scale = heap.scale();
		setScaleXY(scale, scale);
		if(heap.type == Heap.Type.HEAP) {
			view(heap.peek());
		} else {
			view(heap.imageFile(), heap.image(), heap.glowing());
		}
		place(heap.pos);
	}

	@Override
	public void kill() {
		super.kill();
		heap = null;
	}

	@Override
	public void revive() {
		super.revive();

		speed.set(0);
		acc.set(0);
		dropInterval = 0;

		heap = null;
	}


	protected PointF worldToCamera(int cell) {
		final int csize = DungeonTilemap.SIZE;

		return new PointF(
				Dungeon.level.cellX(cell) * csize + (csize - SIZE * scale.x) * 0.5f,
				Dungeon.level.cellY(cell) * csize + (csize - SIZE * scale.y) * 0.5f
		);
	}

	public void place(int p) {
		point(worldToCamera(p));
	}

	public void drop() {
		if (heap != null && heap.isEmpty()) {
			return;
		}

		dropInterval = DROP_INTERVAL;

		speed.set(0, -100);
		acc.set(0, -speed.y / DROP_INTERVAL * 2);

		if (getVisible() && heap != null && heap.peek() instanceof Gold) {
			CellEmitter.center(heap.pos).burst(Speck.factory(Speck.COIN), 5);
			Sample.INSTANCE.play(Assets.SND_GOLD, 1, 1, RandomVisual.Float(0.9f, 1.1f));
		}
	}

	public void drop(int from) {
		if (heap!= null && heap.pos == from) {
			drop();
		} else {
			float px = x;
			float py = y;
			drop();
			place(from);
			speed.offset((px - x) / DROP_INTERVAL, (py - y) / DROP_INTERVAL);
		}
	}

	public ItemSprite view(@NotNull Item item) {

		if(item.overlayIndex()>=0) {
			overlay = new Image(item.overlayFile(),16,item.overlayIndex());
		} else {
			overlay = null;
		}

		val customImage = item.getCustomImage();
		if(customImage!= null) {
			if (noGlow(this.glowing = item.glowing())) {
				resetColor();
			}
			copy(customImage);
			setScaleXY(customImage.scale.x, customImage.scale.y);
			return this;
		}

		return view(item.imageFile(), item.image(), item.glowing());
	}

	public ItemSprite view(String file, int image, Glowing glowing) {
		updateTexture(file);
		try {
			frame(film.get(image));
		} catch (Exception e) {
			view(Assets.ITEMS, ItemSpriteSheet.SMTH, null);
			EventCollector.logException("Something wrong with "+file+" frame: "+ image);
		}
		if (noGlow(this.glowing = glowing)) {
			resetColor();
		}
		return this;
	}

	// caveman: NO_GLOWING sentinel (lua items without a glow) must clear the
	// tint channels too - otherwise the previous item's last glow frame stays
	// frozen on the heap sprite after the glowing item is picked up
	private static boolean noGlow(Glowing glowing) {
		return glowing == null || glowing == Glowing.NO_GLOWING;
	}

	@Override
	public void update() {
		super.update();

		// Visibility
		setVisible(heap == null || Dungeon.isCellVisible(heap.pos));

		// a disguised mimic under mind vision is sensed as a creature: render it
		// as an unknown box instead of the chest it pretends to be
		if (heap != null && heap.type == Heap.Type.MIMIC && Dungeon.hero() != null) {
			boolean exposed = Dungeon.hero().buffLevel(BuffFactory.MIND_VISION) > 0;
			if (exposed != mimicExposed) {
				mimicExposed = exposed;
				if (exposed) {
					view(Assets.ITEMS, ItemSpriteSheet.SMTH, null);
				} else {
					// back to the real disguise look (its imageFile may differ
					// from items.png, e.g. the big chest frames)
					view(heap.imageFile(), heap.image(), heap.glowing());
				}
			}
		}

		// Dropping
		final float elapsed = GameLoop.elapsed;
		if (dropInterval > 0 && (dropInterval -= elapsed) <= 0) {

			speed.set(0);
			acc.set(0);
			place(heap.pos);

			if (Dungeon.level.water[heap.pos]) {
				GameScene.ripple(heap.pos);
			}
		}

		if (getVisible())
			if (glowing != null && glowing != Glowing.NO_GLOWING) {
				if (glowUp && (phase += elapsed) > glowing.period) {
					glowUp = false;
					phase = glowing.period;
				} else if (!glowUp && (phase -= elapsed) < 0) {
					glowUp = true;
					phase = 0;
				}

				float value = phase / glowing.period * 0.6f;

				rm = gm = bm = 1 - value;
				ra = glowing.red * value;
				ga = glowing.green * value;
				ba = glowing.blue * value;
			}
	}

	@Override
	public void draw() {
		super.draw();

		if(overlay != null) {
			NoosaScript script = NoosaScript.get();

			overlay.texture.bind();
			overlay.updateVerticesBuffer();
			script.drawQuad(overlay.getVerticesBuffer());
		}
	}
}
