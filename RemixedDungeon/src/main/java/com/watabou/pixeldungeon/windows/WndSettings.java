
package com.watabou.pixeldungeon.windows;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.ml.BuildConfig;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.windows.WndGameplaySettings;
import com.nyrds.pixeldungeon.windows.WndUiSettings;
import com.nyrds.pixeldungeon.windows.WndVkPlayLink;
import com.watabou.pixeldungeon.windows.WndPlayerId;
import com.nyrds.platform.support.Ads;
import com.nyrds.platform.util.StringsManager;
import com.watabou.pixeldungeon.utils.Utils;

public class WndSettings extends WndMenuCommon {

	static public final String[] langNames = {"English",
			"Русский", "Français", "Polski", "Español", "한국말", "Português brasileiro", "Italiano", "Deutsch", "简体中文","繁體中文", "Türkçe", "Украї́нська","Bahasa Melayu","Magyar Nyelv","Bahasa Indonesia","Ελληνικά","日本語"};
	static public final String[] lang = {"en", "ru", "fr", "pl", "es", "ko", "pt_BR", "it", "de", "zh_CN", "zh_TW", "tr", "uk","ms","hu","in","el","ja"};

	@Override
	protected void createItems() {
		addSoundControls(menuItems);

        menuItems.add(new MenuButton(R.string.WndSettings_UiSettings){
			@Override
			protected void onClick() {
				super.onClick();
				WndSettings.this.add(new WndUiSettings());
			}
		});

        menuItems.add(new MenuButton(R.string.WndSettings_GameplaySettings){
			@Override
			protected void onClick() {
				super.onClick();
				WndSettings.this.add(new WndGameplaySettings());
			}
		});


        boolean adsFlavor = Utils.isAndroid()
                && (BuildConfig.FLAVOR_market.equals("googlePlay") || BuildConfig.FLAVOR_market.equals("ruStore"));
        // ru locale only (Mike ruling 2026-12-22): the PC edition lives on VK Play,
        // and the link window copy exists in en + ru
        boolean vkPlayDesktop = BuildConfig.FLAVOR_platform.equals("desktop")
                && BuildConfig.FLAVOR_market.equals("vkplay");
        if ((adsFlavor || vkPlayDesktop) && GamePreferences.donated() == 0
                && !GamePreferences.vkPlayNoAds() && !GamePreferences.playerIdNoAds()
                && "ru".equals(GamePreferences.uiLanguage())) {
            menuItems.add(new MenuButton(R.string.VkPlayLink_row) {
                @Override
                protected void onClick() {
                    super.onClick();
                    WndSettings.this.add(new WndVkPlayLink());
                }
            });
        }

        // Player ID: every android flavor (fdroid has no IAP, this is its only
        // supporter path); hidden once any entitlement already disables ads.
        // Neutral name/strings on purpose - no platform brand in the APK.
        if (Utils.isAndroid() && GamePreferences.donated() == 0 && !GamePreferences.playerIdNoAds()) {
            menuItems.add(new MenuButton(R.string.PlayerId_row) {
                @Override
                protected void onClick() {
                    super.onClick();
                    WndSettings.this.add(new WndPlayerId());
                }
            });
        }

                // required wherever a consent message was shown (googlePlay, UMP)
                if (Ads.privacyOptionsRequired()) {
                    menuItems.add(new MenuButton(R.string.WndSettings_privacyOptions) {
                        @Override
                        protected void onClick() {
                            super.onClick();
                            Ads.showPrivacyOptions();
                        }
                    });
                }
        
        final String selectLanguage = StringsManager.getVar(R.string.WndSettings_SelectLanguage);

		menuItems.add(new MenuButton(selectLanguage) {
			@Override
			protected void onClick() {
				GameLoop.scene().add(
						new WndSelectLanguage(selectLanguage, langNames) {

							@Override
							protected void onSelect(int index) {
								GamePreferences.uiLanguage(lang[index]);
							}
						});
			}
		});
	}
}