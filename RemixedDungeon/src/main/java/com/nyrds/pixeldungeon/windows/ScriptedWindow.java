package com.nyrds.pixeldungeon.windows;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.platform.game.RemixedDungeon;
import com.nyrds.util.GuiProperties;
import com.watabou.noosa.Text;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.sprites.ItemSprite;
import com.watabou.pixeldungeon.ui.RedButton;
import com.watabou.pixeldungeon.ui.Window;
import com.watabou.pixeldungeon.windows.IconTitle;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;

/**
 * Modal dialog built from a lua spec table (scripts/lib/window.lua is the builder):
 * <pre>
 * { title      = string,            -- heading (IconTitle label when icon given, else title text)
 *   icon       = Item,              -- optional: ItemSprite of it in the title bar
 *   text       = string,            -- resolved text, not a string id
 *   highlight  = true,              -- createMultilineHighlighted instead of createMultiline
 *   width      = number,            -- optional fixed width (default 120 portrait / 160 landscape)
 *   buttons    = { {label=string, full=bool}, ... },  -- two half-width per row, full = own row
 *   callback   = number,            -- WindowCallbacks id, invoked with the 1-based button index
 * }
 * </pre>
 * Callbacks travel by id, never as function references: lua closures coerce to null
 * across the bridge on html.
 */
@LuaInterface
public class ScriptedWindow extends Window {

    private static final int WIDTH      = 120;
    private static final int L_WIDTH    = 160;
    private static final int BTN_HEIGHT = 18;

    private static WeakReference<ScriptedWindow> lastShown = new WeakReference<>(null);

    private final List<SButton> buttons = new ArrayList<>();

    public ScriptedWindow(LuaTable spec) {
        super();

        int callbackId = spec.get("callback").optint(0);
        int width = spec.get("width").optint(RemixedDungeon.landscape() ? L_WIDTH : WIDTH);

        String title = spec.get("title").tojstring();

        LuaValue icon = spec.get("icon");
        float titleBottom;
        if (icon.isuserdata() && icon.touserdata() instanceof Item) {
            IconTitle titlebar = new IconTitle();
            titlebar.icon(new ItemSprite((Item) icon.touserdata()));
            titlebar.label(title);
            titlebar.setRect(0, 0, width, 0);
            add(titlebar);
            titleBottom = titlebar.bottom();
        } else {
            Text heading = PixelScene.createMultiline(title, GuiProperties.titleFontSize());
            heading.hardlight(TITLE_COLOR);
            heading.maxWidth(width);
            add(heading);
            titleBottom = heading.height();
        }

        String message = spec.get("text").tojstring();
        Text text = spec.get("highlight").toboolean()
                ? PixelScene.createMultilineHighlighted(message, GuiProperties.regularFontSize())
                : PixelScene.createMultiline(message, GuiProperties.regularFontSize());
        text.maxWidth(width);
        text.setX(0);
        text.setY(titleBottom + GAP);
        add(text);

        LuaValue specButtons = spec.get("buttons");
        int count = specButtons.istable() ? specButtons.length() : 0;

        float half = (width - GAP) / 2;
        float textBottom = text.getY() + text.height();
        float y = textBottom + GAP;    // top of the current button row
        float x = 0;
        int inRow = 0;
        for (int i = 1; i <= count; i++) {
            LuaValue b = specButtons.get(i);
            final int index = i;

            SButton btn = new SButton(b.get("label").tojstring(), () -> GameLoop.callWindowCallback(callbackId, index));
            boolean full = b.get("full").toboolean();

            // a full-width button always opens a row of its own
            if (full && inRow == 1) {
                y += BTN_HEIGHT + GAP;
                inRow = 0;
            }

            btn.setRect(x, y, full ? width : half, BTN_HEIGHT);
            add(btn);
            buttons.add(btn);

            if (full || inRow == 1) {
                // row complete: next row starts under it
                y = btn.bottom() + GAP;
                x = 0;
                inRow = 0;
            } else {
                x = btn.right() + GAP;
                inRow = 1;
            }
        }

        resize(width, (int) (count > 0 ? y - GAP : textBottom + GAP));
        shown = true;
        lastShown = new WeakReference<>(this);
    }

    private boolean shown;

    @Override
    public void hide() {
        shown = false;
        super.hide();
    }

    // debug: the live scripted window (the last shown one if it is still up), else null
    public static ScriptedWindow lastShown() {
        ScriptedWindow wnd = lastShown.get();
        return wnd != null && wnd.shown ? wnd : null;
    }

    // debug: button count
    public int getMembersCount() {
        return buttons.size();
    }

    // debug (/debug/window_click): press the 1-based button like a touch would
    public void debugClick(int index) {
        if (index >= 1 && index <= buttons.size()) {
            buttons.get(index - 1).click();
        }
    }

    private class SButton extends RedButton {
        private final Runnable action;

        SButton(String label, Runnable action) {
            super(label);
            this.action = action;
        }

        @Override
        protected void onClick() {
            click();
        }

        void click() {
            hide();
            action.run();
        }
    }
}
