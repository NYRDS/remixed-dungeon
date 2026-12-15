package com.nyrds.pixeldungeon.utils;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.items.TradeHelper;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.windows.WndBag;

@LuaInterface
public class BuyItemSelector implements WndBag.Listener {
    private final Char shopkeeper;

    public BuyItemSelector(Char shopkeeper) {
        this.shopkeeper = shopkeeper;
    }

    @Override
    public void onSelect(Item item, Char selector) {
        if (item != null) {
            TradeHelper.show(item, shopkeeper, true); // scripts/windows/tradeItem.lua (r4)
        }
    }
}
