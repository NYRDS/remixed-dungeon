package com.watabou.pixeldungeon;

import com.nyrds.util.SeededRandom;
import com.watabou.gltextures.TextureCache;
import com.watabou.noosa.CompositeImage;
import com.watabou.noosa.Image;
import com.watabou.noosa.Tilemap;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.levels.Terrain;
import com.watabou.pixeldungeon.levels.TerrainFlags;
import com.watabou.pixeldungeon.utils.Utils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;

/**
 * Created by mike on 15.02.2018.
 * This file is part of Remixed Pixel Dungeon.
 */

public class XyzDungeonTilemap extends DungeonTilemap {

    public static final int TRANSPARENT = 173;
    private final Tilemap mWallsLayer;
    private final Tilemap mDecoLayer;
    private final Tilemap mRoofLayer;
    private final Tilemap mCornersLayer;
    private final Tilemap mDoorsLayer;

    private final Level level;

    private final int[] mWallsMap;
    private final int[] mDecoMap;
    private final int[] mRoofMap;
    private final int[] mCornersMap;
    private final int[] mDoorsMap;

    private final DungeonTilemap roofTilemap;
    private final DungeonTilemap doorTilemap;

    final SeededRandom random = new SeededRandom();

    private final int mSize;
    private final int mWidth;

    public XyzDungeonTilemap(Level level, String tiles) {
        super(level, tiles);
        this.level = level;

        mWidth = level.getWidth();
        mSize = mWidth * level.getHeight();

        data = new int[mSize];

        map(buildGroundMap(), mWidth);

        mWallsLayer = new Tilemap(tiles, TextureCache.getFilm(tiles, SIZE, SIZE));
        mDecoLayer = new Tilemap(tiles, TextureCache.getFilm(tiles, SIZE, SIZE));
        mRoofLayer = new Tilemap(tiles, TextureCache.getFilm(tiles, SIZE, SIZE));

        mCornersLayer = new Tilemap(tiles, TextureCache.getFilm(tiles, SIZE, SIZE));
        mDoorsLayer = new Tilemap(tiles, TextureCache.getFilm(tiles, SIZE, SIZE));

        mWallsMap = new int[mSize];
        mDecoMap = new int[mSize];
        mRoofMap = new int[mSize];
        mCornersMap = new int[mSize];
        mDoorsMap = new int[mSize];

        mWallsLayer.map(buildWallsMap(), mWidth);
        mDecoLayer.map(buildDecoMap(), mWidth);
        mRoofLayer.map(buildRoofMap(), mWidth);
        mCornersLayer.map(buildCornersMap(), mWidth);
        mDoorsLayer.map(buildDoorsMap(), mWidth);

        roofTilemap = new XyzRoofTileMap(level, tiles);
        doorTilemap = new XyzDoorTileMap(level, tiles);
    }
    
    private int[] buildDecoMap() {
        for (int i = 0; i < mDecoMap.length; i++) {
            mDecoMap[i] = currentDecoCell(i);
        }

        return mDecoMap;
    }

    private int[] buildDoorsMap() {
        for (int i = 0; i < mDoorsMap.length; i++) {
            mDoorsMap[i] = currentDoorsCell(i);
        }

        return mDoorsMap;
    }

    private int[] buildCornersMap() {
        for (int i = 0; i < mCornersMap.length; i++) {
            mCornersMap[i] = currentCornersCell(i);
        }

        return mCornersMap;
    }

    private int[] buildRoofMap() {

        for (int i = 0; i < mRoofMap.length; i++) {
            mRoofMap[i] = currentRoofCell(i);
        }

        return mRoofMap;
    }

    private int[] buildWallsMap() {
        for (int i = 0; i < mWallsMap.length; i++) {
            mWallsMap[i] = currentWallsCell(i);
        }

        return mWallsMap;
    }

    @Override
    public Image tile(int pos) {
        CompositeImage img = new CompositeImage(getTexture());
        
        var tileset = getTileset();
        
        img.frame(tileset.get(data[pos]));

        Image wall = new Image(getTexture());
        wall.frame(tileset.get(mWallsMap[pos]));

        img.addLayer(wall);

        Image deco = new Image(getTexture());
        deco.frame(tileset.get(mDecoMap[pos]));

        img.addLayer(deco);

        Image roof = new Image(getTexture());
        roof.frame(tileset.get(mRoofMap[pos]));

        img.addLayer(roof);

        Image corner = new Image(getTexture());
        corner.frame(tileset.get(mCornersMap[pos]));

        img.addLayer(corner);

        Image doors = new Image(getTexture());
        doors.frame(tileset.get(mDoorsMap[pos]));

        img.addLayer(doors);


        return img;
    }


