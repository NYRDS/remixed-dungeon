package com.nyrds.pixeldungeon.windows;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.platform.game.RemixedDungeon;
import com.nyrds.util.GuiProperties;
import com.watabou.noosa.Gizmo;
import com.watabou.noosa.Image;
import com.watabou.noosa.Text;
import com.watabou.noosa.ui.Component;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.sprites.ItemSprite;
import com.watabou.pixeldungeon.ui.RedButton;
import com.watabou.pixeldungeon.ui.Window;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.windows.IconTitle;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;

/**
 * Modal dialog laid out from a lua spec table (scripts/lib/window.lua is the
 * builder and documents the spec). Java only builds the widgets and lays them
 * out with the VBox/HBox pair; the logic stays in the button callbacks, which
 * travel by id - lua closures coerce to null across the bridge on html.
 *
 * A spec is a vertical box of rows; a row is either one widget spec or a
 * nested box: { h = { widgets... } } horizontal, { v = { widgets... } }
 * vertical. Buttons are numbered in document order and the window callback
 * receives that 1-based index.
 */
@LuaInterface
public class ScriptedWindow extends Window {

    private static WeakReference<ScriptedWindow> lastShown = new WeakReference<>(null);

    private final int width;
    private final int padX;
    private final int innerWidth;
    private final int callbackId;
    private final int onHideId;
    private final boolean modal;
    private final List<SButton> buttons = new ArrayList<>();
    private final List<Gizmo> built = new ArrayList<>();
    // direct parent box of each built widget (sibling-overlap checks skip these pairs)
    private final Map<Gizmo, Gizmo> parentOf = new HashMap<>();

    public ScriptedWindow(LuaTable spec) {
        super();

        LuaValue widthSpec = spec.get("width");
        // width = "fullscreen" (the string, NOT a number - luaj isstring() is
        // true for numbers too) spans the screen (WndHelper clamps to the display)
        width = !widthSpec.isnumber() && widthSpec.tojstring().equals("fullscreen")
                ? WndHelper.getFullscreenWidth()
                : widthSpec.optint(RemixedDungeon.landscape() ? STD_WIDTH_L : STD_WIDTH);
        // rows sit inside the horizontal padding
        padX = spec.get("padX").optint(0);
        innerWidth = Math.max(1, width - padX * 2);
        callbackId = spec.get("callback").optint(0);
        onHideId = spec.get("onHide").optint(0);
        modal = spec.get("modal").optboolean(false);
        int gap = spec.get("gap").optint(0);

        VBox vbox = new VBox();
        vbox.setGap(gap);
        vbox.setAlign(vAlign(spec.get("valign")));

        int rows = 0;
        LuaValue specRows = spec.get("rows");
        if (specRows.istable()) {
            rows = specRows.length();
            for (int i = 1; i <= rows; i++) {
                Gizmo row = build(specRows.get(i));
                int dx = specRows.get(i).get("dx").optint(0);
                if (dx != 0) {
                    // a row shifted sideways inside the padded box
                    row = new Inset(innerWidth, row, dx);
                }
                built.add(row);
                vbox.add(row);
            }
        }

        // the box measures itself as the rows plus a gap after each one,
        // trailing gap included, and overrides any height set on it - so the
        // window follows the box; padBottom trims (negative) or extends it
        float contentH = (rows > 0 ? vbox.childsHeight() : 0) + (float) spec.get("padBottom").optdouble(0);
        vbox.setRect(padX, 0, innerWidth, contentH);
        add(vbox);

        resize(width, (int) contentH);



        shown = true;
        lastShown = new WeakReference<>(this);
    }

