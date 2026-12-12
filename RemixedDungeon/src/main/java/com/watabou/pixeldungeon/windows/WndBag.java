
package com.watabou.pixeldungeon.windows;

import android.view.KeyEvent;
import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.game.KeyBindings;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.utils.ItemsList;
import com.nyrds.pixeldungeon.windows.WndHelper;
import com.nyrds.platform.game.RemixedDungeon;
import com.nyrds.platform.input.Keys;
import com.nyrds.util.GuiProperties;
import com.watabou.noosa.Gizmo;
import com.watabou.noosa.Text;
import com.watabou.noosa.ui.Component;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.hero.Belongings;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.items.Gold;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.items.bags.Bag;
import com.watabou.pixeldungeon.items.bags.Keyring;
import com.watabou.pixeldungeon.items.bags.PotionBelt;
import com.watabou.pixeldungeon.items.bags.Quiver;
import com.watabou.pixeldungeon.items.bags.ScrollHolder;
import com.watabou.pixeldungeon.items.bags.SeedPouch;
import com.watabou.pixeldungeon.items.bags.WandHolster;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.ui.ScrollPane;
import com.watabou.pixeldungeon.ui.Window;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.pixeldungeon.windows.elements.Tab;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;

@LuaInterface
public class WndBag extends WndTabbed {

	private final int panelWidth;
	private final Text txtTitle;
	private Text txtSubTitle;

	// item grid lives in here; scrolls when the slot rows exceed the screen
	private ScrollPane gridScroll;

	public enum Mode { //Can't move it out of class because it used by Remixed RPG directly
		NONE,
		ALL,
		UNIDENTIFED,
		UPGRADEABLE,
		QUICKSLOT,
		FOR_SALE,
		WEAPON,
		ARMOR,
		WAND,
		SEED,
		INSCRIBABLE,
		MOISTABLE,
		FUSEABLE,
		UPGRADABLE_WEAPON,
		FOR_BUY,
		ARROWS,
		CARCASS,
		ENTITY_NAMES
	}

	private static final int COLS_P	= 4;
	private static final int COLS_L	= 6;

	protected static final int SLOT_SIZE	= 28;
	protected static final int SLOT_MARGIN	= 1;
	
	private static final int TAB_WIDTH_P	= 18;
	private static final int TAB_WIDTH_L	= 26;
		
	@Getter
    private Listener listener;
	@Getter
    private final Mode mode;
	private final String title;
	private final String[] entityNames;

	public String[] getEntityNames() {
	    return entityNames;
	}

	public void setListener(Listener listener) {
	    this.listener = listener;
	}

	protected int count;
	protected int col;
	protected int row;
	
	protected final int nCols;
	protected final int nRows;

	// keyboard grid cursor (desktop): the focused button; null until an arrow
	// key is pressed, dropped when refresh rebuilds the grid
	private ItemButton focusedBtn;
	
	protected float titleBottom;

	private static Mode lastMode;
	private static Bag lastBag;

	@Getter
    private static WndBag instance;

    // Track hero's bag window separately for UI refresh when pet inventory changes
    private static WndBag heroBagInstance;

    public static WndBag getHeroBagInstance() {
        return heroBagInstance;
    }

    // Subclasses can override to disable title hardlight coloring
    protected boolean useTitleHardlight() {
        return true;
    }

    protected final Belongings stuff;

    public WndBag(Belongings stuff, @NotNull Bag bag, Listener listener, Mode mode, String title) {
        this(stuff, bag, listener, mode, title, null);
    }

