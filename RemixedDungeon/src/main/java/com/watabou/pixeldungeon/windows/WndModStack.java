package com.watabou.pixeldungeon.windows;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.windows.HBox;
import com.nyrds.pixeldungeon.utils.ModDesc;
import com.nyrds.platform.game.Game;
import com.nyrds.platform.game.RemixedDungeon;
import com.nyrds.platform.storage.SaveUtils;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.GuiProperties;
import com.nyrds.util.ModdingBase;
import com.nyrds.util.Mods;
import com.nyrds.util.TranslationPacks;
import com.watabou.noosa.Text;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.ui.CheckBox;
import com.watabou.pixeldungeon.ui.Icons;
import com.watabou.pixeldungeon.ui.ModsButton;
import com.watabou.pixeldungeon.ui.RedButton;
import com.watabou.pixeldungeon.ui.SimpleButton;
import com.watabou.pixeldungeon.ui.Window;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Mod stack manager: lists the installed mods and lets the user stack
 * several of them at once. The list order is the resource search order -
 * the top layer wins when two mods ship the same file; the base game is
 * the implicit bottom layer. Applying the stack restarts the game, with
 * the usual per-mod save slots swapped only when the top layer changed.
 */
public class WndModStack extends Window {

    // working copy of the stack, highest priority first, base game excluded
    private final List<String> stack = new ArrayList<>();
    private Map<String, ModDesc> installed;
    // dashboard button - the catalog download chain reports back through it
    private final ModsButton modsButton;

    private static final int BUTTON_HEIGHT = 18;

    public WndModStack(ModsButton modsButton) {
        super();
        this.modsButton = modsButton;
        resizeLimited(140);

        try {
            installed = Mods.getInstalledModsList();
        } catch (org.json.JSONException e) {
            installed = new java.util.HashMap<>();
        }

        for (String layer : ModdingBase.activeMods()) {
            if (installed.containsKey(layer)) {
                stack.add(layer);
            }
        }

        buildUi();
    }

    private void buildUi() {
        clear();

        Text tfTitle = PixelScene.createMultiline(R.string.WndModStack_Title, GuiProperties.titleFontSize());
        tfTitle.hardlight(TITLE_COLOR);
        tfTitle.setY(GAP);
        tfTitle.setX(GAP);
        tfTitle.maxWidth(width - GAP * 2);
        add(tfTitle);

        float pos = tfTitle.bottom() + GAP;

        for (int i = 0; i < stack.size(); i++) {
            final int index = i;
            final String name = stack.get(i);

            var row = new HBox(width - GAP * 2);
            row.setGap(GAP);

            CheckBox inStack = new CheckBox(name, true) {
                @Override
                protected void onClick() {
                    super.onClick();
                    if (!checked()) {
                        stack.remove(name);
                        buildUi();
                    }
                }
            };
            // the checkbox occupies the row, reorder buttons live in the row's tail
            inStack.setSize(width - GAP * 2 - 46, BUTTON_HEIGHT);
            row.add(inStack);

            row.add(moveButton(index, true));
            row.add(moveButton(index, false));

            row.setRect(0, pos, width - GAP * 2, BUTTON_HEIGHT);
            add(row);
            pos += BUTTON_HEIGHT + GAP;
        }

        // the base game: always the bottom layer
        Text base = PixelScene.createMultiline(GuiProperties.regularFontSize());
        base.text(StringsManager.getVar(R.string.WndModStack_BaseLayer));
        base.setX(GAP);
        base.setY(pos);
        base.maxWidth(width - GAP * 2);
        add(base);
        pos += base.height() + GAP * 2;

        if (stack.isEmpty()) {
            Text hint = PixelScene.createMultiline(GuiProperties.regularFontSize());
            hint.text(StringsManager.getVar(R.string.WndModStack_EmptyHint));
            hint.setX(GAP);
            hint.setY(pos);
            hint.maxWidth(width - GAP * 2);
            add(hint);
            pos += hint.height() + GAP;
        }

        RedButton addModBtn = new RedButton(R.string.WndModStack_AddMod) {
            @Override
            protected void onClick() {
                GameLoop.addToScene(new WndModStackAdd(WndModStack.this));
            }
        };
        addModBtn.setRect(GAP, pos, width - GAP * 2, BUTTON_HEIGHT);
        add(addModBtn);
        pos += BUTTON_HEIGHT + GAP;

        RedButton getMoreBtn = new RedButton(R.string.WndModStack_GetMore) {
            @Override
            protected void onClick() {
                // reuses the dashboard chain: permission -> disclaimer ->
                // catalog download -> WndModSelect
                Game.requestInternetPermission(modsButton);
            }
        };
        getMoreBtn.setRect(GAP, pos, width - GAP * 2, BUTTON_HEIGHT);
        add(getMoreBtn);
        pos += BUTTON_HEIGHT + GAP;

        RedButton applyBtn = new RedButton(R.string.WndModStack_Apply) {
            @Override
            protected void onClick() {
                applyStack();
            }
        };
        applyBtn.setRect(GAP, pos, width - GAP * 2, BUTTON_HEIGHT);
        add(applyBtn);
        pos += BUTTON_HEIGHT + GAP;

        resize(width, (int) (pos + GAP));
    }

