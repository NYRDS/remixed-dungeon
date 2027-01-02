package com.nyrds.pixeldungeon.levels.objects;

import androidx.annotation.Keep;

import com.nyrds.Packable;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.util.StringsManager;
import com.watabou.pixeldungeon.actors.Char;

/**
 * A target tile of a Sokoban puzzle. It is purely visual/marker: the board state
 * (walls, goals, crates) lives in the crate objects of the same board.
 */
public class SokobanGoal extends LevelObject {

    @Packable
    public int boardLeft;

    @Packable
    public int boardTop;

    @Packable
    public int boardWidth;

    @Packable
    public int boardHeight;

    @Keep
    public SokobanGoal() {
        this(0);
    }

    public SokobanGoal(int pos) {
        super(pos);
        layer = 1;
        imageIndex = 116;
        textureFile = "levelObjects/objects.png";
    }

    @Override
    public boolean nonPassable(Char ch) {
        return false;
    }

    @Override
    public boolean ignoreIsometricShift() {
        return true;
    }

    @Override
    public String name() {
        return StringsManager.getVar(R.string.Sokoban_Goal_Name);
    }

    @Override
    public String desc() {
        return StringsManager.getVar(R.string.Sokoban_Goal_Desc);
    }
}