    public WndBag(Belongings stuff, @NotNull Bag bag, Listener listener, Mode mode, String title, String[] entityNames) {

        super();

        stuff.getOwner().interrupt();

        nCols = RemixedDungeon.landscape() ? COLS_L : COLS_P;
        nRows = (Belongings.BACKPACK_SIZE + 4 + 1) / nCols + ((Belongings.BACKPACK_SIZE + 4 + 1) % nCols > 0 ? 1 : 0);

        this.listener = listener;
        this.mode = mode;
        this.title = title;
        this.entityNames = entityNames;
        this.stuff = stuff;

        lastMode = mode;

        if(bag==null) {
            bag = stuff.backpack;
        }

        lastBag = bag;

        panelWidth = WndHelper.getLimitedWidth(SLOT_SIZE * nCols + SLOT_MARGIN * (nCols - 1));

        txtTitle = PixelScene.createMultiline( title != null ? title : Utils.capitalize( bag.name() ), GuiProperties.titleFontSize());
        txtTitle.maxWidth(panelWidth);
        if (useTitleHardlight()) {
            txtTitle.hardlight( TITLE_COLOR );
        }
        txtTitle.setX(PixelScene.align((panelWidth - txtTitle.width()) / 2));
        if(txtTitle.getX() <0) {
            txtTitle.setX(0);
        }
        txtTitle.setY(0);
        add( txtTitle );

        gridScroll = new ScrollPane(new Component());
        add( gridScroll );

        placeItems( bag );

        resize(
                panelWidth,
                (int) (titleBottom + SLOT_MARGIN + gridViewportHeight()) );
        applyGridViewport();

		if(stuff.getOwner() instanceof Hero) {
			Bag[] bags = {
					stuff.backpack,
					stuff.getItem( PotionBelt.class ),
					stuff.getItem( SeedPouch.class ),
					stuff.getItem( ScrollHolder.class ),
					stuff.getItem( WandHolster.class ),
					stuff.getItem( Keyring.class ),
					stuff.getItem( Quiver.class ) };

			for (Bag b : bags) {
				if (b != null) {
					BagTab tab = new BagTab(this, b);
					if (RemixedDungeon.landscape()) {
						tab.setSize(TAB_WIDTH_L, tabHeight());
					} else {
						tab.setSize(TAB_WIDTH_P, tabHeight());
					}

					add(tab);
					if(b==bag){
						select(tab);
					}
				}
			}
		}

		if(instance!=null) {
			instance.hide();
		}

		instance = this;

		// Track hero's bag window for UI refresh from pet inventory
		if (stuff.getOwner() instanceof Hero) {
			heroBagInstance = this;
		}
	}

	public static WndBag lastBag(@NotNull Char owner, Listener listener, Mode mode, String title ) {
		return lastBag(owner, listener, mode, title, null);
	}

	public static WndBag lastBag(@NotNull Char owner, Listener listener, Mode mode, String title, String[] entityNames) {

		Belongings belongings = owner.getBelongings();

		if (mode == lastMode && lastBag != null &&
			belongings.backpack.contains( lastBag )) {

			return new WndBag(belongings, lastBag, listener, mode, title, entityNames);

		} else {
			switch (mode) {
				case WAND:
					return new WndBag(belongings, belongings.getItem(WandHolster.class), listener, mode, title, entityNames);

				case SEED:
					return new WndBag(belongings, belongings.getItem(SeedPouch.class), listener, mode, title, entityNames);

				case ARROWS:
					return new WndBag(belongings, belongings.getItem(Quiver.class), listener, mode, title, entityNames);

				default:
					return new WndBag(belongings, belongings.backpack, listener, mode, title, entityNames);
			}
		}
	}

	public void updateItems() {
		// caveman: window hidden/destroyed (pet chooser hides hero bag) - rebuilding
		// items here would orphan new ItemButtons with live TouchAreas -> ghost clicks
		if (getParent() == null) {
			return;
		}
		clearItems();
		placeItems(lastBag);
		applyGridViewport();

		Window activeDialog = getActiveDialog();
		if(activeDialog != null) {
			bringToFront(activeDialog);
		}
	}

	// height the grid viewport may occupy, given the screen budget and the title
	private int gridViewportHeight() {
		int gridContentH = SLOT_SIZE * nRows + SLOT_MARGIN * (nRows - 1);
		int availH = WndHelper.getAlmostFullscreenHeight() - (int) titleBottom - SLOT_MARGIN;
		return Math.min(gridContentH, Math.max(availH, SLOT_SIZE));
	}

	// sizes the grid viewport to the screen and the scroll content to the full grid.
	// must run after the window resize - the content camera is derived from the
	// window camera, which resize() finally positions
	private void applyGridViewport() {
		int viewH = gridViewportHeight();
		gridScroll.setRect(0, titleBottom + SLOT_MARGIN, panelWidth, viewH);
		gridScroll.content().setSize(panelWidth, SLOT_SIZE * nRows + SLOT_MARGIN * (nRows - 1));
		gridScroll.scrollTo(0, 0);
	}

	// grid slots live in the scroll content, not among the window children
	protected Component gridContent() {
		return gridScroll.content();
	}

	protected void placeEquipped(Item item, Belongings.Slot slot, int image) {
		if(item != ItemsList.DUMMY) {
			placeItem(item);
			return;
		}

		if(stuff.slotBlocked(slot)) {
			placeItem(new ItemPlaceholder(ItemPlaceholder.LOCKED));
			return;
		}

		placeItem(new ItemPlaceholder(image));
	}

