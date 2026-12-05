package com.watabou.pixeldungeon.ui;

import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.windows.ScriptedWindow;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.Util;
import com.watabou.noosa.Image;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.items.Heap;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.scenes.CellSelector;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.windows.WndMessage;
import org.jetbrains.annotations.NotNull;

public class InformerCellListener implements CellSelector.Listener {
    @Override
    public void onSelect(Integer cell, @NotNull Char selector) {
        if (cell == null) {
            return;
        }

        Level level = selector.level();

        if (!level.cellValid(cell) && !level.visited[cell] && !level.mapped[cell] && !Util.isDebug()) {
            GameScene.show(new WndMessage(StringsManager.getVar(R.string.Toolbar_Info1)));
            return;
        }

        if (!Dungeon.isCellVisible(cell)) {
            GameScene.show(ScriptedWindow.show("infoCell", cell));
            return;
        }

        if (cell == Dungeon.hero().getPos()) {
            GameScene.show(ScriptedWindow.show("charWnd", Dungeon.hero(), Dungeon.hero()));
            return;
        }

        Mob mob = (Mob) Actor.findChar(cell);
        if (mob != null) {
            GameScene.show(ScriptedWindow.show("charWnd", mob, selector));
            return;
        }

        Heap heap = level.getHeap(cell);
        if (heap != null) {
            GameScene.show(ScriptedWindow.showMethod("infoItem", "showHeap", heap));
            return;
        }

        GameScene.show(ScriptedWindow.show("infoCell", cell));
    }

    @Override
    public String prompt() {
        return StringsManager.getVar(R.string.Toolbar_Info2);
    }

    @Override
    public Image icon() {
        return null;
    }

    public boolean mayBeCanceled() {
        return true;
    }
}