    private final Integer[] floorTiles = {48, 49, 50};
    private final Integer[] floorSpTiles = {112, 113, 114};

    private int currentBaseCell(int cell) {

        if(level.map[cell] >= Terrain.WATER_TILES) {
            int tile = 208;
            for (int j = 0; j < Level.NEIGHBOURS4.length; j++) {
                final int mapTile = level.map[cell + Level.NEIGHBOURS4[j]];
                if ((TerrainFlags.flags[mapTile]
                        & (TerrainFlags.LIQUID | TerrainFlags.PIT | TerrainFlags.SOLID))!= 0
                        && !(mapTile == Terrain.DOOR || mapTile == Terrain.OPEN_DOOR)) {
                    tile += 1 << j;
                }
            }

            return tile;
        }

        if(TerrainFlags.is(level.map[cell], TerrainFlags.PIT)) {
            return TRANSPARENT;
        }

        if (level.map[cell] == Terrain.EMPTY_SP) {
            return random.oneOf(cell, floorSpTiles);
        }

        return random.oneOf(cell, floorTiles);
    }

    private final Integer[] wallSTiles = {32, 33, 34};
    private final Integer[] wallVerticalTiles = {0, 16};

    private final Integer[] wallVerticalCrossTiles = {3, 19};
    private final Integer[] wallVerticalLeftTiles = {2, 18};
    private final Integer[] wallVerticalRightTiles = {1, 17};

    private final Integer[] wallVerticalCrossSolidTiles = {128};
    private final Integer[] wallVerticalLeftSolidTiles = {5, 21};
    private final Integer[] wallVerticalRightSolidTiles = {4, 20};

    private final Integer[] w7_23 = {7, 23};
    private final Integer[] w6_22 = {6, 22};

    interface isTileKind {
        boolean is(int cell);
    }
    
    private int currentWallsCell(int cell) {

        if (isWallCell(cell)) {
            return wallTileKind(cell, this::isAnyWallCell);
        }


        if(isSpWallCell(cell)) {
            int ret = wallTileKind(cell, this::isAnyWallCell);
            if(ret != 128) {
                return ret + 64;
            }
            return ret;
        }


        return TRANSPARENT;
    }

    private int wallTileKind(int cell, isTileKind is) {
        final boolean c_plus_w = is.is(cell + mWidth);

        if (!c_plus_w) {
            return random.oneOf(cell,wallSTiles);
        }

        final boolean c_plus_w_minus_1 = is.is(cell + mWidth - 1);
        final boolean c_plus_w_plus_1 = is.is(cell + mWidth + 1);

        final boolean c_minus_1 = is.is(cell - 1);
        final boolean c_plus_1 = is.is(cell + 1);

        if (c_plus_w_minus_1 && c_plus_w_plus_1
                && !c_minus_1 && !c_plus_1
        ) {

            return random.oneOf(cell,wallVerticalCrossTiles);
        }

        if (c_plus_w_minus_1 && c_plus_w_plus_1 && !c_minus_1
        ) {
            return random.oneOf(cell,w6_22);
        }

        if (c_plus_w_minus_1 && c_plus_w_plus_1 && !c_plus_1
        ) {
            return random.oneOf(cell,w7_23);
        }

        if (!c_plus_w_minus_1 && !c_plus_w_plus_1) {
            return random.oneOf(cell,wallVerticalTiles);
        }

        if (!c_plus_w_minus_1) {
            if (c_plus_1) {
                return random.oneOf(cell,wallVerticalRightSolidTiles);
            }
            return random.oneOf(cell,wallVerticalRightTiles);
        }

        if (!c_plus_w_plus_1) {
            if (c_minus_1) {
                return random.oneOf(cell,wallVerticalLeftSolidTiles);
            }
            return random.oneOf(cell,wallVerticalLeftTiles);
        }

        return random.oneOf(cell,wallVerticalCrossSolidTiles);
    }

    boolean isAnyWallCell(int cell) {
        if(!level.cellValid(cell)) {
            return true;
        }

        if (!level.mapped[cell]) {
            return true;
        }

        return isSpWallCell(cell) || isWallCell(cell);
    }

    boolean isSpWallCell(int cell) {
        if (!level.cellValid(cell)) {
            return true;
        }

        switch (level.map[cell]) {
            case Terrain.BOOKSHELF:
            case Terrain.SECRET_DOOR:
                return true;
        }

        return false;
    }
    
