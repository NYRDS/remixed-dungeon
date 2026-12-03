package com.nyrds.pixeldungeon.ml.actions;

import com.nyrds.pixeldungeon.mechanics.buffs.BuffFactory;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.scenes.InterlevelScene;

public class Descend extends CharAction {
    public Descend(int stairs ) {
        this.dst = stairs;
    }

    @Override
    public void act(Char hero) {

        final Level level = Dungeon.level;


        int pos = hero.getPos();
        if ((pos == dst || level.adjacent(pos, dst)) && level.isExit(dst)) {
            hero.setPos(dst);
            level.onHeroDescend(dst);
            hero.clearActions();
            if (!level.isSafe()) {
                hero.hunger().satisfy(-BuffFactory.HUNGER_STARVING / 10);
            }
            InterlevelScene.Do(InterlevelScene.Mode.DESCEND);
            hero.spend(Char.TICK / hero.speed());
            return;
        }

        if (hero.getCloser(dst, true)) {
            return;
        }

        hero.readyAndIdle();
    }
}
