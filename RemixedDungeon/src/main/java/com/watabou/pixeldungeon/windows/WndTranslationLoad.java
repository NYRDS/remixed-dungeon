package com.watabou.pixeldungeon.windows;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.GuiProperties;
import com.nyrds.util.TranslationPacks;
import com.watabou.noosa.Text;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.pixeldungeon.ui.RedButton;
import com.watabou.pixeldungeon.ui.Window;

/**
 * Shown when the user picks a language whose translation pack is not
 * installed. Lists the packs already on the device for that language
 * (one tap applies one) and explains how to get more. The base game stays
 * in English until a pack is applied - the built-in menu still shows the
 * minimal shipped localization.
 */
public class WndTranslationLoad extends Window {

    private static final int BUTTON_HEIGHT = 18;

    public WndTranslationLoad(final String lang) {
        super();
        resizeLimited(120);

        float pos = GAP;

        Text title = PixelScene.createMultiline(R.string.WndTranslationLoad_Title, GuiProperties.titleFontSize());
        title.setPos(GAP, pos);
        title.maxWidth(width - GAP * 2);
        title.hardlight(TITLE_COLOR);
        add(title);
        pos = title.bottom() + GAP;

        Text body = PixelScene.createMultiline(
                Utils.format(StringsManager.getVar(R.string.WndTranslationLoad_Body), lang),
                GuiProperties.regularFontSize());
        body.setPos(GAP, pos);
        body.maxWidth(width - GAP * 2);
        add(body);
        pos = body.bottom() + GAP;

        boolean any = false;
        for (final String pack : TranslationPacks.installedPacksFor(lang)) {
            any = true;
            RedButton btn = new RedButton(pack) {
                @Override
                protected void onClick() {
                    TranslationPacks.markAsPack(pack, lang);
                    TranslationPacks.selectLanguage(lang);
                    hide();
                }
            };
            btn.setRect(GAP, pos, width - GAP * 2, BUTTON_HEIGHT);
            add(btn);
            pos += BUTTON_HEIGHT + GAP;
        }

        Text hint = PixelScene.createMultiline(StringsManager.getVar(R.string.WndTranslationLoad_Hint),
                GuiProperties.regularFontSize());
        hint.setPos(GAP, pos);
        hint.maxWidth(width - GAP * 2);
        add(hint);
        pos = hint.bottom() + GAP;

        RedButton close = new RedButton(R.string.Wnd_Button_Close) {
            @Override
            protected void onClick() {
                hide();
            }
        };
        close.setRect(GAP, pos, width - GAP * 2, BUTTON_HEIGHT);
        add(close);
        pos += BUTTON_HEIGHT + GAP;

        resize(width, (int) (pos + GAP));
    }
}
