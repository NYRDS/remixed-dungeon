package com.watabou.pixeldungeon.windows;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.platform.game.Game;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.utils.ModDesc;
import com.nyrds.pixeldungeon.windows.VBox;
import com.nyrds.platform.storage.AndroidSAF;
import com.nyrds.platform.storage.FileSystem;
import com.nyrds.platform.util.StringsManager;
import com.watabou.noosa.Text;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.ui.RedButton;
import com.watabou.pixeldungeon.ui.Window;
import com.watabou.pixeldungeon.utils.Utils;
import java.io.IOException;


public class WndModInfo extends Window {

    public static String exportedModDir;
    private final String prevMod;

    public WndModInfo(ModDesc desc) {
        super();
        resizeLimited(120);

        this.prevMod = GamePreferences.activeMod();

        VBox mainLayout = new VBox();

        // the installed branch reads localized strings from the mod context
        // (set below), the remote branch uses the catalog description
        final String name, modDescription, author, siteUrl;
        if (desc.installed) {
            // Set the mod context to get localized strings from the mod itself
            GamePreferences.activeMod(desc.installDir);
            name = StringsManager.getVar(R.string.Mod_Name);
            modDescription = StringsManager.getVar(R.string.Mod_Description);
            author = StringsManager.getVar(R.string.Mod_Author);
            siteUrl = StringsManager.getVar(R.string.Mod_Link);
        } else {
            // Use the old method for non-installed mods
            name = desc.name;
            modDescription = desc.description;
            author = desc.author;
            siteUrl = desc.url;
        }

        Text modInfo = ModWindowLayout.multiline(mainLayout, width, name + "\n\n", true);
        modInfo.hardlight(Window.TITLE_COLOR);

        ModWindowLayout.multiline(mainLayout, width, modDescription + "\n\n", true);
        ModWindowLayout.multiline(mainLayout, width, StringsManager.getVar(R.string.Mods_CreatedBy) + "\n" + author + "\n\n", true);

        if (!siteUrl.isEmpty()) {
            ModWindowLayout.siteLink(this, mainLayout, width, siteUrl, true);
        }

        if(desc.installed && Utils.isAndroid()) {
            RedButton exportButton = new RedButton("Save on Device") {
                @Override
                protected void onClick() {
                    exportedModDir = desc.installDir;
                    AndroidSAF.pickDirectoryForModExport();
                    super.onClick();
                }
            };

            exportButton.setSize(width, Window.BUTTON_HEIGHT);
            mainLayout.add(exportButton);
        }
        add(mainLayout);

        mainLayout.setRect(0,0, width, mainLayout.childsHeight());

        resize(width, (int) mainLayout.childsHeight());
    }

    public static void onDirectoryPicked()  {
        if(AndroidSAF.mBaseDstPath != null) {
            GameLoop.execute(() -> {
                try {
                    var outputStream = AndroidSAF.outputStreamToDocument(Game.instance(), AndroidSAF.mBaseDstPath, exportedModDir + ".zip");
                    FileSystem.zipFolderTo(outputStream, FileSystem.getExternalStorageFile(exportedModDir), 99, pathname -> true);
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });
        }
    }
    
    @Override
    public void hide() {
        super.hide();
        // Restore previous mod context if we switched to an installed mod
        GamePreferences.activeMod(prevMod);
    }
}
