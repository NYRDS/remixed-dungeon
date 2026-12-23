package com.watabou.pixeldungeon.windows;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.items.accessories.Accessory;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.market.MarketOptions;
import com.nyrds.pixeldungeon.windows.WndHelper;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.game.Game;
import com.nyrds.platform.game.RemixedDungeon;
import com.nyrds.platform.gfx.SystemText;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.GuiProperties;
import com.nyrds.util.ModdingMode;
import com.watabou.noosa.Image;
import com.watabou.noosa.Text;
import com.watabou.noosa.ui.Component;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.sprites.HeroSpriteDef;
import com.watabou.pixeldungeon.ui.RedButton;
import com.watabou.pixeldungeon.ui.ScrollPane;
import com.watabou.pixeldungeon.ui.TextButton;
import com.watabou.pixeldungeon.ui.Window;

public class WndHatInfo extends Window {

	private static final int WIDTH         = 110;
	private static final int HEIGHT        = 160;
	private static final int BUTTON_HEIGHT = 16;

	public WndHatInfo(final String accessory, String price) {
		final Accessory item = Accessory.getByName(accessory);

		EventCollector.logScene(getClass().getCanonicalName()+":"+item.getClass().getSimpleName());

		// Title
		Text tfTitle = PixelScene.createMultiline(item.name(), GuiProperties.mediumTitleFontSize());
		tfTitle.hardlight(TITLE_COLOR);
		tfTitle.maxWidth(WIDTH - GAP);
		tfTitle.setX((WIDTH - tfTitle.width())/2);
		tfTitle.setY(GAP);
		add(tfTitle);

		//Pricetag
		SystemText priceTag = new SystemText(price,GuiProperties.mediumTitleFontSize(),false);

		priceTag.hardlight(0xFFFF00);
		priceTag.maxWidth(WIDTH - GAP);
		priceTag.setX((WIDTH - priceTag.width()) / 2);
		priceTag.setY(tfTitle.bottom() + GAP);
		add(priceTag);

		//Preview Image
		Image preview = (HeroSpriteDef.createHeroSpriteDef(Dungeon.hero(), item)).avatar();
		preview.setPos(WIDTH / 2 - preview.width(), priceTag.bottom() + GAP);
		preview.setScaleXY(2, 2);
		add(preview);

		//Text - in a scroll zone (the GenericInfo pattern): long-locale hat
		//descriptions run 15+ lines and overflowed even the content-sized
		//window, clipping both the text tail and the button
		String hatText = Accessory.getByName(accessory).desc();

		Text info = PixelScene.createMultiline(hatText, GuiProperties.regularFontSize());

		info.hardlight(0xFFFFFF);
		info.maxWidth(WIDTH - GAP * 2);
		info.setX((WIDTH - GAP * 2 - info.width()) / 2);
		info.setY(0);

		Component infoContent = new Component();
		infoContent.add(info);
		infoContent.setSize(WIDTH - GAP * 2, info.height() + GAP);

		ScrollPane infoZone = new ScrollPane(infoContent);
		add(infoZone);

		//Button
		// purchases off (GoogleIapEnabled kill-switch): owned hats stay visible
		boolean purchasable = !price.isEmpty() && MarketOptions.haveHats();
        String buttonText = StringsManager.getVar(R.string.WndHats_BuyButton);
		if(item.haveIt() || !purchasable) {
            buttonText = StringsManager.getVar(R.string.WndHats_BackButton);
		}

		TextButton rb = new RedButton(buttonText) {
			@Override
			protected void onClick() {
				super.onClick();

				if(item.haveIt() || !purchasable) {
					onBackPressed();
					return;
				}

				GameLoop.runOnMainThread(
						() -> {
							EventCollector.logEvent("PurchaseClick",item.name());
							RemixedDungeon.instance().iap.doPurchase(accessory, () -> {
								item.ownIt(true);
								item.equip(false);
								onBackPressed();
								Window.hideParentWindow(this);
								if(!Game.isPaused()) {
									GameScene.show(new WndHats());
								}
							});
						}
				);
			}
		};

		rb.enable(!ModdingMode.useRetroHeroSprites);

		if(!item.haveIt() && price == null) {
			rb.enable(false);
		}

		add(rb);

		//Resizing window - size to the content, capped by the screen; the
		//description scroll zone absorbs whatever does not fit (the old fixed
		//159 cap let the desc text AND the buy button hang below the window
		//edge entirely, the button unreachable). The description height is
		//part of the content: without it a short desc got a 10px zone and its
		//text spilled over the button (bd ckz8)
		int needed = (int) (preview.bottom() + GAP + info.height() + GAP + BUTTON_HEIGHT + GAP);
		int h = Math.min(needed, WndHelper.getAlmostFullscreenHeight());
		float zoneTop = preview.bottom() + GAP;
		float zoneH = h - zoneTop - BUTTON_HEIGHT - GAP * 2;
		infoZone.setRect(GAP, zoneTop, WIDTH - GAP * 2, Math.max(zoneH, 10));
		rb.setRect(WIDTH / 4, h - BUTTON_HEIGHT - GAP, WIDTH / 2, BUTTON_HEIGHT);
		resize(WIDTH, h);
	}
}