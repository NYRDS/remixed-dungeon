package com.nyrds.pixeldungeon.mechanics;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.ml.actions.CharAction;
import com.nyrds.pixeldungeon.ml.actions.UseItem;
import com.nyrds.pixeldungeon.utils.GiveToPetSelector;
import com.nyrds.pixeldungeon.utils.TakeFromPetSelector;
import com.nyrds.pixeldungeon.windows.ScriptedWindow;
import com.nyrds.platform.util.StringsManager;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.items.EquipableItem;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.windows.WndBag;
import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class PetInventoryManager {

    private PetInventoryManager() {
        // Utility class
    }

    /**
     * Checks if the hero can interact with the pet's inventory.
     * Requires: pet is alive, pet is owned by hero, pet is adjacent or same cell.
     */
    @LuaInterface
    public static boolean canAccessPetInventory(@NotNull Hero hero, @NotNull Mob pet) {
        if (!pet.isAlive()) {
            return false;
        }
        if (pet.getOwnerId() != hero.getId()) {
            return false;
        }
        // Allow access if adjacent or on same cell
        return pet.adjacent(hero) || pet.getPos() == hero.getPos();
    }

    /**
     * Gives an item from hero's backpack to pet's backpack.
     */
    @LuaInterface
    public static boolean giveItemToPet(@NotNull Hero hero, @NotNull Mob pet, @NotNull Item item) {
        return giveItemToPet(hero, pet, item, 1);
    }

    /**
     * Gives up to qty units of an item from hero's backpack to pet's backpack
     * (the quantity-picker path). The transfer engine is java so the turn/state
     * rules live in one place; the lua windows only pick the quantity.
     */
    @LuaInterface
    public static boolean giveItemToPet(@NotNull Hero hero, @NotNull Mob pet, @NotNull Item item, int qty) {
        if (!canAccessPetInventory(hero, pet)) {
            GLog.w(StringsManager.getVar(R.string.PetInventory_TooFar));
            return false;
        }

        if (!hero.getBelongings().backpack.contains(item)) {
            return false;
        }

        if (item instanceof EquipableItem && ((EquipableItem) item).isEquipped(hero)) {
            GLog.w(StringsManager.getVar(R.string.PetInventory_CantGiveEquipped));
            return false;
        }

        // Check if pet's backpack has space
        if (pet.getBelongings().isBackpackFull()) {
            GLog.w(StringsManager.getVar(R.string.PetInventory_PetBackpackFull));
            return false;
        }

        // Detach from hero's backpack
        Item detached = item.detach(hero.getBelongings().backpack, qty);
        if (detached == null) {
            return false;
        }

        // Collect into pet's backpack
        if (!detached.collect(pet.getBelongings().backpack)) {
            // If failed, put back in hero's backpack
            detached.collect(hero.getBelongings().backpack);
            return false;
        }

        // Update item owner to pet
        detached.setOwner(pet);

        GLog.i(StringsManager.getVar(R.string.PetInventory_GaveItem), detached.name(), pet.getName());
        pet.updateSprite();
        // Refresh hero's bag UI if open (a lua pet bag re-shows itself)
        if (WndBag.getHeroBagInstance() != null) {
            WndBag.getHeroBagInstance().updateItems();
        }
        return true;
    }

    /**
     * Takes an item from pet's backpack to hero's backpack.
     */
    @LuaInterface
    public static boolean takeItemFromPet(@NotNull Hero hero, @NotNull Mob pet, @NotNull Item item) {
        return takeItemFromPet(hero, pet, item, 1);
    }

    /**
     * Takes up to qty units of an item from pet's backpack to hero's backpack
     * (the quantity-picker path).
     */
    @LuaInterface
    public static boolean takeItemFromPet(@NotNull Hero hero, @NotNull Mob pet, @NotNull Item item, int qty) {
        if (!canAccessPetInventory(hero, pet)) {
            GLog.w(StringsManager.getVar(R.string.PetInventory_TooFar));
            return false;
        }

        if (!pet.getBelongings().backpack.contains(item)) {
            return false;
        }

        // Check if hero's backpack has space
        if (hero.getBelongings().isBackpackFull()) {
            GLog.w(StringsManager.getVar(R.string.PetInventory_HeroBackpackFull));
            return false;
        }

        // Detach from pet's backpack
        Item detached = item.detach(pet.getBelongings().backpack, qty);
        if (detached == null) {
            return false;
        }

        // Collect into hero's backpack
        if (!detached.collect(hero.getBelongings().backpack)) {
            // If failed, put back in pet's backpack
            detached.collect(pet.getBelongings().backpack);
            return false;
        }

        // Update item owner to hero
        detached.setOwner(hero);

        GLog.i(StringsManager.getVar(R.string.PetInventory_TookItem), detached.name(), pet.getName());
        pet.updateSprite();
        // Refresh hero's bag UI if open (a lua pet bag re-shows itself)
        if (WndBag.getHeroBagInstance() != null) {
            WndBag.getHeroBagInstance().updateItems();
        }
        return true;
    }

    /**
     * Runs an item action like the old WndPetItem button did, through the
     * UseItem wrapper (turn bookkeeping included - the lua windows must not
     * skip it or pet equip/unequip stops costing a turn).
     */
    @LuaInterface
    public static void useItemAction(@NotNull Item item, @NotNull Char actor, @NotNull String action) {
        CharAction acton = new UseItem(item, action);
        acton.act(actor);
    }

    /**
     * Opens the java give-to-pet picker (hero's backpack, WndBag in Mode.ALL;
     * the java bag wiring stays java until the WndBag keystone slice).
     */
    @LuaInterface
    public static void showGiveWnd(@NotNull Hero hero, @NotNull Mob pet) {
        GameScene.show(new WndBag(hero.getBelongings(),
            hero.getBelongings().backpack,
            new GiveToPetSelector(hero, pet),
            WndBag.Mode.ALL,
            StringsManager.getVar(R.string.PetInventory_GiveToPet)));
    }

    /**
     * Opens the java take-from-pet picker (pet's backpack).
     */
    @LuaInterface
    public static void showTakeWnd(@NotNull Hero hero, @NotNull Mob pet) {
        GameScene.show(new WndBag(pet.getBelongings(),
            pet.getBelongings().backpack,
            new TakeFromPetSelector(hero, pet),
            WndBag.Mode.ALL,
            StringsManager.getVar(R.string.PetInventory_TakeFromPet)));
    }

    /**
     * Opens the pet selection window if hero has multiple pets.
     */
    @LuaInterface
    public static void openPetSelect(@NotNull Hero hero) {
        openPetSelect(hero, null);
    }

    /**
     * Opens the pet selection window if hero has multiple pets.
     * If item is provided, it will be given to the selected pet.
     */
    @LuaInterface
    public static void openPetSelect(@NotNull Hero hero, @Nullable Item itemToGive) {
        // caveman: hide hero bag window - modal pet chooser on top, taps must not
        // fall through to item buttons underneath (player report: clicking pet
        // button gave potion instead)
        WndBag heroBag = WndBag.getHeroBagInstance();
        if (heroBag != null) {
            heroBag.hide();
        }
        ScriptedWindow.show("wndPetSelect", hero, itemToGive);
    }

    /**
     * Opens the pet inventory options window (Give/Take/ViewManage).
     */
    @LuaInterface
    public static void openPetInventoryOptions(@NotNull Hero hero, @NotNull Mob pet) {
        if (!canAccessPetInventory(hero, pet)) {
            GLog.w(StringsManager.getVar(R.string.PetInventory_TooFar));
            return;
        }
        ScriptedWindow.show("wndPetInventoryOptions", hero, pet);
    }

    /**
     * Gets all pets owned by the hero.
     */
    @LuaInterface
    @NotNull
    public static List<Mob> getHeroPets(@NotNull Hero hero) {
        List<Mob> pets = new ArrayList<>();
        for (Mob mob : hero.level().mobs) {
            if (mob.getOwnerId() == hero.getId() && mob.isAlive()) {
                pets.add(mob);
            }
        }
        return pets;
    }

    /**
     * Checks if the hero has any pets.
     */
    @LuaInterface
    public static boolean hasPets(@NotNull Hero hero) {
        return !getHeroPets(hero).isEmpty();
    }

    /**
     * Checks if the hero has multiple pets.
     */
    @LuaInterface
    public static boolean hasMultiplePets(@NotNull Hero hero) {
        return getHeroPets(hero).size() > 1;
    }

    /**
     * Opens pet inventory from toolbar button.
     * Single pet -> opens inventory options directly.
     * Multiple pets -> opens pet selector.
     */
    @LuaInterface
    public static void openPetInventoryFromToolbar(@NotNull Hero hero) {
        List<Mob> pets = getHeroPets(hero);
        if (pets.isEmpty()) return;

        if (pets.size() == 1) {
            openPetInventoryOptions(hero, pets.get(0));
        } else {
            openPetSelect(hero);
        }
    }
}