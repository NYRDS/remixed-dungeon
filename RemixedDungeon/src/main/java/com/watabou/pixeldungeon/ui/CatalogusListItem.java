package com.watabou.pixeldungeon.ui;

import com.nyrds.pixeldungeon.items.common.ItemFactory;
import com.nyrds.pixeldungeon.windows.ScriptedWindow;
import com.nyrds.platform.EventCollector;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.sprites.ItemSprite;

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
		GameScene.show(ScriptedWindow.show("infoItem", item));
	}
}
