package com.watabou.pixeldungeon.windows;

import com.nyrds.LuaInterface;
import com.nyrds.lua.LuaEngine;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKind;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.Statistics;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.scenes.InterlevelScene;
import com.watabou.pixeldungeon.ui.Window;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;

/**
 * Bridge for the resurrect question (scripts/windows/resurrect.lua, Wnd
 * migration r4; the java WndResurrect is gone). Java owns the pending-death
 * state Dungeon.saveGame used to read off WndResurrect.instance; lua owns the
 * dialog itself.
 */
@LuaInterface
public class ResurrectHelper {

    private static Window openWindow;
    private static NamedEntityKind causeOfDeath;

    // the java trigger (was: GameScene.show(new WndResurrect(ankh, cause)));
    // returns the shown window for debug endpoints
    public static Window show(Item ankh, NamedEntityKind cause) {
        causeOfDeath = cause;
        openWindow = (Window) LuaEngine.require("scripts/windows/resurrect").get("show")
                .invoke(new LuaValue[]{ankh == null ? LuaValue.NIL : CoerceJavaToLua.coerce(ankh)})
                .arg1().checkuserdata();
        return openWindow;
    }

    public static boolean isOpen() {
        return openWindow != null;
    }

    // debug hygiene: forget a lingering dialog (the /debug resurrect entry
    // calls this before showing - an unresolved dialog would otherwise take
    // the abort path on the next save)
    public static void reset() {
        openWindow = null;
        causeOfDeath = null;
    }

    // the "Yes, I will fight!" answer; ankhUsed = a valid ankh was offered
    public static void confirm(boolean ankhUsed) {
        openWindow = null;
        if (ankhUsed) {
            Statistics.ankhsUsed++;
        }
        InterlevelScene.Do(InterlevelScene.Mode.RESURRECT);
    }

    // the "No, I give up" answer: drop the save and die for real
    public static void decline() {
        openWindow = null;
        Dungeon.deleteGame(false);
        Hero.reallyDie(Dungeon.hero, causeOfDeath);
    }

    // a save was requested while the question is up (was: hide + reallyDie in
    // Dungeon.saveGame)
    public static void abort() {
        if (openWindow == null) {
            return;
        }
        openWindow.hide();
        openWindow = null;
        Hero.reallyDie(Dungeon.hero, causeOfDeath);
    }
}
