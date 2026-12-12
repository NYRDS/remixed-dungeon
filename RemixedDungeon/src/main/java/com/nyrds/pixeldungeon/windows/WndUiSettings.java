
package com.nyrds.pixeldungeon.windows;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.game.RemixedDungeon;
import com.nyrds.platform.util.StringsManager;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.pixeldungeon.windows.Selector;
import com.watabou.pixeldungeon.windows.WndKeys;
import com.watabou.pixeldungeon.windows.WndMenuCommon;

public class WndUiSettings extends WndMenuCommon {

	@Override
	protected void createItems() {

		if(Utils.isAndroid()) {
			menuItems.add(new MenuCheckBox(R.string.WndSettings_Immersive, GamePreferences.immersed()) {
				@Override
				protected void onClick() {
					super.onClick();
					GamePreferences.immerse(checked());
				}
			});
		}

		menuItems.add(new MenuCheckBox(R.string.WndSettings_KeyHints, GamePreferences.keyHints()) {
			@Override
			protected void onClick() {
				super.onClick();
				GamePreferences.keyHints(checked());
			}
		});

		menuItems.add(new MenuButton(StringsManager.getVar(R.string.WndKeys_Title)) {
			@Override
			protected void onClick() {
				GameScene.show(new WndKeys());
			}
		});

		menuItems.add(createTextScaleButtons());

		if(Utils.isAndroid()) {
			menuItems.add(new MenuButton(orientationText()) {
				@Override
				protected void onClick() {
					RemixedDungeon.landscape(!RemixedDungeon.landscape());
				}
			});
		}

        final String[] texts = {StringsManager.getVar(R.string.WndSettings_ExperementalFont),
                StringsManager.getVar(R.string.WndSettings_ClassicFont)
		};

		if (Utils.canUseClassicFont(GamePreferences.uiLanguage())) {
			final int index = GamePreferences.classicFont() ? 0 : 1;

			menuItems.add( new MenuButton(texts[index]) {
				@Override
				protected void onClick() {
					GamePreferences.classicFont(!GamePreferences.classicFont());
					WndUiSettings.this.getParent().add(new WndUiSettings());
					hide();
					GameLoop.resetScene();
				}
			});
		}
	}

	private Selector createTextScaleButtons() {
        return new Selector(WIDTH,BUTTON_HEIGHT, StringsManager.getVar(R.string.WndSettings_TextScaleDefault), new Selector.PlusMinusDefault() {
			@Override
			public void onPlus(Selector s) {
				GamePreferences.fontScale(GamePreferences.fontScale() + 1);
				s.regen();
			}

			@Override
			public void onMinus(Selector s) {
				GamePreferences.fontScale(GamePreferences.fontScale() - 1);
				s.regen();
			}

			@Override
			public void onDefault(Selector s) {
				GamePreferences.fontScale(0);
				s.regen();
			}
		});
	}

	private String orientationText() {
        return RemixedDungeon.landscape() ? StringsManager.getVar(R.string.WndSettings_SwitchPort) : StringsManager.getVar(R.string.WndSettings_SwitchLand);
	}
}