package com.nyrds.pixeldungeon.levels.objects;

import androidx.annotation.Keep;

import com.nyrds.Packable;
import com.nyrds.pixeldungeon.items.Treasury;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.util.StringsManager;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.items.Heap;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.utils.GLog;

import java.util.ArrayList;
import java.util.List;

/**
 * Pushable crate of a Sokoban board. Every crate of a board carries a copy of the
 * immutable layout (walls/goals strings) plus its own start cell, which keeps the
 * state serializable with plain @Packable fields (BundleHelper has no long support).
 */
public class SokobanCrate extends LevelObject {

    @Packable
    public int boardLeft;

    @Packable
    public int boardTop;

    @Packable
    public int boardWidth;

    @Packable
    public int boardHeight;

    @Packable
    public int startPos;

    @Packable
    public int entryPos;

    @Packable
    public int rewardPos;

    @Packable
    public String walls;

    @Packable
    public String goals;

    @Packable
    public boolean solved;

    @Keep
    public SokobanCrate() {
        this(0);
    }

    public SokobanCrate(int pos) {
        super(pos);
        layer = 2;
        imageIndex = 118;
        textureFile = "levelObjects/objects.png";
    }

    @Override
    public boolean pushable(Char hero) {
        return !solved && hero instanceof Hero;
    }

    @Override
    public boolean push(Char chr) {
        if (!(chr instanceof Hero)) {
            return false;
        }
        if (!super.push(chr)) {
            return false;
        }

        Hero hero = (Hero) chr;
        List<SokobanCrate> crates = boardCrates();
        if (allOnGoals(crates)) {
            onSolved(hero, crates);
        } else if (deadlocked(crates)) {
            onFailed(hero, crates);
            // the crate was reset to its start cell (often the cell the hero
            // was about to step into) and the hero was teleported back to the
            // entrance - let Hero.getCloser abort the pending step
            return false;
        }
        return true;
    }

    @Override
    public boolean ignoreIsometricShift() {
        return true;
    }

    @Override
    public String name() {
        return StringsManager.getVar(R.string.Sokoban_Crate_Name);
    }

    @Override
    public String desc() {
        return StringsManager.getVar(R.string.Sokoban_Crate_Desc);
    }

    private List<SokobanCrate> boardCrates() {
        List<SokobanCrate> result = new ArrayList<>();
        Level level = level();
        for (LevelObject object : level.getAllLevelObjects()) {
            if (!(object instanceof SokobanCrate)) {
                continue;
            }
            SokobanCrate crate = (SokobanCrate) object;
            if (crate.boardLeft == boardLeft && crate.boardTop == boardTop
                    && crate.boardWidth == boardWidth && crate.boardHeight == boardHeight) {
                result.add(crate);
            }
        }
        return result;
    }

    private int localX(int pos) {
        return pos % level().getWidth() - boardLeft;
    }

    private int localY(int pos) {
        return pos / level().getWidth() - boardTop;
    }

    private boolean goalAt(int pos) {
        int x = localX(pos);
        int y = localY(pos);
        if (x < 0 || y < 0 || x >= boardWidth || y >= boardHeight) {
            return false;
        }
        return goals.charAt(y * boardWidth + x) == '1';
    }

    private boolean allOnGoals(List<SokobanCrate> crates) {
        if (crates.isEmpty()) {
            return false;
        }
        for (SokobanCrate crate : crates) {
            if (!goalAt(crate.pos)) {
                return false;
            }
        }
        return true;
    }

    private boolean blocked(List<SokobanCrate> crates, int x, int y) {
        if (x < 0 || y < 0 || x >= boardWidth || y >= boardHeight) {
            return true;
        }
        int local = y * boardWidth + x;
        if (walls.charAt(local) == '1') {
            return true;
        }
        Level level = level();
        int cell = (boardTop + y) * level.getWidth() + boardLeft + x;
        for (SokobanCrate crate : crates) {
            if (crate.pos == cell) {
                return true;
            }
        }
        return false;
    }

    private boolean deadlocked(List<SokobanCrate> crates) {
        for (SokobanCrate crate : crates) {
            if (goalAt(crate.pos)) {
                continue;
            }
            int x = localX(crate.pos);
            int y = localY(crate.pos);

            boolean up = blocked(crates, x, y - 1);
            boolean down = blocked(crates, x, y + 1);
            boolean left = blocked(crates, x - 1, y);
            boolean right = blocked(crates, x + 1, y);
            if ((up || down) && (left || right)) {
                return true;
            }

            // any 2x2 block of walls/crates containing an off-goal crate is frozen
            for (int dx = -1; dx <= 0; dx++) {
                for (int dy = -1; dy <= 0; dy++) {
                    if (blocked(crates, x + dx, y + dy)
                            && blocked(crates, x + dx + 1, y + dy)
                            && blocked(crates, x + dx, y + dy + 1)
                            && blocked(crates, x + dx + 1, y + dy + 1)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private void onSolved(Hero hero, List<SokobanCrate> crates) {
        for (SokobanCrate crate : crates) {
            crate.solved = true;
        }

        Level level = level();
        int prizeCell = findPrizeCell(level, hero);
        if (prizeCell != Level.INVALID_CELL) {
            level.drop(Treasury.weaponOrArmorPrize(3), prizeCell, Heap.Type.CHEST);
        }

        GameScene.flash(0xFFD700);
        GLog.h(StringsManager.getVar(R.string.Sokoban_Solved));
    }

    private int findPrizeCell(Level level, Hero hero) {
        if (level.cellValid(rewardPos)
                && rewardPos != hero.pos
                && level.isCellSafeForPrize(rewardPos)
                && level.getHeap(rewardPos) == null) {
            return rewardPos;
        }

        int width = level.getWidth();
        int height = level.getHeight();
        for (int r = 1; r < 8; r++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dx = -r; dx <= r; dx++) {
                    if (Math.abs(dx) != r && Math.abs(dy) != r) {
                        continue;
                    }
                    int x = hero.pos % width + dx;
                    int y = hero.pos / width + dy;
                    if (x < 0 || y < 0 || x >= width || y >= height) {
                        continue;
                    }
                    int cell = y * width + x;
                    if (cell != hero.pos
                            && level.isCellSafeForPrize(cell)
                            && level.getHeap(cell) == null) {
                        return cell;
                    }
                }
            }
        }
        return Level.INVALID_CELL;
    }

    private void onFailed(Hero hero, List<SokobanCrate> crates) {
        GameScene.flash(0xCC0000);
        GLog.h(StringsManager.getVar(R.string.Sokoban_Failed));

        if (hero.hp() > 1) {
            hero.damage(Math.min(10, hero.hp() - 1), this);
        }

        if (hero.pos != entryPos && level().cellValid(entryPos)) {
            hero.teleportTo(entryPos);
        }

        for (SokobanCrate crate : crates) {
            crate.solved = false;
            if (crate.pos != crate.startPos) {
                crate.setPos(crate.startPos);
                crate.level().levelObjectMoved(crate);
            }
        }
    }
}
