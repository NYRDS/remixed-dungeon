
package com.watabou.pixeldungeon.windows;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.items.common.ItemFactory;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.utils.BuyItemSelector;
import com.nyrds.pixeldungeon.utils.SellItemSelector;
import com.nyrds.pixeldungeon.windows.ScriptedWindow;
import com.nyrds.platform.util.StringsManager;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.hero.Belongings;
import com.watabou.pixeldungeon.items.EquipableItem;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.items.bags.Bag;
import com.watabou.pixeldungeon.plants.Seed;
import com.watabou.pixeldungeon.ui.Window;
import java.lang.ref.WeakReference;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The bag-window API shell (windows r2 s4): the window itself moved to
 * scripts/windows/wndBag.lua (the ScriptedWindow `grid` widget); this class
 * keeps the mod-facing surface - the Mode enum (Remixed RPG binds it),
 * the Listener interface (mods wrap a lua closure in LuaWndBagListener;
 * luajava.createProxy does not exist - no Proxy under TeaVM) - and
 * the java-side selection state: the live bag spec (for refresh and the
 * missile-equip dimming), the last-bag memory, and the mode filter that used
 * to be ItemButton.placeItem's switch.
 */
@LuaInterface
public class WndBag {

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

	protected static final int SLOT_SIZE   = 28;
	protected static final int SLOT_MARGIN = 1;

	public interface Listener {
		@LuaInterface
		void onSelect(Item item, Char selector);
	}

	// the last-bag memory (opening a bag remembers the tab)
	private static Mode lastMode;
	private static Bag lastBag;

	// the live lua bag window + its spec (for updateItems / setItemsActive)
	private static WeakReference<Window> liveBag = new WeakReference<>(null);
	private static Char     liveOwner;
	private static Bag      liveSpecBag;
	private static Listener liveListener;
	private static Mode     liveMode;
	private static String   liveTitle;
	private static String[] liveEntityNames;

	@LuaInterface
	public static void select(@NotNull Char owner, @Nullable Bag bag, @Nullable Listener listener,
	                          @NotNull Mode mode, @Nullable String title, String @Nullable [] entityNames) {
		owner.interrupt();

		lastMode = mode;
		if (bag == null) {
			bag = owner.getBelongings().backpack;
		}
		lastBag = bag;

		ScriptedWindow.show("wndBag", owner, bag, listener, mode, title, entityNames);
	}

	// the java entry the old WndBag.lastBag reproduced: reuse the last bag tab
	// when the mode matches, else the mode's natural bag
	@LuaInterface
	public static void selectLastBag(@NotNull Char owner, @Nullable Listener listener,
	                                 @NotNull Mode mode, @Nullable String title, String @Nullable [] entityNames) {
		Belongings belongings = owner.getBelongings();

		if (mode == lastMode && lastBag != null && belongings.backpack.contains(lastBag)) {
			select(owner, lastBag, listener, mode, title, entityNames);
			return;
		}

		switch (mode) {
			case WAND:
				select(owner, (Bag) belongings.getItem("WandHolster"), listener, mode, title, entityNames);
				return;
			case SEED:
				select(owner, (Bag) belongings.getItem("SeedPouch"), listener, mode, title, entityNames);
				return;
			case ARROWS:
				select(owner, (Bag) belongings.getItem("Quiver"), listener, mode, title, entityNames);
				return;
			default:
				select(owner, belongings.backpack, listener, mode, title, entityNames);
		}
	}

	// the old updateItems: re-show the live lua bag (any refresh of an open bag).
	// The old java window rebuilt its grid in place; the lua one rebuilds by
	// re-showing, so the stale live bag is hidden first - showing over it
	// would stack a second bag that outlives the refresh (bd r2hp)
	@LuaInterface
	public static void updateItems() {
		if (!hasLiveBag()) {
			return;
		}
		Window  old  = liveBag.get();
		Char    owner      = liveOwner;
		Bag     specBag    = liveSpecBag;
		Listener listener  = liveListener;
		Mode    mode       = liveMode;
		String  title      = liveTitle;
		String[] entities  = liveEntityNames;

		old.hide(); // fires the lua onHide - clears the live-bag registration

		ScriptedWindow.show("wndBag", owner, specBag, listener, mode, title, entities);
	}

	public static boolean hasLiveBag() {
		return liveBag.get() != null && liveBag.get().getParent() != null;
	}

	// the shopkeeper flows (was WndShopOptions.showBuyWnd/showSellWnd,
	// windows r2 s6) - the java side constructs the item selectors, lua only
	// drives the dialogs
	@LuaInterface
	public static void selectShopBuy(@NotNull Char shopkeeper, @NotNull Char client) {
		select(shopkeeper, shopkeeper.getBelongings().backpack,
				new BuyItemSelector(shopkeeper),
				shopkeeper.buyMode(client), StringsManager.getVar(R.string.Shopkeeper_Buy), null);
	}

