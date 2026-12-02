package com.watabou.pixeldungeon.ui;

import com.nyrds.lua.LuaEngine;
import com.nyrds.pixeldungeon.items.common.ItemFactory;
import com.nyrds.platform.EventCollector;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.sprites.ItemSprite;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;

/**
 * Created by mike on 15.05.2017.
 * This file is part of Remixed Pixel Dungeon.
 */
public class CatalogusListItem extends ListItem {

	private Item item;

	public CatalogusListItem(Class<? extends Item> cl) {
		this(cl.getSimpleName());
	}

	public CatalogusListItem(String kind) {
		super();

		try {
			item = ItemFactory.itemByName(kind);
			if (clickable = item.isIdentified()) {
				sprite.copy(new ItemSprite(item));
				label.text(item.name());
			} else {
				sprite.copy(new ItemSprite());
				label.text(item.trueName());
				label.hardlight(0xCCCCCC);
			}
		} catch (Exception e) {
			EventCollector.logException(e);
		}
		add(sprite);
	}

	@Override
	public void onClick() {
		// the info popup is scripts/windows/infoItem.lua (Wnd migration r6b)
		GameScene.show((Window) LuaEngine.require("scripts/windows/infoItem").get("show")
				.call(CoerceJavaToLua.coerce(item)).checkuserdata());
	}
}
