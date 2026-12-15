package com.nyrds.pixeldungeon.utils;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.items.TradeHelper;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.util.StringsManager;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.items.bags.Bag;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.windows.WndBag;

@LuaInterface
public class SellItemSelector implements WndBag.Listener {
    private final Char shopkeeper;

    public SellItemSelector(Char shopkeeper) {
        this.shopkeeper = shopkeeper;
    }

    @Override
    public void onSelect(Item item, Char selector) {
        if (item != null) {

            if(item instanceof Bag && !((Bag)item).items.isEmpty()) {
                GameScene.selectItemFromBag(this, (Bag)item , shopkeeper.sellMode(selector), StringsManager.getVar(R.string.Shopkeeper_Sell));
                return;
            }

            TradeHelper.show(item, shopkeeper, false); // scripts/windows/tradeItem.lua (r4)
        }
    }
}
