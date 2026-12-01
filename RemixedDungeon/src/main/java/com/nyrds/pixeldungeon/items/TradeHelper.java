package com.nyrds.pixeldungeon.items;

import com.nyrds.LuaInterface;
import com.nyrds.lua.LuaEngine;
import com.nyrds.pixeldungeon.mechanics.buffs.BuffFactory;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.util.StringsManager;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.items.EquipableItem;
import com.watabou.pixeldungeon.items.Gold;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.ui.ItemSlot;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.pixeldungeon.windows.WndBag;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;

/**
 * Bridge for the buy/sell dialog (scripts/windows/tradeItem.lua, Wnd
 * migration r4; the java WndTradeItem is gone). Item operations and prices
 * stay here so lua never touches inventory internals; the dialog structure,
 * button list and enable states are the lua side.
 */
@LuaInterface
public class TradeHelper {

    // --- prices, with the Ring of Haggling (was WndTradeItem.price) ---
    // note the crossing: buying is priced by the shop's priceSell and the
    // other way round

    // what the customer pays (shop.priceSell, halved from 2g up when haggling)
    public static int buyPrice(Item item, ItemOwner shop) {
        int price = shop.priceSell(item);
        if (Dungeon.hero.hasBuff(BuffFactory.RING_OF_HAGGLING) && price >= 2) {
            price /= 2;
        }
        return price;
    }

    // what the customer gets for selling (shop.priceBuy, +50% when haggling)
    public static int sellPrice(Item item, ItemOwner shop) {
        int price = shop.priceBuy(item);
        if (Dungeon.hero.hasBuff(BuffFactory.RING_OF_HAGGLING)) {
            price *= 1.5f;
        }
        return price;
    }

    // hero gold, for the lua enable states
    public static int gold() {
        return Dungeon.hero.gold();
    }

    // title colors for known item levels: 0 = none, ItemSlot.UPGRADED/DEGRADED
    public static int titleColor(Item item) {
        if (!item.isLevelKnown()) {
            return 0;
        }
        if (item.level() > 0) {
            return ItemSlot.UPGRADED;
        }
        if (item.level() < 0) {
            return ItemSlot.DEGRADED;
        }
        return 0;
    }

    // window titles (java formats the l10n strings)
    public static String sellTitle(Item item) {
        return Utils.capitalize(item.toString());
    }

    public static String buyTitle(Item item, ItemOwner shop) {
        return Utils.format(R.string.WndTradeItem_Sale, item.toString(), buyPrice(item, shop));
    }

    // --- transactions (was WndTradeItem.buy/sell minus the UI) ---
    // the java flood guard is not needed: the window hides before the lua
    // onClick runs and each transaction is atomic on the game thread.

    // detaches and pays; logs. Returns true when the WHOLE stack was bought
    // (the shop must restock), false when a partial stack detached (the lua
    // side re-shows the dialog for the rest).
    public static boolean buy(Item item, ItemOwner shop, int quantity) {
        Item bought = item.detach(shop.getBelongings().backpack, quantity);

        int price = buyPrice(bought, shop);
        Dungeon.hero.spendGold(price);

        GLog.i(StringsManager.getVar(R.string.WndTradeItem_Bought), bought.name(), price);

        if (!bought.doPickUp(Dungeon.hero)) {
            bought.doDrop(Dungeon.hero);
        }
        return bought == item;
    }

    // unequips if needed, detaches and pays out; logs.
    // Returns: 0 = partial stack (lua re-shows), 1 = whole stack gone,
    // 2 = cannot unequip (just close).
    public static int sell(Item item, ItemOwner shop, int quantity) {
        Hero customer = Dungeon.hero;
        if (item.isEquipped(customer) && !((EquipableItem) item).doUnequip(customer, false)) {
            return 2;
        }

        Item sold = item.detach(customer.getBelongings().backpack, quantity);

        int price = sellPrice(sold, shop);
        new Gold(price).doPickUp(customer);

        GLog.i(StringsManager.getVar(R.string.WndTradeItem_Sold), sold.name(), price);
        return sold == item ? 1 : 0;
    }

    public static void restock(ItemOwner shop) {
        shop.generateNewItem();
    }

    // was WndTradeItem.hide()'s bag refresh
    public static void refreshBag() {
        if (WndBag.getInstance() != null) {
            WndBag.getInstance().updateItems();
        }
    }

    // the java trigger (was: GameScene.show(new WndTradeItem(item, shop, buy)))
    public static void show(Item item, ItemOwner shop, boolean buying) {
        LuaEngine.require("scripts/windows/tradeItem").get("show").invoke(new LuaValue[]{
                CoerceJavaToLua.coerce(item), CoerceJavaToLua.coerce(shop), CoerceJavaToLua.coerce(buying)});
    }
}
