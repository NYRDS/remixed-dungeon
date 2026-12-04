package com.nyrds.platform.game;

import com.nyrds.pixeldungeon.utils.GameControl;
import com.watabou.pixeldungeon.actors.hero.HeroClass;

public class PlayTest extends RemixedDungeon{

    public PlayTest() {
    }


    public void onResume() {

        GameControl.startNewGame(HeroClass.random().name(), 2, true);
    }
}
