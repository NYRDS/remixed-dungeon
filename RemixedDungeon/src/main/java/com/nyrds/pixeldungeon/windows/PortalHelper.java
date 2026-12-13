package com.nyrds.pixeldungeon.windows;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.levels.objects.CustomObject;
import com.nyrds.pixeldungeon.levels.objects.LevelObject;
import com.nyrds.pixeldungeon.utils.Position;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.scenes.InterlevelScene;

/**
 * Bridge for the portal travel confirm (scripts/objects/portal_gate.lua builds
 * the dialog itself since Wnd migration r4; the java WndPortal and
 * WndPortalReturn are gone).
 */
@LuaInterface
public class PortalHelper {

    // the "Yes" answer (was WndPortal's onClick): use accounting stays in the
    // script, then remember the departure and travel
    public static void travel(LevelObject portal, Hero hero, Position returnTo) {
        if (portal instanceof CustomObject) {
            ((CustomObject) portal).runScript("useUp");
        }

        hero.setPortalLevelCoordinates(portal.getPosition());

        InterlevelScene.returnTo = new Position(returnTo);
        InterlevelScene.Do(InterlevelScene.Mode.RETURN);
    }

    // script-side teleport without a portal (Book of the Ritual survival
    // branch: survive at 1 HP, teleported to the surface - bd ltfr); the
    // hero is not remembered as a portal visitor
    @LuaInterface
    public static void travelHero(Hero hero, Position target) {
        InterlevelScene.returnTo = new Position(target);
        InterlevelScene.Do(InterlevelScene.Mode.RETURN);
    }
}
