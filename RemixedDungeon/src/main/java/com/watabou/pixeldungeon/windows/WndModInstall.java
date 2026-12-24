package com.watabou.pixeldungeon.windows;

import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.utils.ModDesc;
import com.nyrds.pixeldungeon.windows.HBox;
import com.nyrds.pixeldungeon.windows.VBox;
import com.nyrds.platform.game.Game;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.GuiProperties;
import com.watabou.noosa.Text;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.ui.RedButton;
import com.watabou.pixeldungeon.ui.Window;



public class WndModInstall extends Window {

    public WndModInstall(ModDesc desc, onAgree action) {
        super();
        resizeLimited(120);

        VBox mainLayout = new VBox();

        Text title = ModWindowLayout.multiline(mainLayout, width, StringsManager.getVar(R.string.WndModInstall_InstallingMod) + "\n\n", true);
        title.hardlight(Window.TITLE_COLOR);

        ModWindowLayout.multiline(mainLayout, width, "\"" + desc.name + "\" " + StringsManager.getVar(R.string.WndModInstall_Version) + " " + desc.hrVersion + "\n\n", true);
        ModWindowLayout.multiline(mainLayout, width, desc.description + "\n\n", false);
        ModWindowLayout.multiline(mainLayout, width, StringsManager.getVar(R.string.Mods_CreatedBy) + "\n" + desc.author + "\n\n", false);

        final String siteUrl = desc.url;

        if (!siteUrl.isEmpty()) {
            ModWindowLayout.siteLink(this, mainLayout, width, siteUrl, false);
        }

        HBox buttons = new HBox(width);
        if (desc.isCompatible()) {

            var ok = new RedButton(R.string.Wnd_Button_Yes) {
                @Override
                protected void onClick() {
                    hide();
                    action.onAgreed();
                }
            };
            ok.setSize(width / 2f - 4, BUTTON_HEIGHT);

            buttons.add(ok);

            var no = new RedButton(R.string.Wnd_Button_Cancel) {
                @Override
                protected void onClick() {
                    hide();
                }
            };
            no.setSize(width / 2f - 4, BUTTON_HEIGHT);

            buttons.setGap(2);
            buttons.add(no);

            buttons.setAlign(HBox.Align.Width);
            buttons.setRect(0, 0, width, ok.height());

        } else {
            Text pleaseUpdate = PixelScene.createMultiline(GuiProperties.titleFontSize());
            pleaseUpdate.maxWidth(width);
            pleaseUpdate.text(StringsManager.getVar(R.string.WndModInstall_PleaseUpdate) + "\n\n");

            mainLayout.add(pleaseUpdate);

            var pleaseUpdateButton = new RedButton(R.string.Wnd_Button_Ok) {
                @Override
                protected void onClick() {
                    Game.openPlayStore();
                }
            };
            pleaseUpdateButton.setSize(width / 2f - 4, BUTTON_HEIGHT);

            buttons.add(pleaseUpdateButton);

            buttons.setAlign(HBox.Align.Center);
            buttons.setRect(0, 0, width, pleaseUpdate.height());

        }
        mainLayout.add(buttons);
        add(mainLayout);

        mainLayout.setRect(0,0, width, mainLayout.childsHeight());

        resize(width, (int) mainLayout.childsHeight());
    }

    public interface onAgree {
        void onAgreed();
    }
}