	/** Places equipped items for characters that have equipment slots */
	public void placeEquippedForOwner() {
		// Only show equipped items for characters that have those slots available
		if (!stuff.hasSlot(Belongings.Slot.WEAPON)) {
			return;
		}
		
		placeEquipped(stuff.getItemFromSlot(Belongings.Slot.WEAPON),   Belongings.Slot.WEAPON,    ItemPlaceholder.RIGHT_HAND);
		placeEquipped(stuff.getItemFromSlot(Belongings.Slot.ARMOR),    Belongings.Slot.ARMOR,     ItemPlaceholder.BODY);
		placeEquipped(stuff.getItemFromSlot(Belongings.Slot.LEFT_HAND), Belongings.Slot.LEFT_HAND, ItemPlaceholder.LEFT_HAND);
		placeEquipped(stuff.getItemFromSlot(Belongings.Slot.ARTIFACT),    Belongings.Slot.ARTIFACT,  ItemPlaceholder.ARTIFACT);
		placeEquipped(stuff.getItemFromSlot(Belongings.Slot.LEFT_ARTIFACT),    Belongings.Slot.LEFT_ARTIFACT,  ItemPlaceholder.ARTIFACT);
	}

	public void setItemsActive(boolean state) {
		Component grid = gridContent();
		for(int i = 0; i < grid.getLength(); i++) {
			Gizmo child = grid.getMember(i);
			if(child instanceof ItemButton) {
				child.setActive(state);
			}
		}
	}

	protected void clearItems() {
		row = col = count = 0;
		Component grid = gridContent();
		var childsToRemove = new ArrayList<ItemButton>();
		for(int i = 0; i < grid.getLength(); i++) {
			Gizmo child = grid.getMember(i);
			if(child instanceof ItemButton) {
				childsToRemove.add((ItemButton) child);
			}
		}

		for(var child:childsToRemove) {
			child.destroy();
			grid.remove(child);
		}
	}

	private void placeItems(Bag container) {
		titleBottom = txtTitle.bottom();

		if(mode== Mode.FOR_BUY) {
			if(txtSubTitle != null) {
				txtSubTitle.killAndErase();
			}
			txtSubTitle = PixelScene.createMultiline( Utils.format(R.string.WndBag_BuySubtitle, Dungeon.hero.gold()) , GuiProperties.titleFontSize());
			txtSubTitle.maxWidth(panelWidth);
			txtSubTitle.setX(PixelScene.align((panelWidth - txtSubTitle.width()) / 2));
			if(txtSubTitle.getX() <0) {
				txtSubTitle.setX(0);
			}
			txtSubTitle.setY(titleBottom);
			add( txtSubTitle );
			titleBottom = txtSubTitle.bottom();
		}

		// Equipped items
		if(stuff.getOwner() instanceof Hero) {
			placeEquipped(stuff.getItemFromSlot(Belongings.Slot.WEAPON),   Belongings.Slot.WEAPON,    ItemPlaceholder.RIGHT_HAND);
			placeEquipped(stuff.getItemFromSlot(Belongings.Slot.ARMOR),    Belongings.Slot.ARMOR,     ItemPlaceholder.BODY);
			placeEquipped(stuff.getItemFromSlot(Belongings.Slot.LEFT_HAND), Belongings.Slot.LEFT_HAND, ItemPlaceholder.LEFT_HAND);
			placeEquipped(stuff.getItemFromSlot(Belongings.Slot.ARTIFACT),    Belongings.Slot.ARTIFACT,  ItemPlaceholder.ARTIFACT);
			placeEquipped(stuff.getItemFromSlot(Belongings.Slot.LEFT_ARTIFACT),    Belongings.Slot.LEFT_ARTIFACT,  ItemPlaceholder.ARTIFACT);
		}

		// Unequipped items
		for (Item item : container.items) {
			if(! (item instanceof Gold)) {
				placeItem(item);
			}
		}
		
		// Empty slots
		//int margin = stuff.getOwner() instanceof Hero ?  4 :  5;
		int margin = 5;
		while (count - margin < container.getSize()) {
			placeItem( ItemsList.DUMMY );
		}

		// Gold
		if (stuff.getOwner() instanceof Hero) {
			row = nRows - 1;
			col = nCols - 1;

			Gold gold = stuff.getItem(Gold.class);
			if(gold!=null) {
				placeItem(gold);
			}
		}
	}
	
	protected void placeItem(final Item item) {

		if(row >=nRows) {
			return;
		}

		// grid-relative: the scroll content origin sits right below the title
		int x = col * (SLOT_SIZE + SLOT_MARGIN);
		int y = row * (SLOT_SIZE + SLOT_MARGIN);

		ItemButton btnItem = new ItemButton(this, item );
		btnItem.setPos(x,y);
		gridContent().add( btnItem );

		if (++col >= nCols) {
			col = 0;
			row++;
		}

		count++;
	}

