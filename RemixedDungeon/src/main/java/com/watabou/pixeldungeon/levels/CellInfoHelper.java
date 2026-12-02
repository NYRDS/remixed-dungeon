package com.watabou.pixeldungeon.levels;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.levels.objects.LevelObject;
import com.nyrds.pixeldungeon.levels.objects.sprites.LevelObjectSprite;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.utils.CharsList;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.Util;
import com.watabou.noosa.Image;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.DungeonTilemap;
import com.watabou.pixeldungeon.actors.blobs.Blob;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.utils.Utils;
import java.util.Map;

/**
 * Data assembly for the cell-examine popup (scripts/windows/infoCell.lua,
 * Wnd migration r6c - the window is lua, the java WndInfoCell is gone).
 * The title/desc/icon logic is level data (tile names, blob descs, object
 * sprites), the same the java window assembled inline.
 */
@LuaInterface
public class CellInfoHelper {

    // the title: the visible level object's name, else the tile name
    @LuaInterface
    public static String title(Level level, int cell) {
        LevelObject obj = level.getTopLevelObject(cell);
        final boolean haveVisibleObject = obj != null && !obj.secret();

        if (haveVisibleObject) {
            return obj.name();
        }
        return level.tileNameByCell(cell);
    }

    // the description: tile desc + visible-object desc + blob tile descs
    // (+ the cell dump in debug builds, like the java window did)
    @LuaInterface
    public static String desc(Level level, int cell) {
        LevelObject obj = level.getTopLevelObject(cell);
        final boolean haveVisibleObject = obj != null && !obj.secret();

        int tile = level.getTileType(cell);
        StringBuilder desc = new StringBuilder(level.tileDescByCell(cell));

        if (haveVisibleObject) {
            desc = new StringBuilder(obj.desc());
        }

        for (Map.Entry<String, Blob> entry : level.blobs.entrySet()) {
            Blob blob = entry.getValue();
            if (blob.cur[cell] > 0 && blob.tileDesc() != null) {
                if (desc.length() > 0) {
                    desc.append('\n');
                }
                desc.append(blob.tileDesc());
            }
        }

        if (Util.isDebug()) {
            desc.append(Utils.format("\n\ncell: %d x: %d y: %d", cell, level.cellX(cell), level.cellY(cell)));
            desc.append(Utils.format("\ntile: %d", tile));
            desc.append(Utils.format("\npassable: %b", level.passable[cell]));
            desc.append(Utils.format("\navoid: %b", level.avoid[cell]));
            desc.append(Utils.format("\nsolid: %b", level.solid[cell]));
            desc.append(Utils.format("\nflammable: %b", level.flammable[cell]));
            desc.append(Utils.format("\nvisible: %b", Dungeon.visible[cell]));
            desc.append(Utils.format("\nvisited: %b", level.visited[cell]));
            desc.append(Utils.format("\nmapped: %b", level.mapped[cell]));

            if (obj != null) {
                desc.append(Utils.format("\nlo: %s layer: %d", obj.getEntityKind(), obj.getLayer()));
                desc.append(Utils.format("\nnonPassable: %b", obj.nonPassable(CharsList.DUMMY)));
                desc.append(Utils.format("\nsecret: %b", obj.secret()));
            }
        }

        if (desc.length() > 0) {
            return desc.toString();
        }
        return StringsManager.getVar(R.string.WndInfoCell_Nothing);
    }

    // a ready title-bar icon for the cell: the level object's sprite (scaled
    // to the tile) when one is visible, the animated water texture on water,
    // else the tile image
    @LuaInterface
    public static Image icon(Level level, int cell) {
        LevelObject obj = level.getTopLevelObject(cell);
        final boolean haveVisibleObject = obj != null && !obj.secret();

        if (haveVisibleObject) {
            LevelObjectSprite sprite = new LevelObjectSprite();
            sprite.reset(obj);
            float xs = obj.getSpriteXS();
            float ys = obj.getSpriteYS();
            sprite.setPos(-(xs - DungeonTilemap.SIZE) / 2, -(ys - DungeonTilemap.SIZE) / 2);
            sprite.setScaleXY(DungeonTilemap.SIZE / xs, DungeonTilemap.SIZE / ys);
            sprite.setIsometricShift(false);
            return sprite;
        }

        int tile = level.getTileType(cell);
        if (tile == Terrain.WATER) {
            Image water = new Image(level.getWaterTex());
            water.frame(0, 0, DungeonTilemap.SIZE, DungeonTilemap.SIZE);
            return water;
        }
        return GameScene.getTile(cell);
    }
}