	@LuaInterface
	public static void selectShopSell(@NotNull Char shopkeeper, @NotNull Char client) {
		select(client, client.getBelongings().backpack,
				new SellItemSelector(shopkeeper),
				shopkeeper.sellMode(client), StringsManager.getVar(R.string.Shopkeeper_Sell), null);
	}

	// hide the live lua bag (the pet chooser opens on top and taps must not
	// fall through to the bag cells)
	@LuaInterface
	public static void setLiveHidden() {
		Window wnd = liveBag.get();
		if (wnd != null) {
			wnd.hide();
		}
	}

	// the EquipableItem missile-equip confirm dims the open bag's items
	public static void setItemsActive(boolean state) {
		Window wnd = liveBag.get();
		if (wnd instanceof ScriptedWindow) {
			((ScriptedWindow) wnd).setItemsActive(state);
		}
	}

	// scripts/windows/wndBag.lua registers itself on show (clearLiveBag on hide)
	@LuaInterface
	public static void setLiveBag(@NotNull Window wnd, @NotNull Char owner, @Nullable Bag bag,
	                              @Nullable Listener listener, @Nullable Mode mode,
	                              @Nullable String title, String @Nullable [] entityNames) {
		liveBag = new WeakReference<>(wnd);
		liveOwner = owner;
		liveSpecBag = bag;
		liveListener = listener;
		liveMode = mode;
		liveTitle = title;
		liveEntityNames = entityNames;
	}

	@LuaInterface
	public static void clearLiveBag(@NotNull Window wnd) {
		if (liveBag.get() == wnd) {
			liveBag = new WeakReference<>(null);
			liveOwner = null;
			liveSpecBag = null;
			liveListener = null;
			liveMode = null;
			liveTitle = null;
			liveEntityNames = null;
		}
	}

	// the ItemButton.placeItem enable switch: is the item selectable in this mode
	@LuaInterface
	public static boolean modeEnables(@NotNull Item item, @NotNull Mode mode, String @Nullable [] entityNames) {
		switch (mode) {
			case ALL:
			case QUICKSLOT:
			case FOR_BUY:
				return true;
			case UNIDENTIFED:
				return !item.isIdentified();
			case UPGRADEABLE:
				return item.isUpgradable();
			case FOR_SALE:
				return (item.price() > 0) && (!item.isEquipped(item.getOwner()) || !item.isCursed());
			case WEAPON:
				return (!(EquipableItem.isBowKind(item)) && (EquipableItem.isMissileFamily(item) || EquipableItem.isMeleeFamily(item)));
			case ARMOR:
				return EquipableItem.isArmorFamily(item);
			case WAND:
				return EquipableItem.isWandFamily(item);
			case SEED:
				return (item instanceof Seed);
			case INSCRIBABLE:
				return (EquipableItem.isArmorFamily(item) || Item.SCROLL_BLANK.equals(item.getEntityKind()));
			case MOISTABLE:
				return (EquipableItem.isArrowKind(item) || item.isScrollFamily() || item.isRotten());
			case FUSEABLE:
				return (item.isScrollFamily() || EquipableItem.isMeleeFamily(item) || EquipableItem.isArmorFamily(item) || EquipableItem.isBowKind(item) || EquipableItem.isWandFamily(item) || EquipableItem.isShieldFamily(item));
			case UPGRADABLE_WEAPON:
				return ((EquipableItem.isMeleeFamily(item) || EquipableItem.isMissileFamily(item)) && (item.isUpgradable()));
			case ARROWS:
				return (EquipableItem.isArrowKind(item));
			case CARCASS:
				return ItemFactory.isCarcass(item);
			case ENTITY_NAMES:
				if (entityNames != null) {
					String itemEntityKind = item.getEntityKind();
					for (String entityName : entityNames) {
						if (itemEntityKind.equals(entityName)) {
							return true;
						}
					}
				}
				return false;
			default:
				return false;
		}
	}

	// the old hideOnSelect: the shop modes keep the bag open on selection
	@LuaInterface
	public static boolean hideOnSelect(@NotNull Mode mode) {
		return !(mode == Mode.FOR_SALE || mode == Mode.FOR_BUY);
	}

	// the bag-mode alchemy badge gate (ItemButton's ALL/QUICKSLOT semantics)
	@LuaInterface
	public static boolean modeShowsAlchemy(@NotNull Mode mode) {
		return mode == Mode.ALL || mode == Mode.QUICKSLOT;
	}
}