    private SimpleButton moveButton(final int index, final boolean up) {
        // PLUS/MINUS read as "raise/lower the layer's priority"
        var btn = new SimpleButton(Icons.get(up ? Icons.PLUS : Icons.MINUS)) {
            @Override
            protected void onClick() {
                int target = up ? index - 1 : index + 1;
                if (target < 0 || target >= stack.size()) {
                    return;
                }
                String moved = stack.remove(index);
                stack.add(target, moved);
                buildUi();
            }
        };
        return btn;
    }

    private void applyStack() {
        String prevTop = ModdingBase.activeMod();
        String joined = stack.isEmpty() ? ModdingBase.REMIXED : String.join("|", stack);

        GamePreferences.activeMods(joined);

        String newTop = ModdingBase.activeMod();
        if (!newTop.equals(prevTop)) {
            // save slots are namespaced by the top layer only
            SaveUtils.copyAllClassesToSlot(prevTop);
            SaveUtils.deleteGameAllClasses();
            SaveUtils.copyAllClassesFromSlot(newTop);
        }

        hide();
        RemixedDungeon.instance().doRestart();
    }

    /**
     * Secondary window: everything installed but not stacked yet. Runs as a
     * fresh list so toggling mods in the parent does not invalidate it.
     */
    private class WndModStackAdd extends Window {
        WndModStackAdd(Window parent) {
            super();
            resizeLimited(140);

            float pos = GAP;
            boolean any = false;

            for (ModDesc desc : installed.values()) {
                if (desc.installDir.equals(ModdingBase.REMIXED) || stack.contains(desc.installDir)
                        || TranslationPacks.isTranslationPack(modDirFile(desc.installDir))) {
                    continue;
                }
                any = true;
                RedButton btn = new RedButton(desc.name) {
                    @Override
                    protected void onClick() {
                        stack.add(desc.installDir);
                        hide();
                        buildUi();
                    }
                };
                btn.setRect(GAP, pos, width - GAP * 2, BUTTON_HEIGHT);
                add(btn);
                pos += BUTTON_HEIGHT + GAP;
            }

            if (!any) {
                Text hint = PixelScene.createMultiline(GuiProperties.regularFontSize());
                hint.text(StringsManager.getVar(R.string.WndModStack_NoMoreMods));
                hint.setX(GAP);
                hint.setY(pos);
                hint.maxWidth(width - GAP * 2);
                add(hint);
                pos += hint.height() + GAP;
            }

            resize(width, (int) (pos + GAP));
        }

        private java.io.File modDirFile(String name) {
            return com.nyrds.platform.storage.FileSystem.getExternalStorageFile(name);
        }

        @Override
        public void onBackPressed() {
            hide();
            GameLoop.addToScene(parent());
        }

        private Window parent() {
            return WndModStack.this;
        }
    }
}