    boolean isWallCell(int cell) {
        if (!level.cellValid(cell)) {
            return true;
        }

        switch (level.map[cell]) {
            case Terrain.WALL:
            case Terrain.WALL_DECO:
            case Terrain.SECRET_DOOR:
                return true;
        }
        return false;
    }


    private final Integer[] roofNTiles = {11, 27};
    private final Integer[] roofNTilesRight = {9, 25};
    private final Integer[] roofNTilesLeft = {10, 26};
    private final Integer[] roofNTilesCross = {8, 24};


    private int currentRoofCell(int cell) {

        int cellS = cell + mWidth;

        if (isWallCell(cellS)) {
            if (!isAnyWallCell(cell)) {
                return roofCellKind(cellS);
            }
        }

        if (isSpWallCell(cellS)) {
            if (!isAnyWallCell(cell)) {
                return roofCellKind(cellS) + 64;
            }
        }


        // FIX: Prevent unmapped doors from drawing their base roof
        if(isDoorCell(cell) && level.mapped[cell]) {
            if (isWallCell(cell + 1) && isWallCell(cell - 1)) {
                    return 58;
            }

            if (isWallCell(cell + mWidth) && isWallCell(cell - mWidth)) {
                    return 61;
            }
        }

        // FIX: Prevent unmapped doors from projecting their roof upward
        if(isDoorCell(cellS) && level.mapped[cellS]) {
            if (isWallCell(cellS +  1) && isWallCell(cellS - 1)) {
                return 42;
            }

            if (isWallCell(cellS + mWidth)  && isWallCell(cellS - mWidth)) {
                return 45;
            }
        }

        return TRANSPARENT;
    }

    private int roofCellKind(int cellS) {
        if (isAnyWallCell(cellS + 1) && isAnyWallCell(cellS - 1)) {
            return random.oneOf(cellS,roofNTilesCross);
        }

        if (isAnyWallCell(cellS - 1)) {
            return random.oneOf(cellS,roofNTilesLeft);
        }

        if (isAnyWallCell(cellS + 1)) {
            return random.oneOf(cellS,roofNTilesRight);
        }

        return random.oneOf(cellS,roofNTiles);
    }


    private int currentCornersCell(int cell) {
        // FIX: Prevent unmapped walls from drawing inner/outer corners
        if (!level.mapped[cell]) {
            return TRANSPARENT;
        }

        final boolean c_plus_w = isAnyWallCell(cell + mWidth);
        final boolean c_plus_1 = isAnyWallCell(cell + 1);
        final boolean c_plus_1_plus_w = isAnyWallCell(cell + 1 + mWidth);
        final boolean c_minus_1 = isAnyWallCell(cell - 1);
        final boolean c_minus_1_plus_w = isAnyWallCell(cell - 1 + mWidth);

        int x = cornerCellKind(c_plus_w, c_plus_1, c_plus_1_plus_w, c_minus_1, c_minus_1_plus_w);
        if(x== TRANSPARENT) {
            return TRANSPARENT;
        }

        if (isWallCell(cell)) {
            return x;
        }

        if (isSpWallCell(cell)) {
            return x + 64;
        }

        return TRANSPARENT;
    }


    private int cornerCellKind(boolean c_plus_w, boolean c_plus_1, boolean c_plus_1_plus_w, boolean c_minus_1, boolean c_minus_1_plus_w) {
        if (!c_plus_w) {
            if (!c_minus_1 && !c_plus_1) {
                return 30;
            }
            if (!c_minus_1) {
                return 28;
            }
            if (!c_plus_1) {
                return 29;
            }
        }

        if (c_plus_1 && c_plus_w && !c_plus_1_plus_w && c_minus_1 && !c_minus_1_plus_w) {
            return 14;
        }

        if (c_plus_1 && c_plus_w && !c_plus_1_plus_w) {
            return 13;
        }

        if (c_minus_1 && c_plus_w && !c_minus_1_plus_w) {
            return 12;
        }
        return TRANSPARENT;
    }

    private boolean isDoorCell(int cell) {
        if(!level.cellValid(cell)) {
            return false;
        }

        switch (level.map[cell]) {
            case Terrain.DOOR:
            case Terrain.OPEN_DOOR:
            case Terrain.LOCKED_DOOR:
                return true;
        }
        return false;
    }

