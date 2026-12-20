package com.nyrds.pixeldungeon.windows;

import com.nyrds.LuaInterface;
import com.nyrds.platform.game.RemixedDungeon;
import com.nyrds.util.ModError;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.windows.WndBag;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;

@LuaInterface
public class LuaWndBagListener implements WndBag.Listener {
    private int callbackId;
    private LuaValue callback;

    public LuaWndBagListener(int callbackId) {
        this.callbackId = callbackId;
    }

    // The luajava.createProxy replacement: a mod hands a lua closure straight
    // to java with
    //   luajava.newInstance(LuaWndBagListener, function(item, selector) ... end)
    @LuaInterface
    public LuaWndBagListener(LuaValue callback) {
        if (callback == null || !callback.isfunction()) {
            throw new IllegalArgumentException("LuaWndBagListener needs a lua function");
        }
        this.callback = callback;
    }

    @Override
    public void onSelect(Item item, Char selector) {
        if (callback != null) {
            onSelectLua(item, selector);
            return;
        }
        // Call the Lua callback function with the item and selector
        RemixedDungeon.luaCallByGlobalId(callbackId, item, selector);
    }

    private void onSelectLua(Item item, Char selector) {
        try {
            callback.call(CoerceJavaToLua.coerce(item), CoerceJavaToLua.coerce(selector));
        } catch (LuaError e) {
            // a mod callback bug must not kill the frame thread
            ModError.doReport("bag listener callback", e);
        }
    }
}
