package com.watabou.pixeldungeon.ui;

import com.nyrds.lua.LuaEngine;
import com.nyrds.pixeldungeon.ml.R;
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
import org.luaj.vm2.lib.jse.CoerceJavaToLua;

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
            // the examine popup is scripts/windows/infoCell.lua (Wnd migration r6c)
            GameScene.show((Window) LuaEngine.require("scripts/windows/infoCell").get("show")
                    .call(CoerceJavaToLua.coerce(cell)).checkuserdata());
            return;
        }

        if (cell == Dungeon.hero.getPos()) {
            // the char window is scripts/windows/charWnd.lua (Wnd migration r7c)
            GameScene.show((Window) LuaEngine.require("scripts/windows/charWnd").get("show")
                    .call(CoerceJavaToLua.coerce(Dungeon.hero), CoerceJavaToLua.coerce(Dungeon.hero)).checkuserdata());
            return;
        }

        Mob mob = (Mob) Actor.findChar(cell);
        if (mob != null) {
            GameScene.show((Window) LuaEngine.require("scripts/windows/charWnd").get("show")
                    .call(CoerceJavaToLua.coerce(mob), CoerceJavaToLua.coerce(selector)).checkuserdata());
            return;
        }

        Heap heap = level.getHeap(cell);
        if (heap != null) {
            // the info popup is scripts/windows/infoItem.lua (Wnd migration r6b)
            GameScene.show((Window) LuaEngine.require("scripts/windows/infoItem").get("showHeap")
                    .call(CoerceJavaToLua.coerce(heap)).checkuserdata());
            return;
        }

        GameScene.show((Window) LuaEngine.require("scripts/windows/infoCell").get("show")
                .call(CoerceJavaToLua.coerce(cell)).checkuserdata());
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