    private int currentDoorsCell(int cell) {

        // FIX: Prevent unmapped doors from drawing their base
        if(isDoorCell(cell) && level.mapped[cell]) {
            if (isWallCell(cell + 1) && isWallCell(cell - 1)) {
                switch (level.map[cell]) {
                    case Terrain.DOOR:
                        return 56;
                    case Terrain.OPEN_DOOR:
                        return 58;
                    case Terrain.LOCKED_DOOR:
                        return 57;
                }
            }

            if (isWallCell(cell + mWidth) && isWallCell(cell - mWidth)) {
                switch (level.map[cell]) {
                    case Terrain.DOOR:
                        return 59;
                    case Terrain.OPEN_DOOR:
                        return 61;
                    case Terrain.LOCKED_DOOR:
                        return 60;
                }
            }
        }

        int cellS = cell + mWidth;

        // FIX: Prevent unmapped doors from projecting their top upward
        if(isDoorCell(cellS) && level.mapped[cellS]) {
            if (isWallCell(cellS +  1) && isWallCell(cellS - 1)) {
                switch (level.map[cellS]) {
                    case Terrain.DOOR:
                        return 40;
                    case Terrain.OPEN_DOOR:
                        return 42;
                    case Terrain.LOCKED_DOOR:
                        return 41;
                }
            }

            if (isWallCell(cellS + mWidth)  && isWallCell(cellS - mWidth)) {
                switch (level.map[cellS]) {
                    case Terrain.DOOR:
                        return 43;
                    case Terrain.OPEN_DOOR:
                        return 45;
                    case Terrain.LOCKED_DOOR:
                        return 44;
                }
            }
        }

        return TRANSPARENT;
    }

    private int currentDecoCell(int cell) {
        // FIX: Prevent unmapped decorations from bleeding into the FOW
        if (!level.mapped[cell]) {
            return TRANSPARENT;
        }

        switch (level.map[cell]) {
            case Terrain.ENTRANCE:
                return 133;
            case Terrain.EXIT:
                return 134;
            case Terrain.LOCKED_EXIT:
                return 136;
            case Terrain.UNLOCKED_EXIT:
                return 135;
            case Terrain.CHASM:
                return 128;
            case Terrain.CHASM_WALL:
                return 129;
            case Terrain.CHASM_FLOOR:
                return 130;
            case Terrain.CHASM_FLOOR_SP:
                return 131;
            case Terrain.CHASM_WATER:
                return 132;
            case Terrain.EMBERS:
                return random.oneOf(cell,16*12, 16*12 + 1,16*12 +2);
            case Terrain.GRASS:
                return random.oneOf(cell,195, 196, 197);
            case Terrain.HIGH_GRASS:
                return random.oneOf(cell,198, 199, 200);
            case Terrain.EMPTY_DECO:
                return random.oneOf(cell,144, 145, 146);
            case Terrain.WALL_DECO:
                if(Utils.isOneOf(mWallsMap[cell], wallSTiles)) {
                    return random.oneOf(cell, 160, 161, 162);
                }
            break;
        }
        return TRANSPARENT;

    }

    private int[] buildGroundMap() {
        for (int i = 0; i < data.length; i++) {
            data[i] = currentBaseCell(i);
        }

        return data;
    }


    @Override
    public void draw() {
        super.draw(); //floor
        mWallsLayer.draw();
        mDecoLayer.draw();
    }

    public void updateAll() {
        buildGroundMap();

        buildWallsMap();
        buildDecoMap();
        buildDoorsMap();
        buildCornersMap();
        buildRoofMap();

        final int height = level.getHeight();

        updateRegion().set(0, 0, mWidth, height);
        mWallsLayer.updateRegion().set(0, 0, mWidth, height);
        mDecoLayer.updateRegion().set(0, 0, mWidth, height);
        mRoofLayer.updateRegion().set(0, 0, mWidth, height);
        mCornersLayer.updateRegion().set(0, 0, mWidth, height);
        mDoorsLayer.updateRegion().set(0, 0, mWidth, height);

        rememberInputs();
    }

    // What the current*Cell functions read is level.map of a cell and of its
    // surroundings, and level.mapped of the cell and the one below it. So after
    // an observe - when only `mapped` moves - exactly the cells whose inputs
    // moved since the last update need recomputing, not the whole map: the full
    // rebuild was 83% of an observe on a 128x128 level, before the vertex rewrite.
    private int[] mapSeen;
    private boolean[] mappedSeen;
    private int[] touched;
    private int touchStamp;

