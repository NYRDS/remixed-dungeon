package com.nyrds.pixeldungeon.windows;

import android.view.KeyEvent;
import com.nyrds.pixeldungeon.game.KeyBindings;
import com.nyrds.LuaInterface;
import com.nyrds.lua.LuaEngine;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.items.ItemUtils;
import com.nyrds.pixeldungeon.items.common.AlchemyBridge;
import com.nyrds.pixeldungeon.mobs.common.MobFactory;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.audio.Sample;
import com.nyrds.platform.compatibility.RectF;
import com.nyrds.platform.game.RemixedDungeon;
import com.nyrds.platform.input.Touchscreen;
import com.nyrds.util.GuiProperties;
import com.nyrds.util.ModdingBase;
import com.nyrds.util.ModdingMode;
import com.watabou.gltextures.TextureCache;
import com.watabou.noosa.BitmapText;
import com.watabou.noosa.ColorBlock;
import com.watabou.noosa.Gizmo;
import com.watabou.noosa.Group;
import com.watabou.noosa.Image;
import com.watabou.noosa.NinePatch;
import com.watabou.noosa.Text;
import com.watabou.noosa.TouchArea;
import com.watabou.noosa.Visual;
import com.watabou.noosa.ui.Button;
import com.watabou.utils.PointF;
import com.watabou.noosa.ui.Component;
import com.watabou.pixeldungeon.Assets;
import com.watabou.pixeldungeon.Chrome;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.items.Heap;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.sprites.ItemSprite;
import com.watabou.pixeldungeon.ui.CheckBox;
import com.watabou.pixeldungeon.ui.ItemSlot;
import com.watabou.pixeldungeon.ui.KeyNav;
import com.watabou.pixeldungeon.ui.RedButton;
import com.watabou.pixeldungeon.ui.ScrollPane;
import com.watabou.pixeldungeon.ui.SimpleButton;
import com.watabou.pixeldungeon.ui.Slider;
import com.watabou.pixeldungeon.ui.Window;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.windows.IconTitle;
import com.watabou.pixeldungeon.windows.ItemPlaceholder;
import com.watabou.pixeldungeon.windows.Selector;
import com.watabou.utils.GameMath;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;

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
 *
 * A row may also be { scroll = { rows = {...}, h = <px> } } - a scroll zone
 * (ScrollPane, the GenericInfo pattern): the rows scroll inside it, the zone
 * takes its content height or the given h. Without h it is the FLEXIBLE zone
 * (one per window): when the spec carries maxHeight and the content is
 * clipped, the zone absorbs the deficit so the window never grows past it.
 *
 * Top-level spec.tabs = { { title = ..., rows = {...} }, ... } replaces the
 * rows with tab pages: only the selected tab's rows are visible, the strip
 * sits below the content (WndTabbed look: Chrome TAB_SELECTED/UNSELECTED
 * ninepatches + a centered title label), the window height follows the
 * tallest page. Spec keys: tabWidth (default width/#tabs), height (explicit
 * window height, else tallest page), maxHeight also applies.
 */
@LuaInterface
public class ScriptedWindow extends Window {

    private static WeakReference<ScriptedWindow> lastShown = new WeakReference<>(null);

    private static final int TAB_HEIGHT = 25; // WndTabbed.tabHeight()

    private int width;
    private final int padX;
    private int innerWidth;
    private final int callbackId;
    private final int onHideId;
    private final int onBackId;
    private final boolean modal;
    private final String scriptedId;
    private final List<SButton> buttons = new ArrayList<>();
    private final List<ItemSlot> gridCells = new ArrayList<>();
    private final List<ImageButton> imageButtons = new ArrayList<>();
    private final List<Gizmo> built = new ArrayList<>();
    // direct parent box of each built widget (sibling-overlap checks skip these pairs)
    private final Map<Gizmo, Gizmo> parentOf = new HashMap<>();
    // tabs: one page box per tab, strip below the content
    private final List<VBox> pages = new ArrayList<>();
    private final List<STab> stabs = new ArrayList<>();
    private int selectedTab = -1;
    // keyboard grid cursor (desktop): the focused cell; null until an arrow
    // key is pressed, dropped when its page hides or the cell disables
    private GridCell focusedCell;
    // the flexible scroll zones (scroll rows without h) - each absorbs the
    // height shortfall of the box it lives in (the window body or a tab page)
    private static final class FlexZone {
        final ScrollPane zone;
        final VBox owner;
        final float natural;

        FlexZone(ScrollPane zone, VBox owner, float natural) {
            this.zone = zone;
            this.owner = owner;
            this.natural = natural;
        }
    }

    private final List<FlexZone> flexZones = new ArrayList<>();
    // every scroll zone of the window, fixed-height ones too - the keyboard
    // cursor scrolls its focus into view through them
    private final List<ScrollPane> scrollPanes = new ArrayList<>();

    public ScriptedWindow(LuaTable spec) {
        super();

        LuaValue widthSpec = spec.get("width");
        boolean wrapWidth = !widthSpec.isnumber() && widthSpec.tojstring().equals("wrap");
        // width = "fullscreen" (the string, NOT a number - luaj isstring() is
        // true for numbers too) spans the screen (WndHelper clamps to the display)
        width = wrapWidth
                ? RemixedDungeon.landscape() ? STD_WIDTH_L : STD_WIDTH_P
                : !widthSpec.isnumber() && widthSpec.tojstring().equals("fullscreen")
                ? WndHelper.getFullscreenWidth()
                : widthSpec.optint(RemixedDungeon.landscape() ? STD_WIDTH_L : STD_WIDTH);
        // rows sit inside the horizontal padding
        padX = spec.get("padX").optint(0);
        innerWidth = Math.max(1, width - padX * 2);
        callbackId = spec.get("callback").optint(0);
        onHideId = spec.get("onHide").optint(0);
        onBackId = spec.get("onBack").optint(0);
        modal = spec.get("modal").optboolean(false);
        scriptedId = str(spec.get("id"));
        int gap = spec.get("gap").optint(0);

        VBox vbox = new VBox();
        vbox.setGap(gap);
        vbox.setAlign(vAlign(spec.get("valign")));

        currentBox = vbox;
        buildRows(spec.get("rows"), vbox);

        LuaValue tabsSpec = spec.get("tabs");
        int tabCount = tabsSpec.istable() ? tabsSpec.length() : 0;

        // common rows height (0 without rows); tab pages start below it
        float commonH = vbox.childsHeight();

        float maxTabH = 0;
        for (int i = 1; i <= tabCount; i++) {
            LuaValue tab = tabsSpec.get(i);
            VBox page = new VBox();
            page.setGap(tab.get("gap").optint(0));
            page.setAlign(vAlign(tab.get("valign")));
            currentBox = page;
            buildRows(tab.get("rows"), page);
            float padTop = (float) tab.get("padTop").optdouble(0);
            float pageH = padTop + page.childsHeight() + (float) tab.get("padBottom").optdouble(0);
            maxTabH = Math.max(maxTabH, pageH);
            page.setRect(padX, commonH + padTop, innerWidth, pageH);
            page.setVisible(page.setActive(false));
            built.add(page);
            pages.add(page);
            add(page);
        }

        // the box measures itself as the rows plus a gap after each one,
        // trailing gap included, and overrides any height set on it - so the
        // window follows the box; padBottom trims (negative) or extends it,
        // padTop adds space ABOVE the rows (content starts there)
        float padTop = (float) spec.get("padTop").optdouble(0);
        float contentH = padTop + commonH + maxTabH + (float) spec.get("padBottom").optdouble(0);

        // maxHeight caps the window; the flexible scroll zones absorb
        // the deficit so the content scrolls instead of the window growing
        LuaValue maxHS = spec.get("maxHeight");
        if (maxHS.isnumber() && contentH > maxHS.todouble()) {
            contentH = (float) maxHS.todouble();
            for (FlexZone fz : flexZones) {
                // vbox childsHeight = sum(height + gap) per row; everything
                // except the flexible zone must stay visible above it
                float rest = contentH
                        - (float) spec.get("padBottom").optdouble(0)
                        - (fz.owner.childsHeight() - fz.natural);
                fz.zone.setSize(innerWidth, Math.max(0, rest));
            }
        }

        if (wrapWidth) {
            // the window hugs the rows (the WndBadge shape): widest row + the
            // padding. Buttons sized before the wrap keep the placeholder
            // innerWidth - wrap windows must not rely on that
            // NO visibility filter: tab pages are hidden by default here
            // (selectTab(0) runs later) - they are the content being wrapped
            float rowsW = 0;
            for (Gizmo g : built) {
                rowsW = Math.max(rowsW, ((IPlaceable) g).width());
            }
            width = Math.max(1, (int) rowsW + padX * 2);
            innerWidth = Math.max(1, width - padX * 2);
            // rows laid out inside the wrapped width (centering, spreads)
            for (Gizmo g : built) {
                if (g instanceof HBox) {
                    ((HBox) g).setMaxWidth(innerWidth);
                }
            }
        }

        if (commonH > 0 || tabCount == 0) {
            vbox.setRect(padX, padTop, innerWidth, contentH);
            add(vbox);
        }

        LuaValue heightSpec = spec.get("height");
        int wndH = heightSpec.isnumber() ? heightSpec.toint() : (int) contentH;

        // the flexible scroll zones absorb ANY shortfall (an explicit height
        // or a maxHeight cap) - the catalogus window is sized explicitly and
        // each list zone takes what is left of its own page
        if (!flexZones.isEmpty() && wndH < contentH) {
            float padB = (float) spec.get("padBottom").optdouble(0);
            for (FlexZone fz : flexZones) {
                float rest = wndH - padTop - padB - (fz.owner.childsHeight() - fz.natural);
                fz.zone.setSize(innerWidth, Math.max(0, rest));
            }
            contentH = wndH;
        }

        resize(width, wndH);

        if (tabCount > 0) {
            LuaValue twSpec = spec.get("tabWidth");
            float tw = twSpec.isnumber() ? (float) twSpec.todouble() : (float) width / tabCount;
            float tx = -chrome.marginLeft() + 1; // WndTabbed.add
            for (int i = 1; i <= tabCount; i++) {
                STab st;
                LuaValue tabIconSpec = tabsSpec.get(i).get("icon");
                if (tabIconSpec.isuserdata() && tabIconSpec.touserdata() instanceof Image) {
                    st = new STab(i - 1, str(tabsSpec.get(i).get("title")), tw, TAB_HEIGHT, (Image) tabIconSpec.touserdata());
                } else {
                    st = new STab(i - 1, str(tabsSpec.get(i).get("title")), tw, TAB_HEIGHT, null);
                }
                st.setRect(tx, height, tw, TAB_HEIGHT);
                tx += tw;
                add(st);
                stabs.add(st);
            }
            // spec key tab = N (1-based): the initially selected page (the
            // save-slot picker opens on the hero's own difficulty)
            int initialTab = spec.get("tab").optint(1);
            selectTab(Math.max(0, Math.min(tabCount - 1, initialTab - 1)));
            // WndTabbed.resize: the strip hangs below the window box, the
            // camera must cover it (recentred like the window itself)
            camera.resize((int) chrome.width, chrome.marginTop() + height + TAB_HEIGHT);
            camera.x = (int) (GameLoop.width - camera.screenWidth()) / 2;
            camera.y = (int) (GameLoop.height - camera.screenHeight()) / 2;
        }

        shown = true;
        lastShown = new WeakReference<>(this);
    }