	@Override
	public void onSignal( Keys.Key key ) {
		if (key.pressed) {
			switch (key.code) {
				case KeyEvent.KEYCODE_I:
					hide();
					break;
			}
		}
		super.onSignal(key);
	}

	// keyboard grid cursor (desktop): arrows walk the placed item buttons,
	// Enter taps the focused one
	@Override
	protected boolean onKeyPressed(int code) {
		int[] move = KeyBindings.anyMovementDelta(code);
		if (move != null) {
			moveGridFocus(move[0], move[1]);
			return true;
		}
		if (code == KeyBindings.Action.BIND_QUICKSLOT.code()) {
			if (focusedBtn != null) {
				focusedBtn.bindQuickslot();
			}
			return true;
		}
		switch (code) {
			case KeyEvent.KEYCODE_ENTER:
			case KeyEvent.KEYCODE_DPAD_CENTER:
				if (focusedBtn != null) {
					focusedBtn.activate();
				}
				return true;
			default:
				return super.onKeyPressed(code);
		}
	}

	private List<ItemButton> focusableButtons() {
		List<ItemButton> out = new ArrayList<>();
		Component grid = gridContent();
		for (int i = 0; i < grid.getLength(); i++) {
			Gizmo child = grid.getMember(i);
			if (child instanceof ItemButton && child.isVisible() && child.isActive()) {
				out.add((ItemButton) child);
			}
		}
		return out;
	}

	private void dropGridFocus() {
		if (focusedBtn != null) {
			focusedBtn.setFocused(false);
			focusedBtn = null;
		}
	}

	private void moveGridFocus(int dcol, int drow) {
		List<ItemButton> cells = focusableButtons();
		if (cells.isEmpty()) {
			dropGridFocus();
			return;
		}
		if (focusedBtn == null || !cells.contains(focusedBtn)) {
			dropGridFocus();
			applyGridFocus(cells.get(0));
			return;
		}
		// by the cells' placed positions, not their list index: the layout
		// does not have to fill the grid in index order (gold goes to the
		// corner slot). Same rule as the rest of the keyboard cursor: the
		// target must lie in the pressed direction, the closest on the cross
		// axis wins, the closest on the move axis breaks a tie
		int best = -1;
		float fx = focusedBtn.getX(), fy = focusedBtn.getY();
		float bestMain = Float.MAX_VALUE, bestSide = Float.MAX_VALUE;
		for (int i = 0; i < cells.size(); i++) {
			if (cells.get(i) == focusedBtn) {
				continue;
			}
			float ddx = cells.get(i).getX() - fx;
			float ddy = cells.get(i).getY() - fy;
			float along = drow != 0 ? ddy : ddx;
			float across = drow != 0 ? ddx : ddy;
			if (along * (drow != 0 ? drow : dcol) <= 0) {
				continue;
			}
			float main = Math.abs(across);
			float side = Math.abs(along);
			if (main < bestMain || (main == bestMain && side < bestSide)) {
				bestMain = main;
				bestSide = side;
				best = i;
			}
		}
		if (best != -1) {
			applyGridFocus(cells.get(best));
		}
	}

	private void applyGridFocus(ItemButton btn) {
		dropGridFocus();
		focusedBtn = btn;
		btn.setFocused(true);
	}

	@Override
	public void onMenuPressed() {
		if (listener == null) {
			hide();
		}
	}
	
	@Override
	public void onBackPressed() {
		if (listener != null) {
			listener.onSelect( null, Dungeon.hero);
		}
		super.onBackPressed();
	}
	
	@Override
	public void onClick( Tab tab ) {
		super.onClick(tab);

		BagTab bagTab = (BagTab) tab;

		txtTitle.text( title != null ? title : Utils.capitalize(bagTab.bag.name() ));
		txtTitle.setX(PixelScene.align((panelWidth - txtTitle.width()) / 2));

		if(txtTitle.getX() <0) {
			txtTitle.setX(0);
		}

		lastBag = bagTab.bag;

		clearItems();
		placeItems(bagTab.bag);
		applyGridViewport();
	}
	
	@Override
	protected int tabHeight() {
		return 24;
	}

	// caveman: static refs must not outlive the window - after hide() they pointed
	// at a destroyed window and later updateItems() calls repopulated a dead UI
	@Override
	public void destroy() {
		if (instance == this) {
			instance = null;
		}
		if (heroBagInstance == this) {
			heroBagInstance = null;
		}
		super.destroy();
	}

	public boolean hideOnSelect() {
		return  !(mode == Mode.FOR_SALE || mode == Mode.FOR_BUY);
	}

	public interface Listener {
		void onSelect(Item item, Char selector);
	}
}
