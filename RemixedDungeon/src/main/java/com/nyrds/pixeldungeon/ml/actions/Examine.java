package com.nyrds.pixeldungeon.ml.actions;

import com.nyrds.lua.LuaEngine;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.ui.Window;
import org.jetbrains.annotations.NotNull;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;

public class Examine extends CharAction {
    private final Char target;

    public Examine(@NotNull Char target) {
        this.target = target;
        dst = target.getPos();
    }

    @Override
    public void act(Char hero) {
        hero.readyAndIdle();
        // the char window is scripts/windows/charWnd.lua (Wnd migration r7c)
        GameScene.show((Window) LuaEngine.require("scripts/windows/charWnd").get("show")
                .call(CoerceJavaToLua.coerce(target), CoerceJavaToLua.coerce(hero)).checkuserdata());
    }
}
