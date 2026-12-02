package com.watabou.pixeldungeon.ui;

import com.nyrds.lua.LuaEngine;
import com.watabou.pixeldungeon.Chrome;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.hero.Belongings;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.windows.WndBag;
import com.watabou.pixeldungeon.windows.elements.Tool;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;

/**
 * Created by mike on 01.05.2018.
 * This file is part of Remixed Pixel Dungeon.
 */
class InventoryTool extends Tool {
    private final GoldIndicator gold = new GoldIndicator();
    private final PickedUpItem  pickedUpItem = new PickedUpItem();

    public InventoryTool() {
        super(10, Chrome.Type.ACTION_BUTTON);
        gold.setPos(x,y);
        add(gold);
        add(pickedUpItem);
    }

    @Override
    protected void onClick() {
        Hero hero = Dungeon.hero;
        //if(hero.isReady()) {
            Belongings belongings = hero.getBelongings();
            GameScene.show(new WndBag(belongings, belongings.backpack,
                    null, WndBag.Mode.ALL, null));
        //}
    }

    protected boolean onLongClick() {
        // the catalog is scripts/windows/catalogus.lua (Wnd migration r7d)
        GameScene.show((Window) LuaEngine.require("scripts/windows/catalogus").get("show")
                .call(CoerceJavaToLua.coerce(0)).checkuserdata());
        return true;
    }

    @Override
    public void layout() {
        super.layout();
        gold.fill(this);
    }

    public void pickUp(Item item) {
        pickedUpItem.reset(item,x,y);
    }
}