    @Override
    public void updateChanged() {
        final int[] map = level.map;
        final boolean[] mapped = level.mapped;

        if (mapSeen == null || mapSeen.length != map.length) {
            updateAll();
            return;
        }

        touchStamp++;
        if (touchStamp == Integer.MAX_VALUE) {
            Arrays.fill(touched, 0);
            touchStamp = 1;
        }

        for (int cell = 0; cell < map.length; cell++) {
            if (mapSeen[cell] != map[cell]) {
                mapSeen[cell] = map[cell];

                // a cell's tile reads the map two rows around it
                touchAround(cell, 2);
            }

            if (mappedSeen[cell] != mapped[cell]) {
                mappedSeen[cell] = mapped[cell];

                // read by this cell, by the one above as its "cell below", and
                // by the next ring: an unmapped neighbour counts as a wall
                touchAround(cell, 1);
            }
        }
    }

    // cells whose tile differs from what its inputs say now - 0 when the map
    // is up to date; used by the headless benchmark to check updateChanged
    // against a full rebuild
    public int staleCells() {
        int stale = 0;
        for (int cell = 0; cell < data.length; cell++) {
            if (data[cell] != currentBaseCell(cell)
                    || mWallsMap[cell] != currentWallsCell(cell)
                    || mDecoMap[cell] != currentDecoCell(cell)
                    || mRoofMap[cell] != currentRoofCell(cell)
                    || mCornersMap[cell] != currentCornersCell(cell)
                    || mDoorsMap[cell] != currentDoorsCell(cell)) {
                stale++;
            }
        }
        return stale;
    }

    private void rememberInputs() {
        if (mapSeen == null || mapSeen.length != level.map.length) {
            mapSeen = new int[level.map.length];
            mappedSeen = new boolean[level.map.length];
            touched = new int[level.map.length];
        }
        System.arraycopy(level.map, 0, mapSeen, 0, mapSeen.length);
        System.arraycopy(level.mapped, 0, mappedSeen, 0, mappedSeen.length);
    }

    private void touchAround(int cell, int rows) {
        for (int dy = -rows; dy <= rows; dy++) {
            for (int dx = -rows; dx <= rows; dx++) {
                touch(cell + dy * mWidth + dx);
            }
        }
    }

    // any cell of the array, the border rows included - the full rebuild
    // computes those too (cellValid is false for them)
    private void touch(int cell) {
        if (cell >= 0 && cell < touched.length && touched[cell] != touchStamp) {
            touched[cell] = touchStamp;
            updateCell(cell, level);
        }
    }

    public void updateCell(int cell, Level level) {
        int x = level.cellX(cell);
        int y = level.cellY(cell);

        data[cell] = currentBaseCell(cell);
        mWallsMap[cell] = currentWallsCell(cell);
        mDecoMap[cell] = currentDecoCell(cell);
        mRoofMap[cell] = currentRoofCell(cell);
        mCornersMap[cell] = currentCornersCell(cell);
        mDoorsMap[cell] = currentDoorsCell(cell);

        updateRegion().union(x, y);
        mWallsLayer.updateRegion().union(x, y);
        mDecoLayer.updateRegion().union(x, y);
        mRoofLayer.updateRegion().union(x, y);
        mCornersLayer.updateRegion().union(x, y);
        mDoorsLayer.updateRegion().union(x, y);
    }


    @Override
    public void brightness(float value) {
        super.brightness(value);

        mWallsLayer.brightness(value);
        mDecoLayer.brightness(value);
        mRoofLayer.brightness(value);
        mCornersLayer.brightness(value);
        mDoorsLayer.brightness(value);
    }

    public DungeonTilemap roofTilemap() {
        return roofTilemap;
    }
    public DungeonTilemap doorTilemap() {
        return doorTilemap;
    }

    class XyzDoorTileMap extends DungeonTilemap {

        public XyzDoorTileMap(@NotNull Level level, String tiles) {
            super(level, tiles);
        }

        @Override
        public @Nullable Image tile(int pos) {
            return null;
        }

        @Override
        public void updateCell(int cell, Level level) { }

        @Override
        public void updateAll() { }

        @Override
        public void draw() {
            mDoorsLayer.draw();
        }
    }


    class XyzRoofTileMap extends DungeonTilemap {

        public XyzRoofTileMap(@NotNull Level level, String tiles) {
            super(level, tiles);
        }

        @Override
        public @Nullable Image tile(int pos) {
            return null;
        }

        @Override
        public void updateCell(int cell, Level level) { }

        @Override
        public void updateAll() { }

        @Override
        public void draw() {
            mRoofLayer.draw();
            mCornersLayer.draw();
        }
    }
}