    // the box build() is currently filling (flexible zones register against it)
    private VBox currentBox;

    // a rows array into a vertical box (the window body or a tab page)
    private void buildRows(LuaValue specRows, VBox box) {
        if (!specRows.istable()) {
            return;
        }
        int rows = specRows.length();
        for (int i = 1; i <= rows; i++) {
            Gizmo row = build(specRows.get(i));
            int dx = specRows.get(i).get("dx").optint(0);
            if (dx != 0) {
                // a row shifted sideways inside the padded box
                row = new Inset(innerWidth, row, dx);
            }
            built.add(row);
            box.add(row);
        }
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

        LuaValue sc = node.get("scroll");
        if (sc.istable()) {
            // scroll zone (the GenericInfo pattern): the rows live in their
            // own box inside a ScrollPane; their layout is NOT tracked for
            // overflowDump - clipped-by-design content would false-positive
            VBox inner = new VBox();
            inner.setGap(sc.get("gap").optint(0));
            int tracked = built.size();
            buildRows(sc.get("rows"), inner);
            built.subList(tracked, built.size()).clear(); // inner rows untracked
            float natH = inner.childsHeight() + (float) sc.get("padBottom").optdouble(0);
            inner.setRect(0, 0, innerWidth, natH);
            ScrollPane sp = new ScrollPane(inner);
            scrollPanes.add(sp);
            LuaValue zoneH = sc.get("h");
            sp.setRect(0, 0, innerWidth, zoneH.isnumber() ? (float) zoneH.todouble() : natH);
            if (!zoneH.isnumber()) {
                flexZones.add(new FlexZone(sp, currentBox, natH));
            }
            return sp;
        }

        if (node.isuserdata()) {
            // a ready Gizmo built java-side
            return (Gizmo) node.touserdata();
        }

        LuaValue pad = node.get("pad");
        if (pad.isnumber()) {
            // a fixed-height invisible spacer row (the java statSlot group gaps)
            Component spacer = new Component(true);
            spacer.setSize(innerWidth, (float) pad.todouble());
            return spacer;
        }

        LuaValue iconText = node.get("icontext");
        if (iconText.istable()) {
            // a tappable icon+label row (the buff rows of the char window):
            // the tap fires the row's own callback id and does NOT hide the
            // window - the tapped info window stacks on top (java WndChar)
            Image rowIcon = null;
            LuaValue iconVal = iconText.get("icon");
            if (iconVal.isuserdata()) {
                Object o = iconVal.touserdata();
                if (o instanceof Item) {
                    // an item icon: the ItemSprite rides as an Image
                    // (MovieClip extends Image) - the ranking items tab
                    rowIcon = new ItemSprite((Item) o);
                } else if (o instanceof Image) {
                    rowIcon = (Image) o;
                }
            }
            IconTextRow row = new IconTextRow(iconText, rowIcon, str(iconText.get("text")), iconText.get("callback").optint(0));
            LuaValue rowColor = iconText.get("color");
            if (rowColor.isnumber()) {
                row.setTextColor(rowColor.toint());
            }
            return row;
        }

        LuaValue sprites = node.get("sprites");
        if (sprites.istable()) {
            return new SpriteRow(sprites);
        }

        LuaValue grid = node.get("grid");
        if (grid.istable()) {
            return new ItemGrid(grid);
        }

        LuaValue imageButton = node.get("imageButton");
        if (imageButton.istable()) {
            return new ImageButton(imageButton);
        }

        LuaValue checkbox = node.get("checkbox");
        if (checkbox.istable()) {
            return new SCheckBox(checkbox);
        }

        LuaValue selector = node.get("selector");
        if (selector.istable()) {
            return new SSelector(selector);
        }

        LuaValue slider = node.get("slider");
        if (slider.istable()) {
            return new SSlider(slider);
        }

        LuaValue iconButton = node.get("iconButton");
        if (iconButton.istable()) {
            // a bare tappable icon (the SimpleButton look - the slot picker's
            // delete/sync buttons), fires its own callback WITHOUT hiding
            Image img = (Image) iconButton.get("icon").touserdata(Image.class);
            SSimpleButton btn = new SSimpleButton(img, iconButton.get("callback").optint(0));
            built.add(btn);
            return btn;
        }

        LuaValue button = node.get("button");
        if (button.istable()) {
            String label = button.get("label").tojstring();
            final int index = buttons.size() + 1;
            // a sticky button stays on screen and re-taps: window.lua gives it
            // its own repeatable id - the shared dispatcher is one-shot, the
            // first consuming click would leave every later button dead
            final int stickyCallbackId = button.get("persistentCallback").optint(0);
            SButton btn = new SButton(label, () -> {
                if (stickyCallbackId > 0) {
                    GameLoop.callWindowCallbackPersistent(stickyCallbackId, index);
                } else {
                    GameLoop.callWindowCallback(callbackId, index);
                }
            });

            LuaValue bWidth = button.get("width");
            String w = bWidth.tojstring();
            if (w.equals("auto")) {
                btn.autoSize();
            } else if (w.equals("half")) {
                // half of a two-button row
                btn.setSize((width - GAP) / 2, BUTTON_HEIGHT);
            } else if (w.equals("thirds")) {
                // one of three equal buttons in a row (the java WndItem
                // VHBox flows its actions side-by-side)
                btn.setSize((width - 2 * GAP) / 3, BUTTON_HEIGHT);
            } else {
                btn.setSize(bWidth.isnumber() ? (float) bWidth.todouble() : innerWidth, BUTTON_HEIGHT);
            }
            btn.enable(button.get("enabled").optboolean(true));
            // sticky = true: the click runs WITHOUT hiding (the java StatsTab
            // Catalogus/Journal buttons open their windows on top)
            btn.setSticky(button.get("sticky").optboolean(false));
            LuaValue bIcon = button.get("icon");
            if (bIcon.isuserdata() && bIcon.touserdata() instanceof Image) {
                // the java MenuButton icon (the restart button's class glyph,
                // the difficulty mob avatars)
                btn.icon((Image) bIcon.touserdata());
            }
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
            if (icon instanceof Heap) {
                // an unopened heap (chest/tomb/skeleton...) has no peek Item -
                // ItemSprite(Heap) renders the heap's own sprite
                TitleBar titlebar = new TitleBar();
                titlebar.icon(new ItemSprite((Heap) icon));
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
        if (color.isnumber() && color.toint() != 0) {
            text.hardlight(color.toint());
        }
        text.maxWidth(node.get("maxWidth").optint(innerWidth));
        // align = "center": the row centers itself in the padded box (the java
        // WndBag title style). Measured at build time like the java ctor did.
        if (node.get("align").tojstring().equals("center")) {
            int dx = Math.max(0, (int) PixelScene.align((innerWidth - text.width()) / 2));
            return new Inset(innerWidth, text, dx);
        }
        return text;
    }

    // lua nil -> "" (tojstring() would yield "nil")
    private static String str(LuaValue v) {
        return v.isnil() ? "" : v.tojstring();
    }

    private static List<String> stringList(LuaValue table) {
        List<String> out = new ArrayList<>();
        if (table.istable()) {
            for (int i = 1; i <= table.length(); i++) {
                out.add(str(table.get(i)));
            }
        }
        return out;
    }

    // the alchemy FX (java WndAlchemy): a procedural TransmutationCircle
    // seeded with the recipe, ghosted, floating behind the window content.
    // spec = { inputs = {name...}, outputs = {name...} } (kind names)
    @LuaInterface
    public void setCircle(LuaTable spec) {
        TransmutationCircle circle = new TransmutationCircle();
        circle.setRecipe(stringList(spec.get("inputs")), stringList(spec.get("outputs")));
        circle.alpha(0.3f);
        circle.setScale(0.4f);
        // the texture upload is deferred to the first GL bind - width reads 0
        // here, so center on the fixed base size instead of circle.width()
        // (the old math parked the FX at the window's bottom-right corner)
        float drawn = TransmutationCircle.BASE_SIZE * 0.4f;
        circle.setPos((width - drawn) / 2f, (height - drawn) / 2f);
        addAfter(circle, chrome);
    }

    // icon-row title color: item level tint (ItemSlot.UPGRADED / DEGRADED).
    // 0 = "no tint" (TradeHelper:titleColor's plain-case sentinel) - it must
    // not reach hardlight(0), which paints the label black: the java WndItem
    // only tinted when the level was known and non-zero (bd r2hp)
    private static void titleColor(LuaValue node, TitleBar titlebar) {
        LuaValue color = node.get("color");
        if (color.isnumber() && color.toint() != 0) {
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

    // the window's stable script id (spec key "id", e.g. "infoItem"); "" when
    // unset - lets lua callers (autoTestAi, tests) identify a migrated window
    // regardless of which java class hosts it
    @LuaInterface
    public String getScriptedId() {
        return scriptedId;
    }

    // tab switch (tests / debug endpoints; the strip itself is touchable too)
    @LuaInterface
    public void debugSelectTab(int index) {
        selectTab(index);
    }

    private void selectTab(int index) {
        if (index < 0 || index >= pages.size() || index == selectedTab) {
            return;
        }
        selectedTab = index;
        for (int j = 0; j < pages.size(); j++) {
            boolean sel = j == index;
            VBox page = pages.get(j);
            page.setVisible(page.setActive(sel));
            stabs.get(j).setSelected(sel);
        }
    }

    // debug: live child rects of the window (absolute x, y; h, w)
    public String layoutDump() {
        StringBuilder sb = new StringBuilder();
        for (Gizmo g : built) {
            IPlaceable p = (IPlaceable) g;
            sb.append(g.getClass().getSimpleName()).append(String.format("@(%.1f,%.1f %.1fx%.1f) ", p.getX(), p.getY(), p.width(), p.height()));
        }
        for (STab st : stabs) {
            sb.append(String.format("Tab@(%.1f,%.1f %.1fx%.1f) ", st.getX(), st.getY(), st.width(), st.height()));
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
            if (!chainVisible(g)) {
                continue; // hidden tab pages overlap by construction - not a defect
            }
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
                // the alignWidth HBox counts its computed spread gap as width
                // (the trailing-gap wart) - the drawn content ends at the last
                // child, so judge those by the children, not the bookkeeping
                if (g instanceof BasicBox && ((BasicBox) g).contentRight() <= width + 2.5f) {
                    continue;
                }
                sb.append(g.getClass().getSimpleName()).append(" sticks out of ")
                  .append(width).append('x').append(height).append(' ');
            }
        }
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                Gizmo gi = built.get(i);
                Gizmo gj = built.get(j);
                if (!chainVisible(gi) || !chainVisible(gj)) {
                    continue; // hidden tab pages overlap by construction
                }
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

    // the visibility CHAIN (every parent's own flag): Gizmo.isVisible walks
    // the chain, but Visual (every Text) overrides it with a camera-bounds
    // check that ignores the chain - hidden tab pages' texts pass it, so the
    // overflow/tab logic must walk the flags itself
    private static boolean chainVisible(Gizmo g) {
        for (Gizmo p = g; p != null; p = p.getParent()) {
            if (!p.getVisible()) {
                return false;
            }
        }
        return true;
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
            // user-dismiss hook (back key + outside tap - both land here),
            // AFTER hide() so the onHide cleanup ran first. Distinct from
            // onHide: a hide-on-click button fires only onHide, and a window
            // that queues a game action on click (charWnd mob actions) must
            // NOT re-ready the selector there - readyAndIdle() would null the
            // just-queued nextAction and the action would never run (bd 416z)
            if (onBackId != 0) {
                GameLoop.callWindowCallback(onBackId, 0);
            }
        }
    }

    // d0tl: every static below needs its own @LuaInterface - on mod engines
    // the luajava fork enforces the interface map and strips un-annotated
    // methods from the bound class, so the built-in window scripts' SW:show
    // calls died with "wrong number of arguments" (base engines run
    // advisory-only and never noticed)

    @LuaInterface
    public static Window show(String name, Object... args) {
        return showMethod(name, "show", args);
    }

    // lua-facing fixed arities: the varargs statics do not coerce from
    // scripts (luajava packs no varargs tail, the call dies with "wrong
    // number of arguments") - the script call sites use these
    @LuaInterface
    public static Window show(String name) {
        return showMethod(name, "show");
    }

    @LuaInterface
    public static Window show(String name, Object a1) {
        return showMethod(name, "show", a1);
    }

    @LuaInterface
    public static Window show(String name, Object a1, Object a2) {
        return showMethod(name, "show", a1, a2);
    }

    @LuaInterface
    public static Window show(String name, Object a1, Object a2, Object a3) {
        return showMethod(name, "show", a1, a2, a3);
    }

    @LuaInterface
    public static Window showMethod(String name, String method) {
        return showMethodImpl(name, method, new Object[0]);
    }

    @LuaInterface
    public static Window showMethod(String name, String method, Object a1) {
        return showMethodImpl(name, method, new Object[]{a1});
    }

    @LuaInterface
    public static Window showMethod(String name, String method, Object a1, Object a2) {
        return showMethodImpl(name, method, new Object[]{a1, a2});
    }

    @LuaInterface
    public static Window showMethod(String name, String method, Object a1, Object a2, Object a3) {
        return showMethodImpl(name, method, new Object[]{a1, a2, a3});
    }

    // windows that must NOT be moddable (Mike 2026-12-10 ruling, bd r163):
    // menus/settings/save-slot/ranking resolve from the built-in scripts only,
    // a mod shipping a same-named script is ignored (logged)
    private static final Set<String> BUILTIN_ONLY = Set.of(
            "wndSaveSlotSelect", "wndRanking", "wndInGameMenu", "wndMenuCommon",
            "wndSettingsInGame", "wndSelectLanguage", "wndInGameUiSettings",
            "wndUiSettings", "wndSettings", "wndGameplayCustomization",
            "wndGameplaySettings", "wndShopOptions", "wndDifficultyOptions");

    public static Window showMethod(String name, String method, Object... args) {
        return showMethodImpl(name, method, args);
    }

    private static Window showMethodImpl(String name, String method, Object[] args) {
        if (args == null) {
            // lua callers reaching the varargs tail with zero extra args
            // coerce it to null (the luajava varargs trap)
            args = new Object[0];
        }
        String scriptFile = "scripts/windows/" + name;
        EventCollector.setSessionData("script", scriptFile);
        LuaValue[] luaArgs = new LuaValue[args.length];
        for (int i = 0; i < args.length; i++) {
            luaArgs[i] = args[i] == null ? LuaValue.NIL : CoerceJavaToLua.coerce(args[i]);
        }
        boolean pinned = BUILTIN_ONLY.contains(name);
        if (pinned && !ModdingMode.activeMod().equals(ModdingBase.REMIXED)
                && ModdingMode.isResourceExists(scriptFile)) {
            GLog.w("Mod script %s ignored: %s is built-in-only", scriptFile, name);
        }
        LuaValue ret;
        try {
            ret = (pinned ? LuaEngine.requireBuiltIn(scriptFile) : LuaEngine.require(scriptFile))
                    .get(method)
                    .invoke(luaArgs)
                    .arg1();
        } catch (LuaError e) {
            // the window script died - the game must survive it (the desktop
            // uncaught handler System.exits); the window just does not open
            GLog.w("Window script %s.%s failed: %s", scriptFile, method, e.getMessage());
            EventCollector.logException(e);
            return null;
        }
        return ret.isuserdata(Window.class) ? (Window) ret.touserdata(Window.class) : null;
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

    // debug (/debug/lua_eval + autoTestAi): the button labels in click order
    @LuaInterface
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

    // debug (/debug/window_click + autoTestAi): press the 1-based button like
    // a touch would (hide first, then the lua callback)
    @LuaInterface
    public void debugClick(int index) {
        if (index >= 1 && index <= buttons.size()) {
            buttons.get(index - 1).click();
        }
    }

    // debug/tests: tap the 1-based grid cell like a touch would (the cell's
    // own activation rules apply - placeholders/empty cells are inert)
    @LuaInterface
    public void debugClickCell(int index) {
        if (index >= 1 && index <= gridCells.size() && gridCells.get(index - 1) instanceof GridCell) {
            ((GridCell) gridCells.get(index - 1)).debugTap();
        }
    }

    // debug/tests: long-press the 1-based grid cell like a touch would
    // (the bag's quickslot binding path - s4 wiring needs a driver)
    @LuaInterface
    public void debugLongClickCell(int index) {
        if (index >= 1 && index <= gridCells.size() && gridCells.get(index - 1) instanceof GridCell) {
            ((GridCell) gridCells.get(index - 1)).onLongClick();
        }
    }

    // debug/tests (/debug/run_lua): drive the window's key handling - the
    // cell and button cursors walk without a real OS key event
    @LuaInterface
    public String debugKeyPress(int code) {
        String before = focusedCell == null ? "none"
                : focusedCell.cellIndex + "@" + Math.round(placedPos(focusedCell)[0]) + "," + Math.round(placedPos(focusedCell)[1]);
        boolean handled = onKeyPressed(code);
        String after = focusedCell == null ? "none"
                : focusedCell.cellIndex + "@" + Math.round(placedPos(focusedCell)[0]) + "," + Math.round(placedPos(focusedCell)[1]);
        return before + " -> " + after + " handled=" + handled + " cells=" + focusableCells().size();
    }

    // keyboard grid cursor (desktop): arrows walk the visible page's cells,
    // Enter activates, Tab cycles pages, I dismisses the window. true = the
    // key was the cursor's; anything else goes to the button cursor (Window)
    @Override
    protected boolean onKeyPressed(int code) {
        // arrows/WASD: the cell cursor when the page has cells, otherwise
        // the window's button cursor (Window)
        int[] move = KeyBindings.anyMovementDelta(code);
        if (move != null) {
            if (focusableCells().isEmpty()) {
                return super.onKeyPressed(code);
            }
            moveGridFocus(move[0], move[1]);
            return true;
        }
        switch (code) {
        case KeyEvent.KEYCODE_ENTER:
        case KeyEvent.KEYCODE_DPAD_CENTER:
            if (focusedCell != null) {
                focusedCell.activate();
                return true;
            }
            // no cell cursor: the button cursor's Enter (plain buttons and
            // image buttons - the spell book has no grid)
            return super.onKeyPressed(code);
        case KeyEvent.KEYCODE_B:
            if (focusedCell != null) {
                focusedCell.bindQuickslot();
            }
            return true;
        case KeyEvent.KEYCODE_PAGE_UP:
            scrollZones(-1);
            return true;
        case KeyEvent.KEYCODE_PAGE_DOWN:
            scrollZones(1);
            return true;
        case KeyEvent.KEYCODE_TAB:
            if (pages.size() > 1) {
                int dropped = selectedTab;
                selectTab((selectedTab + 1) % pages.size());
                if (selectedTab != dropped && focusedCell != null && !focusedCell.isVisible()) {
                    dropGridFocus();
                }
            }
            return true;
        case KeyEvent.KEYCODE_I:
            onBackPressed();
            return true;
        default:
            return super.onKeyPressed(code);
        }
    }

    // the visible, enabled cells of the active page in build order
    private List<GridCell> focusableCells() {
        List<GridCell> out = new ArrayList<>();
        for (ItemSlot slot : gridCells) {
            if (slot instanceof GridCell && slot.isVisible() && slot.isActive()) {
                out.add((GridCell) slot);
            }
        }
        return out;
    }

    private void dropGridFocus() {
        if (focusedCell != null) {
            focusedCell.setFocused(false);
            focusedCell = null;
        }
    }

    // step the cursor one position; the first press focuses the first cell -
    // movement is towards the nearest cell in the pressed direction, so
    // skipped empty cells never trap it. Cells of different grids carry
    // identical per-grid coordinates (every grid restarts at row 0/col 0),
    // so the rule compares PLACED positions inside the window (the same
    // chain-sum math as KeyNav's, but cells are not Buttons)
    private void moveGridFocus(int dcol, int drow) {
        List<GridCell> cells = focusableCells();
        if (cells.isEmpty()) {
            dropGridFocus();
            return;
        }
        if (focusedCell == null || !cells.contains(focusedCell)) {
            dropGridFocus();
            applyGridFocus(cells.get(0));
            return;
        }
        // the target must lie strictly in the pressed direction; the closest
        // on the cross axis wins, the closest on the move axis breaks a tie -
        // a column without a free cell is no dead end (same rule as KeyNav)
        GridCell best = null;
        float bestMain = Float.MAX_VALUE, bestSide = Float.MAX_VALUE;
        float[] fp = placedPos(focusedCell);
        for (GridCell c : cells) {
            if (c == focusedCell) {
                continue;
            }
            float[] p = placedPos(c);
            float along = drow != 0 ? p[1] - fp[1] : p[0] - fp[0];
            float across = drow != 0 ? p[0] - fp[0] : p[1] - fp[1];
            float dir = drow != 0 ? drow : dcol;
            if (along * dir <= 0) {
                continue;
            }
            float main = Math.abs(across);
            float side = Math.abs(along);
            if (main < bestMain || (main == bestMain && side < bestSide)) {
                bestMain = main;
                bestSide = side;
                best = c;
            }
        }
        if (best != null) {
            applyGridFocus(best);
        }
    }

    // a widget's placed position inside the window: the Component x/y are
    // layout fields whose sum IS the render position (a Component shadows
    // Visual's x/y - the noosa absolute-coords trap)
    private static float[] placedPos(Gizmo gizmo) {
        float px = 0, py = 0;
        for (Gizmo g = gizmo; g != null; g = g.getParent()) {
            if (g instanceof Component) {
                px += ((Component) g).getX();
                py += ((Component) g).getY();
            } else if (g instanceof Visual) {
                px += ((Visual) g).x;
                py += ((Visual) g).y;
            }
        }
        return new float[]{px, py};
    }

    private void applyGridFocus(GridCell cell) {
        dropGridFocus();
        focusedCell = cell;
        cell.setFocused(true);
        scrollIntoView(cell);
    }

    // the window body scrolls: a focused widget outside its scroll zone's
    // viewport would move invisibly - bring it back (same as a touch would
    // require the player to scroll first)
    private void scrollIntoView(Gizmo gizmo) {
        if (gizmo == null) {
            return;
        }
        for (ScrollPane pane : scrollPanes) {
            if (!pane.isVisible()) {
                continue;
            }
            Component content = pane.content();
            // the widget's top-left inside the pane's content
            float x = 0, y = 0;
            float w = 0, h = 0;
            Gizmo cur = gizmo;
            boolean inside = false;
            // a Component keeps its own x/y apart from Visual's fields
            while (cur != null) {
                // a BasicBox child already carries the box offset - the box's
                // own link is skipped (KeyNav.chainOffset)
                if (cur instanceof Component && !(cur instanceof BasicBox)) {
                    x += ((Component) cur).getX();
                    y += ((Component) cur).getY();
                    w = ((Component) cur).width();
                    h = ((Component) cur).height();
                } else if (cur instanceof Visual) {
                    x += ((Visual) cur).x;
                    y += ((Visual) cur).y;
                }
                Group parent = cur.getParent();
                if (parent == content) {
                    inside = true;
                    break;
                }
                cur = parent;
            }
            if (!inside) {
                continue;
            }
            PointF scroll = content.camera.scroll;
            float newY = scroll.y;
            if (y < scroll.y) {
                newY = y;
            } else if (y + h > scroll.y + pane.height()) {
                newY = y + h - pane.height();
            }
            newY = Math.max(0, newY);
            if (newY != scroll.y) {
                pane.scrollTo(scroll.x, newY);
            }
        }
    }

    // the button cursor's focus changes scroll too
    @Override
    protected KeyNav createKeyNav() {
        return new KeyNav(this, KeyNav.DIALOG_BUTTONS) {
            @Override
            protected void onFocused(Button button) {
                scrollIntoView(button);
            }
        };
    }

    // debug/tests (/debug/run_lua, headless): the 1-based grid index of the
    // cell under the keyboard cursor, 0 without one
    @LuaInterface
    public int debugFocusedCell() {
        return focusedCell != null ? focusedCell.cellIndex : 0;
    }

    // debug/tests: the focused cell's PLACED position "x,y" ("" without one) -
    // cellIndex alone cannot tell grids apart, every grid restarts at 1
    @LuaInterface
    public String debugFocusedCellPos() {
        if (focusedCell == null) {
            return "";
        }
        float[] p = placedPos(focusedCell);
        return String.format(java.util.Locale.US, "%.0f,%.0f", p[0], p[1]);
    }

    // debug/tests: every Button in the tree as "x,y visible/active/navigable"
    // (parent-relative coordinates, tree order)
    @LuaInterface
    public String debugNavButtons() {
        StringBuilder sb = new StringBuilder();
        debugNavButtons(this, sb);
        return sb.toString();
    }

    // debug/tests: the grid cells as "index:x,y visible/active" - x/y are the
    // PLACED positions inside the window (the chain sums the cursor moves on)
    @LuaInterface
    public String debugGridCells() {
        StringBuilder sb = new StringBuilder();
        for (GridCell c : focusableCells()) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            float[] p = placedPos(c);
            sb.append(c.cellIndex).append(':')
              .append(String.format(java.util.Locale.US, "%.0f,%.0f", p[0], p[1]))
              .append(' ').append(c.isVisible()).append('/').append(c.isActive());
        }
        return sb.toString();
    }

    private static void debugNavButtons(Group group, StringBuilder sb) {
        for (Gizmo gizmo : group.getMembersSnapshot()) {
            if (gizmo instanceof Button) {
                Button b = (Button) gizmo;
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(b.getX()).append(',').append(b.getY()).append(' ')
                        .append(b.isVisible()).append('/').append(b.isActive()).append('/').append(b.isKeyNavigable());
            }
            if (gizmo instanceof Group) {
                debugNavButtons((Group) gizmo, sb);
            }
        }
    }

    // debug/tests: the nav list as KeyNav sees it, screen order - "x,y wxh"
    // per line (the rects nearest() compares)
    @LuaInterface
    public String debugNavScreenRects() {
        KeyNav nav = createKeyNav();
        StringBuilder sb = new StringBuilder();
        for (Button b : debugNavList()) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            float[] r = nav.debugScreenRect(b);
            sb.append(String.format(java.util.Locale.US, "%.0f,%.0f %.0fx%.0f", r[0], r[1], r[2], r[3]));
        }
        return sb.toString();
    }

    private java.util.List<Button> debugNavList() {
        java.util.List<Button> out = new java.util.ArrayList<>();
        debugCollect(this, out);
        return out;
    }

    private static void debugCollect(Group group, java.util.List<Button> out) {
        for (Gizmo gizmo : group.getMembersSnapshot()) {
            if (gizmo instanceof Button) {
                Button button = (Button) gizmo;
                if (button.isVisible() && button.isActive() && button.isKeyNavigable()) {
                    out.add(button);
                }
            }
            if (gizmo instanceof Group) {
                debugCollect((Group) gizmo, out);
            }
        }
    }

    // debug/tests: the dialog button under the keyboard cursor as
    // "x,y wxh" (parent-relative), "" without one
    @LuaInterface
    public String debugKeyFocus() {
        Button f = keyFocused();
        if (f == null) {
            return "";
        }
        return Math.round(f.getX()) + "," + Math.round(f.getY()) + " "
                + Math.round(f.width()) + "x" + Math.round(f.height());
    }

    // debug/tests: per scroll zone "scrollY/zoneHeight/contentHeight"
    @LuaInterface
    public String debugScrollY() {
        StringBuilder sb = new StringBuilder();
        for (ScrollPane pane : scrollPanes) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(Math.round(pane.content().camera.scroll.y))
                    .append('/').append(Math.round(pane.height()))
                    .append('/').append(Math.round(pane.content().height()));
        }
        return sb.toString();
    }

    // PageUp/PageDown: page the flexible scroll zones (script texts, catalogs)
    private void scrollZones(int direction) {
        for (FlexZone fz : flexZones) {
            float page = Math.max(1, fz.zone.height());
            float curY = fz.zone.content().camera.scroll.y;
            float max = Math.max(0, fz.zone.content().height() - fz.zone.height());
            float newY = GameMath.gate(0, curY + direction * page, max);
            fz.zone.scrollTo(fz.zone.content().camera.scroll.x, newY);
        }
    }

    // debug: the label fit state of every button, '|' separated
    @LuaInterface
    public String debugButtonFits() {
        StringBuilder sb = new StringBuilder();
        for (SButton b : buttons) {
            if (sb.length() > 0) {
                sb.append('|');
            }
            sb.append(b.debugFit());
        }
        return sb.toString();
    }

    // debug/tests: the number of grid cells built (0 without a grid row)
    @LuaInterface
    public int debugCellCount() {
        return gridCells.size();
    }

    // debug/tests: per-grid-cell dump (kind, validity, icon frame, visible
    // child gizmos) - artifact forensics without pixel reading
    @LuaInterface
    public String debugCellDump() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < gridCells.size(); i++) {
            ItemSlot cell = gridCells.get(i);
            sb.append(i + 1).append(":");
            sb.append(cell instanceof GridCell ? ((GridCell) cell).dumpState() : "EMPTY ");
        }
        return sb.toString().trim();
    }

    // debug/tests: tap the 1-based image button (spell icons, cast buttons)
    @LuaInterface
    public void debugClickImageButton(int index) {
        if (index >= 1 && index <= imageButtons.size()) {
            imageButtons.get(index - 1).onClick();
        }
    }

    // the EquipableItem missile-equip confirm dims/re-lights the bag grid
    // (was WndBag.setItemsActive walking the ItemButton cells)
    @LuaInterface
    public void setItemsActive(boolean state) {
        for (ItemSlot cell : gridCells) {
            if (cell instanceof GridCell) {
                ((GridCell) cell).enable(state && ((GridCell) cell).cellEnabled());
            }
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

    /**
     * A tappable icon+label row (BuffIndicator-sized, the java BuffsTab row):
     * tap fires the row's own lua callback (registered per row in window.lua)
     * WITHOUT hiding the window - the info window stacks on top.
     */
    // a tappable horizontal row of item/mob sprites with optional "xN" count
    // texts (the alchemy recipe rows, was RecipeListItem): entry =
    // { item = <Item>, count = N, owned = true } or { mob = "Kind", count = N,
    // owned = false }; owned = false renders the sprite dimmed (0.5 bright).
    // spec.callback (an id from window.lua) fires on tap WITHOUT hiding the
    // window - the icontext pattern
    private class SpriteRow extends Component {
        private final HBox box;

        SpriteRow(LuaValue sprites) {
            box = new HBox(innerWidth);
            box.setGap(sprites.get("gap").optint(-2));
            box.setAlign(HBox.Align.Center);
            for (int i = 1; i <= sprites.length(); i++) {
                LuaValue entry = sprites.get(i);
                Image sprite = null;
                LuaValue itemVal = entry.get("item");
                if (itemVal.isuserdata() && itemVal.touserdata() instanceof Item) {
                    sprite = new ItemSprite((Item) itemVal.touserdata());
                } else {
                    String mobName = str(entry.get("mob"));
                    if (!mobName.isEmpty()) {
                        sprite = MobFactory.mobByName(mobName).newSprite().avatar();
                    }
                }
                if (sprite == null) {
                    continue;
                }
                sprite.brightness(entry.get("owned").optboolean(true) ? 1f : 0.5f);
                box.add(sprite);
                int count = entry.get("count").optint(1);
                if (count > 1) {
                    BitmapText countText = new BitmapText("x" + count, PixelScene.getFont1x());
                    countText.hardlight(0xFFFF00);
                    box.add(countText);
                }
            }
            add(box);

            box.layout();
            width = innerWidth;
            height = box.height();

            int callbackId = sprites.get("callback").optint(0);
            if (callbackId > 0) {
                add(new TouchArea(0, 0, width, height) {
                    @Override
                    protected void onClick(Touchscreen.Touch touch) {
                        GameLoop.callWindowCallbackPersistent(callbackId, 0);
                    }
                });
            }
        }

        @Override
        public void layout() {
            super.layout();
            box.setMaxWidth(width);
            // noosa has no nested transforms: the row's children live in
            // absolute world coords, based at THIS row's x/y (the java
            // RecipeListItem precedent)
            box.setPos(x, y);
            box.layout();
        }
    }

    /**
     * An item grid (the WndBag bag grid shape): fixed-size item slots wrapped
     * into `cols` columns, one tap callback for the whole grid. Cells:
     * { item = <Item>, enabled = true, indicator = "⚔", indicatorColor = N },
     * { placeholder = "RIGHT_HAND"|"BODY"|"LEFT_HAND"|"ARTIFACT"|"HELMET"|"LOCKED" }
     * (a disabled slot icon), { empty = true } (a blank disabled slot).
     * The tap fires `onCell` (a callback id from window.lua) with the 1-based
     * cell index and does NOT hide the window - the bag stays open, lua opens
     * the item popup on top (the WndPetBag behavior).
     * Shared by the pet bag today and the WndBag keystone slice next; the java
     * ItemButton dies with that slice.
     */
    private class ItemGrid extends Component {
        // WndBag constants
        static final int SLOT_SIZE  = 28;
        static final int SLOT_MARGIN = 1;
        // ItemButton background tints
        static final int NORMAL   = 0xFF4A4D44;
        static final int EQUIPPED = 0xFF63665B;

        ItemGrid(LuaValue grid) {
            int cols = grid.get("cols").optint(RemixedDungeon.landscape() ? 6 : 4);
            int callbackId = grid.get("callback").optint(0);
            int longCallbackId = grid.get("longCallback").optint(0);
            boolean alchemy = grid.get("alchemy").optboolean(false);
            LuaValue cells = grid.get("cells");
            int count = cells.istable() ? cells.length() : 0;

            int col = 0, row = 0;
            for (int i = 1; i <= count; i++) {
                LuaValue spec = cells.get(i);
                ItemSlot cell;
                if (spec.get("item").isuserdata() || spec.get("icon").isuserdata()
                        || !str(spec.get("placeholder")).isEmpty()) {
                    cell = new GridCell(spec, alchemy, callbackId, longCallbackId, i, col, row);
                } else {
                    // { empty = true } / { blank = true }: a plain dark cell
                    // with nothing living in it (the java bag leaves empty
                    // positions widgetless - any ItemSlot machinery here
                    // finds a way to draw the "?" placeholder)
                    cell = new EmptyCell(spec);
                }
                float dx = col * (SLOT_SIZE + SLOT_MARGIN);
                float dy = row * (SLOT_SIZE + SLOT_MARGIN);
                cell.setPos(dx, dy);
                add(cell);
                gridChilds.add(cell);
                cellOffsets.add(new float[]{dx, dy});
                if (++col >= cols) {
                    col = 0;
                    row++;
                }
            }

            // optional row reservation (the java bag reserves all backpack rows
            // even when empty); height follows the WndBag grid convention:
            // no trailing margin after the last row
            int rows = Math.max(row + (col > 0 ? 1 : 0), grid.get("rows").optint(0));
            width = innerWidth;
            height = rows > 0 ? rows * SLOT_SIZE + (rows - 1) * SLOT_MARGIN : 0;
        }

        // the cells at their grid-relative offsets. layout() re-translates
        // them by the box position: Component.x/y are layout fields, not
        // render coords (the noosa absolute-coords trap) - without this every
        // grid of a multi-grid window paints at the content origin
        private final List<ItemSlot> gridChilds = new ArrayList<>();
        private final List<float[]> cellOffsets = new ArrayList<>();

        @Override
        public void layout() {
            for (int i = 0; i < gridChilds.size(); i++) {
                float[] off = cellOffsets.get(i);
                gridChilds.get(i).setPos(x + off[0], y + off[1]);
            }
        }
    }

    // the alchemy "*" corner marker: a named class so the layout audit can
    // exempt it from the sibling-overlap check - it rides the cell's corner
    // over the icon's transparent padding BY DESIGN (shipped 12-10 alchemy
    // round, vision QA clean)
    private static class CornerBadge extends BitmapText {
        CornerBadge() {
            super(PixelScene.getFont1x());
        }
    }

    // one grid cell: the ItemButton visuals (bg tint, status texts, alchemy
    // badge) minus the WndBag coupling - tap routes to the grid's lua callback
    private class GridCell extends ItemSlot {
        // brighter than NORMAL/EQUIPPED - the keyboard cursor highlight
        static final int FOCUSED = 0xFF8A9E7E;

        private final Item item;
        // a raw catalog icon (library catalogue: ItemSprite / mob avatar from
        // Library.infoHeader) - cells that carry it tap and focus like item
        // cells, the ItemSlot ItemSprite stays hidden
        private final Image catalogIcon;
        private final int callbackId;
        private final int longCallbackId;
        private final int cellIndex;
        private final boolean specEnabled;
        // grid coordinates for the keyboard cursor (row/col aware movement)
        private final int gridCol;
        private final int gridRow;
        private int bgTint = ItemGrid.NORMAL;
        private ColorBlock bg;
        private BitmapText alchemyIndicator;

        GridCell(LuaValue cell, boolean alchemy, int callbackId, int longCallbackId, int cellIndex,
                 int gridCol, int gridRow) {
            super();
            this.callbackId = callbackId;
            this.longCallbackId = longCallbackId;
            this.cellIndex = cellIndex;
            this.gridCol = gridCol;
            this.gridRow = gridRow;
            this.item = cellItem(cell);
            this.catalogIcon = cellIcon(cell);
            this.specEnabled = cell.get("enabled").optboolean(true);

            // { viewer = <Char> }: the strength-requirement tint reads against
            // this Char instead of the item's owner - the shop buy lists show
            // the SELLER's items but must tint against the buying hero (bd bug1)
            LuaValue viewerVal = cell.get("viewer");
            if (viewerVal.isuserdata() && viewerVal.touserdata() instanceof Char) {
                setViewer((Char) viewerVal.touserdata());
            }

            // ItemSlot.item is @NotNull - icon-only cells (library catalogue)
            // skip it and get their art from catalogIcon in layout
            if (this.item != null) {
                item(this.item);
            }

            String indicator = str(cell.get("indicator"));
            if (this.item != null && this.item.valid() && !indicator.isEmpty()) {
                indicate(indicator, cell.get("indicatorColor").optint(0x44FF44));
            }

            if (this.item != null && this.item.valid()) {
                placeContents(this.specEnabled, alchemy);
            } else {
                enable(false);
            }

            if (this.catalogIcon != null) {
                enable(true);
                icon.setVisible(false);
                // no item -> placeContents never ran, the alchemy badge would
                // paint its default "*" on every catalog cell
                alchemyIndicator.setVisible(false);
                add(this.catalogIcon);
            }

            width = height = ItemGrid.SLOT_SIZE;
            gridCells.add(this);
        }

        // the ItemButton z-order: bg + alchemy badge join BEFORE super's
        // icon/emitter/texts - a bg added after super() would cover the art
        // (bd 5lkm: grid cells rendered as flat tinted rectangles)
        @Override
        protected void createChildren() {
            bg = new ColorBlock(ItemGrid.SLOT_SIZE, ItemGrid.SLOT_SIZE, ItemGrid.NORMAL);
            add(bg);

            alchemyIndicator = new CornerBadge();
            alchemyIndicator.text("*");
            alchemyIndicator.hardlight(0xFFFF00);
            add(alchemyIndicator);

            super.createChildren();
        }

        private Item cellItem(LuaValue val) {
            String placeholder = str(val.get("placeholder"));
            if (!placeholder.isEmpty()) {
                return new ItemPlaceholder(placeholderImage(placeholder));
            }
            // { empty = true } / { blank = true } stay null - those become
            // EmptyCells (a plain dark cell, see below)
            LuaValue itemVal = val.get("item");
            if (itemVal.isuserdata() && itemVal.touserdata() instanceof Item) {
                return (Item) itemVal.touserdata();
            }
            return null;
        }

        private Image cellIcon(LuaValue val) {
            LuaValue iconVal = val.get("icon");
            if (iconVal.isuserdata() && iconVal.touserdata() instanceof Image) {
                return (Image) iconVal.touserdata();
            }
            return null;
        }

        private boolean contentPresent() {
            return (item != null && item.valid()) || catalogIcon != null;
        }

        private int placeholderImage(String name) {
            switch (name) {
                case "RIGHT_HAND": return ItemPlaceholder.RIGHT_HAND;
                case "BODY":       return ItemPlaceholder.BODY;
                case "LEFT_HAND":  return ItemPlaceholder.LEFT_HAND;
                case "ARTIFACT":   return ItemPlaceholder.ARTIFACT;
                case "HELMET":     return ItemPlaceholder.HELMET;
                default:           return ItemPlaceholder.LOCKED;
            }
        }

        // the ItemButton.placeItem visuals for a valid item: bg tint, alchemy
        // badge, dimming (placeholders and action-marked items stay disabled)
        private void placeContents(boolean enabled, boolean alchemy) {
            Char ownerChar = item.getOwner();
            bgTint = item.isEquipped(ownerChar) ? ItemGrid.EQUIPPED : ItemGrid.NORMAL;
            bg.texture(TextureCache.createSolid(bgTint));
            ItemUtils.tintBackground(item, bg);

            if (alchemyIndicator != null) {
                alchemyIndicator.setVisible(alchemy && AlchemyBridge.itemCanBrew(ownerChar, item.getEntityKind()));
            }

            if (item.selectedForAction() || item instanceof ItemPlaceholder || !enabled) {
                enable(false);
            }
        }

        @Override
        protected void onClick() {
            // the bag stays open across taps (item popups, shop dialogs stack
            // on top) - the cell callback must survive its own fires
            if (callbackId > 0 && contentPresent()) {
                GameLoop.callWindowCallbackPersistent(callbackId, cellIndex);
            }
        }

        // the bag long-press: quickslot binding when no listener is attached
        // (the java ItemButton.onLongClick); the lua callback decides
        @Override
        protected boolean onLongClick() {
            if (longCallbackId > 0 && contentPresent()) {
                GameLoop.callWindowCallbackPersistent(longCallbackId, cellIndex);
                return true;
            }
            return false;
        }

        // ItemButton's beta.13 guard: empty-slot cells disabled by ItemSlot
        // .item() must stay so - re-activating them re-fills the bag with "?"
        @Override
        public boolean setActive(boolean value) {
            if (item == null) {
                return super.setActive(value);
            }
            return super.setActive(value && item.valid());
        }

        boolean cellEnabled() {
            return specEnabled;
        }

        // debug/tests: kind, validity, icon frame + per-child gizmo state
        String dumpState() {
            StringBuilder sb = new StringBuilder("[");
            if (item != null) {
                sb.append(item.getEntityKind());
                sb.append(item.valid() ? "" : " INVALID");
            } else {
                sb.append("nil");
            }
            sb.append(" icon=").append(icon.getVisible()).append(" f=");
            RectF fr = icon.frame();
            // %.3f: items.png frame cells step by 0.0625 uv - a %.0f dump
            // rounds frame 20 (0.25,0.0625) to "0,0" and reads as SMTH
            sb.append(String.format(java.util.Locale.US, "%.3f,%.3f", fr.left, fr.top));
            sb.append(" ch:");
            for (Gizmo g : members) {
                sb.append(g.getClass().getSimpleName());
                sb.append(g.getVisible() ? "" : "(h)");
                sb.append(",");
            }
            sb.append("]");
            return sb.toString();
        }

        void debugTap() {
            onClick();
        }

        // keyboard cursor activation - the same path a tap takes
        public void activate() {
            onClick();
        }

        // B on a focused cell: the long-press path (quickslot binding)
        public void bindQuickslot() {
            onLongClick();
        }

        // keyboard cursor highlight (Button focus look): swap the bg
        // texture, restore the item's own tint (rarity glow etc.) on unfocus
        @Override
        public boolean isKeyNavigable() {
            return false;
        }

        @Override
        protected void lookDown() {
            bg.texture(TextureCache.createSolid(FOCUSED));
        }

        @Override
        protected void lookUp() {
            bg.texture(TextureCache.createSolid(bgTint));
            // icon-only catalog cells have no item to restore the tint from
            if (item != null) {
                ItemUtils.tintBackground(item, bg);
            }
        }

        // the ItemButton touch feedback
        @Override
        protected void onTouchDown() {
            bg.brightness(1.5f);
            Sample.INSTANCE.play(Assets.SND_CLICK, 0.7f, 0.7f, 1.2f);
        }

        @Override
        protected void onTouchUp() {
            bg.brightness(1.0f);
        }

        @Override
        public void layout() {
            bg.setX(x);
            bg.setY(y);
            if (alchemyIndicator != null) {
                alchemyIndicator.x = x + 1;
                alchemyIndicator.y = y + height - alchemyIndicator.height() - 1;
            }
            // the catalog icon takes the same centre slot ItemSlot.layout
            // gives its ItemSprite (scale-aware, mob avatars are 16px too)
            if (catalogIcon != null) {
                catalogIcon.setX(x + (width - catalogIcon.width * catalogIcon.scale.x) / 2);
                catalogIcon.setY(y + (height - catalogIcon.height * catalogIcon.scale.y) / 2);
            }
            super.layout();
        }
    }

    // an itemless grid position ({ empty = true } / { blank = true }): a plain
    // dark cell like the java bag's empty slots - no icon, no texts, nothing
    // alive that could draw a "?" placeholder (ItemSprite.update() force-shows
    // heap-less sprites every frame, so the ItemSlot machinery is never given
    // a chance). Entirely inert.
    private class EmptyCell extends ItemSlot {
        private final ColorBlock bg;
        private final boolean blank;

        EmptyCell(LuaValue cell) {
            super();
            blank = cell.get("blank").optboolean(false);

            bg = new ColorBlock(ItemGrid.SLOT_SIZE, ItemGrid.SLOT_SIZE, ItemGrid.NORMAL);
            add(bg);

            // everything ItemSlot.createChildren built dies at birth (the
            // quantity texts carry no string, so they draw nothing anyway)
            icon.killAndErase();
            emitter.killAndErase();

            if (blank) {
                bg.setVisible(false);
            }
            enable(false);

            width = height = ItemGrid.SLOT_SIZE;
            gridCells.add(this);
        }

        @Override
        public void layout() {
            super.layout();
            bg.setX(x);
            bg.setY(y);
        }
    }

    // a tappable bare icon with the SpellButton look: dark bg block, the icon
    // inset 3px, optional cooldown shading (a translucent block growing from
    // the top as the spell recharges). { imageButton = { icon = <Image>,
    // cooldown = 0..1 (the charged FRACTION), onClick = fn } } - the tap fires
    // its own callback WITHOUT hiding the window.
    private class ImageButton extends Button {
        private final ColorBlock bg;
        private final Image icon;
        private final ColorBlock cooldownMeter;
        private final int callbackId;

        ImageButton(LuaValue spec) {
            LuaValue iconSpec = spec.get("icon");
            if (iconSpec.isuserdata()) {
                icon = (Image) iconSpec.touserdata();
            } else {
                icon = new Image();
            }
            float w = icon.width() * icon.scale.x + 6;
            float h = icon.height() * icon.scale.y + 6;

            bg = new ColorBlock(w, h, 0xFF4A4D44);
            add(bg);
            add(icon);
            cooldownMeter = new ColorBlock(w, h, 0x7f000000);
            add(cooldownMeter);

            width = w;
            height = h;
            callbackId = spec.get("callback").optint(0);
            LuaValue cd = spec.get("cooldown");
            if (cd.isnumber()) {
                setCooldown((float) cd.todouble());
            }
            imageButtons.add(this);
        }

        @Override
        public void layout() {
            super.layout();
            bg.setX(x);
            bg.setY(y);
            bg.size(width, height);
            cooldownMeter.setX(x);
            cooldownMeter.setY(y);
            cooldownMeter.size(width, height);
            icon.setX(x + 3);
            icon.setY(y + 3);
        }

        // cooldown: the charged fraction (1 = ready); the shading height
        // follows the recharging remainder like the java SpellButton meter
        void setCooldown(float charged) {
            cooldownMeter.size(width, height * (1 - Math.max(0f, Math.min(1f, charged))));
        }

        @Override
        protected void onClick() {
            if (callbackId > 0) {
                GameLoop.callWindowCallbackPersistent(callbackId, 0);
            }
        }
    }

    private class IconTextRow extends Component {
        private final float GAP = 2;
        private final Image icon;
        private final boolean iconRight;
        private final Text label;
        private final Text rightLabel;

        IconTextRow(LuaValue spec, Image icon, String text, int callbackId) {
            this.icon = icon;
            this.iconRight = spec.get("iconSide").tojstring().equals("right");
            LuaValue rightSpec = spec.get("textRight");
            this.rightLabel = rightSpec.isnil() ? null : PixelScene.createText(GuiProperties.regularFontSize());
            float iconW = 0;
            if (icon != null) {
                iconW = icon.width();
                add(icon);
            }
            // the java twins wrapped long icontext lines at the window width
            // (WndSelectLanguage link row) - keep that, a single-line label
            // overflows the row in el/ru and friends
            label = PixelScene.createMultiline(GuiProperties.regularFontSize());
            label.maxWidth((int) Math.max(innerWidth - (icon != null && !iconRight ? iconW + GAP * 2 : GAP * 2) - GAP, 1));
            label.text(text);
            setTextColor(0xFFFFFF);
            if (rightLabel != null) {
                rightLabel.text(str(rightSpec));
                add(rightLabel);
            }
            add(label);

            width = innerWidth;
            height = GAP + Math.max(16, label.height() + GAP * 2);

            add(new TouchArea(label) {
                @Override
                protected void onClick(Touchscreen.Touch touch) {
                    GameLoop.callWindowCallbackPersistent(callbackId, 0);
                }
            });
            if (icon != null) {
                add(new TouchArea(icon) {
                    @Override
                    protected void onClick(Touchscreen.Touch touch) {
                        GameLoop.callWindowCallbackPersistent(callbackId, 0);
                    }
                });
            }
            if (rightLabel != null) {
                add(new TouchArea(rightLabel) {
                    @Override
                    protected void onClick(Touchscreen.Touch touch) {
                        GameLoop.callWindowCallbackPersistent(callbackId, 0);
                    }
                });
            }
        }

        void setTextColor(int color) {
            label.hardlight(color);
        }

        @Override
        public void layout() {
            super.layout();
            // noosa has no nested transforms: the row's children live in
            // absolute coords, so every placement must start from the row's
            // own origin (this was lost in the r6a migration - all icontext
            // rows of a window rendered stacked at the first row's spot)
            float textX = GAP * 2;
            if (icon != null && !iconRight) {
                icon.setX(x + GAP - 1);
                icon.setY(y);
                textX = icon.width() + GAP * 2;
            }
            label.setX(x + textX);
            if (height > 16) {
                // the wrapped label grew the row - center it
                label.setY(y + (int) (height - label.height()) / 2);
            } else {
                label.setY(y + (int) (16 - label.baseLine()) / 2);
            }
            if (icon != null && iconRight) {
                icon.setX(x + width - icon.width() - 1);
                icon.setY(y + (int) (16 - icon.height()) / 2);
            }
            if (rightLabel != null) {
                float rx = icon != null ? icon.getX() - 1 - rightLabel.width()
                        : x + width - rightLabel.width() - GAP;
                rightLabel.setX(Math.max(label.getX() + label.width() + GAP, rx));
                rightLabel.setY(y + (int) (16 - rightLabel.baseLine()) / 2);
            }
        }
    }

    private class SButton extends RedButton {
        private final Runnable action;
        private boolean sticky;

        SButton(String label, Runnable action) {
            super(label);
            this.action = action;
        }

        void setSticky(boolean value) {
            sticky = value;
        }

        @Override
        protected void onClick() {
            click();
        }

        void click() {
            if (!sticky) {
                hide();
            }
            action.run();
        }

        String labelText() {
            return text.text();
        }
    }

    // a bare tappable icon (the java SimpleButton - the slot picker's
    // delete/sync buttons); fires its own callback WITHOUT hiding
    private class SSimpleButton extends SimpleButton {
        private final int callbackId;

        SSimpleButton(Image img, int callbackId) {
            super(img);
            this.callbackId = callbackId;
        }

        @Override
        protected void onClick() {
            if (callbackId > 0) {
                GameLoop.callWindowCallbackPersistent(callbackId, 0);
            }
        }
    }

    // ==== settings widgets (windows r2 s6, the WndMenuCommon family) ====
    // The handlers fire REPEATEDLY through GameLoop.callWindowCallbackRet -
    // the callback stays registered, and a returned string applies as the
    // widget label (the java moveTimeout/orientation re-label pattern).

    // { checkbox = { label = "...", checked = true, onClick = fn } }: the java
    // MenuCheckBox - CHECKED/UNCHECKED icon at the row's right edge, tap
    // toggles WITHOUT hiding; the handler receives the new state
    private class SCheckBox extends CheckBox {
        private final int callbackId;

        SCheckBox(LuaValue spec) {
            super(str(spec.get("label")), spec.get("checked").optboolean(false));
            this.callbackId = spec.get("onClick").optint(0);
            setSize(innerWidth, BUTTON_HEIGHT);
            enable(spec.get("enabled").optboolean(true));
        }

        @Override
        protected void onClick() {
            super.onClick();
            if (callbackId > 0) {
                GameLoop.callWindowCallbackRet(callbackId, checked());
            }
        }
    }

    // { selector = { label = "...", onPlus = fn, onMinus = fn,
    //                onDefault = fn } }: the java Selector - minus icon,
    // label button, plus icon in a row; a handler returning a string
    // re-labels the middle button (the s.setText(...) pattern)
    private class SSelector extends Selector {
        SSelector(LuaValue spec) {
            super(innerWidth, BUTTON_HEIGHT, str(spec.get("label")), new Selector.PlusMinusDefault() {
                @Override
                public void onPlus(Selector s) {
                    selectorApplyLabel(s, spec.get("onPlus").optint(0));
                }

                @Override
                public void onMinus(Selector s) {
                    selectorApplyLabel(s, spec.get("onMinus").optint(0));
                }

                @Override
                public void onDefault(Selector s) {
                    selectorApplyLabel(s, spec.get("onDefault").optint(0));
                }
            });
        }

        // static: the anonymous PlusMinusDefault is built during the super-ctor,
        // before SSelector.this exists; the label goes back through the
        // Selector argument the java callback interface already provides
    }

    // a selector handler may return a string - the new label for the middle
    // button (the java s.setText(moveTimeoutText()) pattern)
    private static void selectorApplyLabel(Selector selector, int callbackId) {
        if (callbackId <= 0) {
            return;
        }
        LuaValue ret = GameLoop.callWindowCallbackRet(callbackId, 0);
        if (ret.isstring()) {
            selector.setText(ret.tojstring());
        }
    }

    // { slider = { label = "...", min = 0, max = 10, value = N,
    //              minLabel = "0", maxLabel = "1", onChange = fn } }: the java
    // Slider (fps/sfx/music rows); the handler receives the new value
    private class SSlider extends Slider {
        SSlider(LuaValue spec) {
            super(str(spec.get("label")),
                    str(spec.get("minLabel")),
                    str(spec.get("maxLabel")),
                    spec.get("min").optint(0),
                    spec.get("max").optint(10));
            setSelectedValue(spec.get("value").optint(0));
            setSize(innerWidth, BUTTON_HEIGHT);
            this.callbackId = spec.get("onChange").optint(0);
        }

        private final int callbackId;

        @Override
        protected void onChange() {
            if (callbackId > 0) {
                GameLoop.callWindowCallbackRet(callbackId, getSelectedValue());
            }
        }
    }

    /**
     * A tab of the strip below the content: the WndTabbed/LabeledTab look -
     * TAB_SELECTED/TAB_UNSELECTED ninepatch, centered title label (title font),
     * dimmed and raised by 2px when not selected. Click switches the pages.
     */
    private class STab extends Button {
        private final int index;
        private boolean selected;
        private NinePatch bg;
        private Text label;
        private final Image icon;

        STab(int index, String title, float w, float h, Image tabIcon) {
            this.index = index;
            bg = Chrome.get(Chrome.Type.TAB_UNSELECTED);
            add(bg);
            icon = tabIcon;
            if (icon == null) {
                label = PixelScene.createText(GuiProperties.titleFontSize());
                label.text(title);
                // the label must join the scene graph: without add() every
                // labeled tab rendered as empty chrome (the s4 icon branch
                // refactor dropped it - the bag tabs masked it with icons,
                // charWnd/journal/save-slot tabs went label-less, bd r2hp)
                add(label);
            } else {
                label = null;
                add(icon);
            }
            setSize(w, h);
        }

        void setSelected(boolean value) {
            selected = value;
            remove(bg);
            bg = Chrome.get(value ? Chrome.Type.TAB_SELECTED : Chrome.Type.TAB_UNSELECTED);
            add(bg);
            sendToBack(bg);
            // LabeledTab.select
            if (label != null) {
                label.am = value ? 1.0f : 0.6f;
            }
            layout();
        }

        @Override
        public void layout() {
            super.layout();
            bg.setX(x);
            bg.setY(y);
            bg.size(width, height);
            if (label == null) {
                // ImageTab.layout: the sprite centered in the tab
                icon.setX(PixelScene.align(x + (width - icon.width()) / 2));
                icon.setY(PixelScene.align(y + (height - icon.height()) / 2) - (selected ? 0 : 1));
                return;
            }
            // LabeledTab.layout
            label.setX(PixelScene.align(x + (width - label.width()) / 2));
            label.setY(PixelScene.align(y + (height - label.baseLine()) / 2) - 1);
            if (!selected) {
                label.setY(label.getY() - 2);
            }
        }

        @Override
        protected void onClick() {
            Sample.INSTANCE.play(Assets.SND_CLICK, 0.7f, 0.7f, 1.2f);
            selectTab(index);
        }
    }
}
