
package com.watabou.pixeldungeon;

import com.nyrds.LuaInterface;
import com.watabou.gltextures.TextureCache;
import com.watabou.noosa.Image;
import com.watabou.noosa.TextureFilm;
import com.watabou.noosa.Tilemap;
import com.watabou.noosa.tweeners.AlphaTweener;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.utils.Point;
import com.watabou.utils.PointF;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public abstract class DungeonTilemap extends Tilemap {

	public static final int SIZE = 16;
	public static final String XYZ = "xyz";

	static protected Level level;


	public DungeonTilemap(@NotNull Level level, String tiles ) {
		super(tiles, TextureCache.getFilm(tiles, SIZE, SIZE));
		DungeonTilemap.level = level;

		map(level.map, level.getWidth());
	}


	static public @NotNull DungeonTilemap factory(Level level) {
		String tiles = level.getTilesTex();

		TextureFilm probe = TextureCache.getFilm(tiles, SIZE, SIZE);


		if (tiles.contains("_xyz")) {
			return new XyzDungeonTilemap(level, tiles);
		}


		if(probe.size() == 256) {
			return new VariativeDungeonTilemap(level, tiles);
		}

		return new ClassicDungeonTilemap(level, tiles);
	}


	@LuaInterface
	static public int getDecoTileForTerrain(Level level, int cell, int terrain) {
		String tiles = level.getTilesTex();

		TextureFilm probe = TextureCache.getFilm(tiles, SIZE, SIZE);

		if(probe.size() == 256) {
			return VariativeDungeonTilemap.getDecoTileForTerrain(level, cell, terrain);
		}

		return terrain;
	}

	@LuaInterface
	static public @NotNull String kind(Level level) {
		String tiles = level.getTilesTex();

		TextureFilm probe = TextureCache.getFilm(tiles, SIZE, SIZE);

		if (tiles.contains("_xyz")) {
			return XYZ;
		}

		if(probe.size() == 256) {
			return "x";
		}

		return "classic";
	}


	public int screenToTile(int x, int y) {
		Point p = camera().screenToCamera(x, y).offset(this.point().negate()).invScale(SIZE).floor();
		return level.cell(p.x, p.y);
	}

	@Override
	public boolean overlapsPoint(float x, float y) {
		return true;
	}

	public void discover(int pos) {

		final Image tile = tile(pos);

		if(tile==null) {
			return;
		}

		tile.point(tileToWorld(pos));

		// For bright mode
		tile.rm = tile.gm = tile.bm = rm;
		tile.ra = tile.ga = tile.ba = ra;
		getParent().add(tile);

		getParent().add(new AlphaTweener(tile, 0, 0.6f) {
			protected void onComplete() {
				tile.killAndErase();
				killAndErase();
			}
		});

	}

	@Nullable
	public abstract Image tile(int pos);

	public static PointF tileToWorld(int pos) {
		// render-static is null in headless (no tilemap built); fall back
		// to the logic level so lua-driven effects stay no-op-safe
		Level lvl = level != null ? level : Dungeon.level;
		return new PointF(lvl.cellX(pos), lvl.cellY(pos)).scale(SIZE);
	}

	@Contract("_ -> new")
	public static @NotNull PointF tileCenterToWorld(int pos) {
		Level lvl = level != null ? level : Dungeon.level;
		return new PointF((lvl.cellX(pos) + 0.5f) * SIZE,
				(lvl.cellY(pos) + 0.5f) * SIZE);
	}

	@Override
	public boolean overlapsScreenPoint(int x, int y) {
		return true;
	}

	public abstract void updateCell(int cell, Level level);

	public abstract void updateAll();

	// bring the map up to date with the level; a full rebuild unless the map
	// knows how to find the cells that moved
	public void updateChanged() {
		updateAll();
	}

}
