package com.watabou.pixeldungeon.windows;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.utils.ModDesc;
import com.nyrds.pixeldungeon.windows.DownloadProgressWindow;
import com.nyrds.util.DownloadStateListener;
import com.nyrds.util.DownloadTask;
import com.nyrds.util.Mods;
import com.nyrds.util.UnzipStateListener;
import com.nyrds.util.UnzipTask;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.storage.FileSystem;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.GuiProperties;
import com.nyrds.util.TranslationPacks;
import com.watabou.noosa.Text;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.pixeldungeon.ui.RedButton;
import com.watabou.pixeldungeon.ui.Window;
import com.nyrds.LuaInterface;

/**
 * Shown when the user picks a language whose translation pack is not
 * installed. Lists the packs already on the device for that language
 * (one tap applies one) and explains how to get more. The base game stays
 * in English until a pack is applied - the built-in menu still shows the
 * minimal shipped localization.
 */
@LuaInterface
public class WndTranslationLoad extends Window implements DownloadStateListener.IDownloadComplete, UnzipStateListener {

    private static final int BUTTON_HEIGHT = 18;
    private String packDownloadTo;
    private final String lang;

    public WndTranslationLoad(final String lang) {
        super();
        this.lang = lang;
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
            RedButton btn = new RedButton(Utils.format(StringsManager.getVar(R.string.WndTranslationLoad_Use), pack)) {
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

        // the catalog shelf for this language (known_mods.<lang>): packs are
        // downloaded through the same flow the mod catalog uses; empty when
        // the catalog has no shelf (or no catalog was fetched yet)
        for (final ModDesc desc : Mods.getCatalogPacksFor(lang).values()) {
            if (TranslationPacks.installedPacksFor(lang).contains(desc.installDir)) {
                continue;
            }
            any = true;
            RedButton dl = new RedButton(Utils.format(StringsManager.getVar(R.string.WndTranslationLoad_Download), desc.name)) {
                @Override
                protected void onClick() {
                    packDownloadTo = FileSystem.getExternalStorageFile(desc.installDir + ".tmp").getAbsolutePath();
                    GameLoop.execute(new DownloadTask(
                            new DownloadProgressWindow(
                                    Utils.format(StringsManager.getVar("WndTranslationLoad_Downloading"), desc.installDir),
                                    WndTranslationLoad.this),
                            desc.url,
                            packDownloadTo));
                }
            };
            dl.setRect(GAP, pos, width - GAP * 2, BUTTON_HEIGHT);
            add(dl);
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

    @Override
    public void DownloadComplete(String url, final Boolean result) {
        GameLoop.pushUiTask(() -> {
            if (result) {
                GameLoop.execute(new UnzipTask(WndTranslationLoad.this, packDownloadTo, true));
            } else {
                GameLoop.addToScene(new WndError("download failed"));
            }
        });
    }

    @Override
    public void UnzipComplete(final Boolean result) {
        GameLoop.pushUiTask(() -> {
            if (result) {
                hide();
                TranslationPacks.selectLanguage(lang);
            } else {
                GameLoop.addToScene(new WndError("unpack failed"));
            }
        });
    }

    @Override
    public void UnzipProgress(Integer unpacked) {
        // the download progress window already shows activity
    }
}