    // one spec node -> a placed component ({ h = {...} } or { v = {...} } boxes)
    private Gizmo build(LuaValue node) {
        LuaValue h = node.get("h");
        if (h.istable()) {
            HBox hbox = new HBox(innerWidth);
            hbox.setGap(node.get("gap").optint(0));
            hbox.setAlign(hAlign(node.get("align")));
            for (int i = 1; i <= h.length(); i++) {
                Gizmo child = build(h.get(i));
                built.add(child);
                parentOf.put(child, hbox);
                hbox.add(child);
            }
            return hbox;
        }

        LuaValue v = node.get("v");
        if (v.istable()) {
            // a nested vertical box: widgets stacked tight (gap 0) inside the
            // padded rows, like the button stack of the java WndOptions
            VBox nested = new VBox();
            nested.setGap(node.get("gap").optint(0));
            for (int i = 1; i <= v.length(); i++) {
                Gizmo child = build(v.get(i));
                built.add(child);
                parentOf.put(child, nested);
                nested.add(child);
            }
            return nested;
        }

        if (node.isuserdata()) {
            // a ready Gizmo built java-side
            return (Gizmo) node.touserdata();
        }

        LuaValue button = node.get("button");
        if (button.istable()) {
            String label = button.get("label").tojstring();
            final int index = buttons.size() + 1;
            SButton btn = new SButton(label, () -> GameLoop.callWindowCallback(callbackId, index));

            LuaValue bWidth = button.get("width");
            String w = bWidth.tojstring();
            if (w.equals("auto")) {
                btn.autoSize();
            } else if (w.equals("half")) {
                // half of a two-button row
                btn.setSize((width - GAP) / 2, BUTTON_HEIGHT);
            } else {
                btn.setSize(bWidth.isnumber() ? (float) bWidth.todouble() : innerWidth, BUTTON_HEIGHT);
            }
            btn.enable(button.get("enabled").optboolean(true));
            buttons.add(btn);
            return btn;
        }

        String image = str(node.get("image"));
        LuaValue item = node.get("icon");
        if (item.isuserdata()) {
            Object icon = item.touserdata();
            if (icon instanceof Item) {
                TitleBar titlebar = new TitleBar();
                titlebar.icon(new ItemSprite((Item) icon));
                titlebar.label(str(node.get("title")));
                titleColor(node, titlebar);
                titlebar.place(innerWidth);
                return titlebar;
            }
            if (icon instanceof Image) {
                // any ready Image: a char sprite (Char:newSprite()) or an icon
                // (RPD.Icons.WARNING:get()); titled - a title bar, untitled - bare
                String title = str(node.get("title"));
                if (title.isEmpty()) {
                    return (Image) icon;
                }
                TitleBar titlebar = new TitleBar((Image) icon, title);
                titleColor(node, titlebar);
                titlebar.place(innerWidth);
                return titlebar;
            }
            // anything else - not an icon at all, fall through to the text below
        }
        if (!image.isEmpty()) {
            String title = str(node.get("title"));
            if (title.isEmpty()) {
                return new Image(image);
            }
            TitleBar titlebar = new TitleBar(new Image(image), title);
            titleColor(node, titlebar);
            titlebar.place(innerWidth);
            return titlebar;
        }

        Text text = node.get("highlight").toboolean()
                ? PixelScene.createMultilineHighlighted(str(node.get("text")), fontSize(node))
                : PixelScene.createMultiline(str(node.get("text")), fontSize(node));
        LuaValue color = node.get("color");
        if (color.isnumber()) {
            text.hardlight(color.toint());
        }
        text.maxWidth(node.get("maxWidth").optint(innerWidth));
        return text;
    }

    // lua nil -> "" (tojstring() would yield "nil")
    private static String str(LuaValue v) {
        return v.isnil() ? "" : v.tojstring();
    }

    // icon-row title color: item level tint, e.g. ItemSlot.UPGRADED / DEGRADED
    private static void titleColor(LuaValue node, TitleBar titlebar) {
        LuaValue color = node.get("color");
        if (color.isnumber()) {
            titlebar.color(color.toint());
        }
    }

    private static float fontSize(LuaValue node) {
        switch (node.get("size").tojstring()) {
            case "title":
                return GuiProperties.titleFontSize();
            case "medium":
                return GuiProperties.mediumTitleFontSize();
            default:
                return GuiProperties.regularFontSize();
        }
    }

    private static VBox.Align vAlign(LuaValue v) {
        switch (v.tojstring()) {
            case "center":
                return VBox.Align.Center;
            case "bottom":
                return VBox.Align.Bottom;
            default:
                return VBox.Align.Top;
        }
    }

    private static HBox.Align hAlign(LuaValue v) {
        switch (v.tojstring()) {
            case "right":
                return HBox.Align.Right;
            case "center":
                return HBox.Align.Center;
            case "width":
                return HBox.Align.Width;
            default:
                return HBox.Align.Left;
        }
    }

    // debug: live child rects of the window (absolute x, y; h, w)
    public String layoutDump() {
        StringBuilder sb = new StringBuilder();
        for (Gizmo g : built) {
            IPlaceable p = (IPlaceable) g;
            sb.append(g.getClass().getSimpleName()).append(String.format("@(%.1f,%.1f %.1fx%.1f) ", p.getX(), p.getY(), p.width(), p.height()));
        }
        return sb.toString();
    }

