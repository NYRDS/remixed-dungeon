package com.watabou.pixeldungeon.effects;

import com.nyrds.LuaInterface;
import com.watabou.noosa.Image;
import com.watabou.pixeldungeon.Badges;

/**
 * Badge-window support for scripts/windows/badge.lua (Wnd migration r6d):
 * the title-bar-free icon (2x, like the java WndBadge) and the one-shot
 * shimmer, which stays a java BadgeBanner effect.
 */
@LuaInterface
public class BadgeHelper {

    // the badge banner icon at 2x scale (the WndBadge look)
    @LuaInterface
    public static Image icon(Badges.Badge badge) {
        Image image = BadgeBanner.image(badge.image);
        image.setScale(2);
        return image;
    }

    // the shine sweep over the icon (BadgeBanner.highlight, one-shot)
    @LuaInterface
    public static void highlight(Image icon, Badges.Badge badge) {
        BadgeBanner.highlight(icon, badge.image);
    }
}
