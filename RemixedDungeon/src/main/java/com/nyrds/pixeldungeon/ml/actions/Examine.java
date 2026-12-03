package com.nyrds.pixeldungeon.ml.actions;

import com.nyrds.pixeldungeon.windows.ScriptedWindow;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.scenes.GameScene;
import org.jetbrains.annotations.NotNull;

public class Examine extends CharAction {
    private final Char target;

    public Examine(@NotNull Char target) {
        this.target = target;
        dst = target.getPos();
    }

    @Override
    public void act(Char hero) {
        hero.readyAndIdle();
        GameScene.show(ScriptedWindow.show("charWnd", target, hero));
    }
}