    // debug/tests (/debug/open_window "overflow" field): widgets sticking out
    // of the window or overlapping each other. Empty string = clean layout.
    // The tilesKind wart this exists for: auto-width buttons in an HBox
    // overlap when their labels need more than the window (negative computed
    // gap in HBox.alignWidth).
    public String overflowDump() {
        StringBuilder sb = new StringBuilder();
        int n = built.size();
        for (Gizmo g : built) {
            IPlaceable p = (IPlaceable) g;
            float w = p.width(), h = p.height();
            if (w <= 0 && h <= 0) {
                continue;
            }
            // right/bottom edges get a 2.5px allowance: boxes count a trailing
            // gap after every row (the padBottom convention) and the window
            // height truncates to int - a sub-2.5px overhang is that, not a bug
            if (p.getX() < -0.5f || p.getY() < -0.5f
                    || p.getX() + w > width + 2.5f || p.getY() + h > height + 2.5f) {
                sb.append(g.getClass().getSimpleName()).append(" sticks out of ")
                  .append(width).append('x').append(height).append(' ');
            }
        }
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                Gizmo gi = built.get(i);
                Gizmo gj = built.get(j);
                if (parentOf.get(gi) == gj || parentOf.get(gj) == gi) {
                    continue; // a box and its own child
                }
                IPlaceable a = (IPlaceable) gi;
                IPlaceable b = (IPlaceable) gj;
                if (contains(a, b) || contains(b, a)) {
                    continue; // containment is normal
                }
                if (a.getX() < b.getX() + b.width() - 0.5f
                        && b.getX() < a.getX() + a.width() - 0.5f
                        && a.getY() < b.getY() + b.height() - 0.5f
                        && b.getY() < a.getY() + a.height() - 0.5f) {
                    sb.append(gi.getClass().getSimpleName()).append('+')
                      .append(gj.getClass().getSimpleName()).append(" overlap ");
                }
            }
        }
        if (sb.length() > 0 && !overflowLogged) {
            GLog.w("Window layout overflow: %s", sb.toString().trim());
            overflowLogged = true;
        }
        return sb.length() > 0 ? sb.toString().trim() : "";
    }

    // containment with an epsilon (a nested box inside its row)
    private static boolean contains(IPlaceable outer, IPlaceable inner) {
        return outer.getX() <= inner.getX() + 0.5f && outer.getY() <= inner.getY() + 0.5f
                && outer.getX() + outer.width() >= inner.getX() + inner.width() - 0.5f
                && outer.getY() + outer.height() >= inner.getY() + inner.height() - 0.5f;
    }

    private boolean shown;
    private boolean overflowLogged;

    @Override
    public void hide() {
        if (shown) {
            shown = false;
            // generic close hook (fires on back-press too; a button press hides
            // first, so the onClick runs after this)
            if (onHideId != 0) {
                GameLoop.callWindowCallback(onHideId, 0);
            }
        }
        super.hide();
    }

    // modal = true: the back key cannot dismiss the window
    @Override
    public void onBackPressed() {
        if (!modal) {
            super.onBackPressed();
        }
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

    // debug (/debug/lua_eval): the button labels in click order
    public String debugLabels() {
        StringBuilder sb = new StringBuilder();
        for (SButton btn : buttons) {
            if (sb.length() > 0) {
                sb.append(" | ");
            }
            sb.append(btn.labelText());
        }
        return sb.toString();
    }

    // debug (/debug/window_click): press the 1-based button like a touch would
    public void debugClick(int index) {
        if (index >= 1 && index <= buttons.size()) {
            buttons.get(index - 1).click();
        }
    }

    // a row with a horizontal offset: places its child and reports its size
    private static class Inset extends Component {
        private final int boxWidth;
        private final Gizmo child;
        private final int dx;

        Inset(int boxWidth, Gizmo child, int dx) {
            this.boxWidth = boxWidth;
            this.child = child;
            this.dx = dx;
            add(child);
            // measured before the first layout
            width = boxWidth;
            height = ((IPlaceable) child).height();
        }

        @Override
        public void layout() {
            ((IPlaceable) child).setPos(x + dx, y);
            width = boxWidth;
            height = ((IPlaceable) child).height();
        }
    }

    /**
     * IconTitle as the java windows see it: the window reserves the height of
     * its construction-time layout (22px for an item sprite - the label's
     * font metrics are not normalized yet), while the bar itself keeps
     * re-laying out and settles at 18px with the label at y=9. height()
     * reports the reserved height to the box.
     */
    private static class TitleBar extends IconTitle {
        private float reserved;

        TitleBar() {
            super();
        }

        TitleBar(Image icon, String label) {
            super(icon, label);
        }

        void place(int width) {
            setRect(0, 0, width, 0);
            reserved = height;
        }

        @Override
        public float height() {
            return reserved > 0 ? reserved : super.height();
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

        String labelText() {
            return text.text();
        }
    }
}
