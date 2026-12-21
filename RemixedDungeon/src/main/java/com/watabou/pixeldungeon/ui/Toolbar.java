package com.watabou.pixeldungeon.ui;

import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.game.KeyBindings;
import com.nyrds.pixeldungeon.mechanics.PetInventoryManager;
import com.nyrds.pixeldungeon.mechanics.spells.SpellHelper;
import com.nyrds.pixeldungeon.windows.HBox;
import com.nyrds.pixeldungeon.windows.ScriptedWindow;
import com.nyrds.pixeldungeon.windows.VBox;
import com.nyrds.pixeldungeon.windows.VHBox;
import android.view.KeyEvent;
import com.nyrds.platform.game.RemixedDungeon;
import com.nyrds.platform.input.Keys;
import com.watabou.noosa.ui.Component;
import com.watabou.pixeldungeon.Chrome;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.windows.elements.Tool;
import java.util.ArrayList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class Toolbar extends Component {

    private final Tool btnWait;
    private final Tool btnSearch;
    private final Tool btnInfo;

    @Nullable
    private final Tool btnSpells;

    private final Tool btnPetInventory;
    private final InventoryTool btnInventory;

    private Component toolbar = new Component();
    private final ArrayList<QuickslotTool> slots = new ArrayList<>();
    final private Hero hero;

    public Toolbar(@NotNull final Hero hero) {
        super();

        this.hero = hero;

        slots.add(new QuickslotTool(hero));

        btnWait = new Tool(7, Chrome.Type.ACTION_BUTTON) {
            @Override
            protected void onClick() {
                if (hero.isReady()) {
                    hero.rest(false);
                }
            }

            protected boolean onLongClick() {
                if (hero.isReady()) {
                    hero.rest(true);
                }
                return true;
            }
        };

        btnSearch = new Tool(8, Chrome.Type.ACTION_BUTTON) {
            @Override
            protected void onClick() {
                if (hero.isReady()) {
                    hero.search(true);
                }
            }
        };

        btnInfo = new Tool(9, Chrome.Type.ACTION_BUTTON) {
            @Override
            protected void onClick() {
                if (hero.isReady()) {
                    hero.selectCell(GameScene.informer);
                }
            }
        };

        // Pet inventory button - use same icon as inventory (index 10) but tinted for pets
        btnPetInventory = new Tool(10, Chrome.Type.ACTION_BUTTON) {
            @Override
            protected void onClick() {
                if (hero.isReady()) {
                    PetInventoryManager.openPetInventoryFromToolbar(hero);
                }
            }

            @Override
            public void layout() {
                super.layout();
                // Tint the icon to distinguish pet inventory from hero inventory
                // Green tint for pets
                if (base != null) {
                    base.hardlight(0x44AA44);
                }
            }

            @Override
            protected void onTouchDown() {
                super.onTouchDown();
                if (base != null) {
                    base.hardlight(0x66CC66);
                }
            }

            @Override
            protected void onTouchUp() {
                super.onTouchUp();
                if (base != null) {
                    base.hardlight(0x44AA44);
                }
            }

            @Override
            public void enable(boolean value) {
                super.enable(value);
                if (base != null) {
                    if (value) {
                        base.hardlight(0x44AA44);
                    } else {
                        base.tint(0x7B8073, 0.7f);
                    }
                }
            }
        };

        btnSpells = new Tool(SpellHelper.iconIdByHero(hero), Chrome.Type.ACTION_BUTTON) {
            @Override
            protected void onClick() {
                if (hero.isReady()) {
                    ScriptedWindow.show("wndHeroSpells", hero, null);
                }
            }
        };

        btnInventory = new InventoryTool();
        btnInventory.setKeyHint(KeyBindings.label(KeyBindings.Action.INVENTORY.code()));
        btnSpells.setKeyHint(KeyBindings.label(KeyBindings.Action.SPELLS.code()));
        btnWait.setKeyHint(KeyBindings.label(KeyBindings.Action.REST.code()));
        btnSearch.setKeyHint(KeyBindings.label(KeyBindings.Action.SEARCH.code()));
        btnInfo.setKeyHint(KeyBindings.label(KeyBindings.Action.EXAMINE.code()));
        
        // Initially hide pet button (hero starts with no pets)
        btnPetInventory.setVisible(false);
        btnPetInventory.enable(false);
        lastHadPets = false;
    }

    private boolean lastHadPets = false;

    @Override
    public void update() {
        super.update();
        
        // Check pet count in rendering phase and toggle button visibility
        boolean hasPets = PetInventoryManager.hasPets(hero);
        if (hasPets != lastHadPets) {
            lastHadPets = hasPets;
            btnPetInventory.setVisible(hasPets);
            btnPetInventory.enable(hasPets);
        }
    }

    @Override
    public void layout() {

        toolbar.removeAll();
        toolbar.destroy();

        int active_slots = GamePreferences.quickSlots();

        HBox slotBox = new HBox(width());
        slotBox.setAlign(HBox.Align.Center);

        if(active_slots<0) {
            int slotsCanFit = (int) (width()/slots.get(0).width());
            if(Math.abs(active_slots)!=slotsCanFit) {
                GamePreferences.quickSlots(-slotsCanFit);
                return;
            }
            active_slots = slotsCanFit;
        }

        for (int i = 0; i < active_slots; i++) {

            if(i>slots.size()-1) {
                slots.add(new QuickslotTool(hero));
            }

            // Assign hotkeys 1-9,0 for first 10 slots
            if (i < 10) {
                // For slots 0-9, assign the top-row keys 1-9,0 respectively
                // (the numpad is the movement block)
                int keyCode = (i == 9) ? KeyEvent.KEYCODE_0 : (KeyEvent.KEYCODE_1 + i);
                slots.get(i).setHotKey(keyCode);
            }

            slots.get(i).show(true);
            slotBox.add(slots.get(i));
        }

        if (slotBox.width() > width()) {
            GamePreferences.quickSlots(active_slots - 1);
            return;
        }


        VHBox actionBox = new VHBox(width());
        actionBox.add(btnWait);
        actionBox.add(btnSearch);
        actionBox.add(btnInfo);
        actionBox.setAlign(VBox.Align.Bottom);

        VHBox inventoryBox = new VHBox(width());
        // Add pet inventory button first (closest to quickslots/center in both handedness modes)
        // Always added, visibility toggled in update()
        inventoryBox.add(btnPetInventory);
        if (hero.isSpellUser()) {
            inventoryBox.add(btnSpells);
        }
        inventoryBox.add(btnInventory);
        inventoryBox.setAlign(VBox.Align.Bottom);

        boolean handness = GamePreferences.handedness();

        actionBox.setAlign(handness ? HBox.Align.Right : HBox.Align.Left);
        inventoryBox.setAlign(handness ? HBox.Align.Right : HBox.Align.Left);

        if (slotBox.width() + actionBox.width() + inventoryBox.width() > width()) {
            actionBox.setMaxWidth(0);
            inventoryBox.setMaxWidth(0);
            actionBox.reset();
            inventoryBox.reset();
        }

        if (slotBox.width() + actionBox.width() + inventoryBox.width() > width()) {
            actionBox.setMaxWidth(width());
            inventoryBox.setMaxWidth(width());
            actionBox.reset();
            inventoryBox.reset();

            actionBox.wrapContent();
            inventoryBox.wrapContent();

            toolbar = new VBox();

            HBox buttonsBox = new HBox(width());
            buttonsBox.setAlign(HBox.Align.Width);
            buttonsBox.setAlign(VBox.Align.Bottom);

            if (handness) {
                buttonsBox.add(inventoryBox);
                buttonsBox.add(actionBox);
            } else {
                buttonsBox.add(actionBox);
                buttonsBox.add(inventoryBox);
            }

            toolbar.add(slotBox);
            toolbar.add(buttonsBox);

            ((VBox) toolbar).setAlign(VBox.Align.Bottom);
        } else {
            toolbar = new HBox(width());

            actionBox.wrapContent();
            inventoryBox.wrapContent();
            slotBox.wrapContent();

            if (handness) {
                toolbar.add(inventoryBox);
                toolbar.add(slotBox);
                toolbar.add(actionBox);
            } else {
                toolbar.add(actionBox);
                toolbar.add(slotBox);
                toolbar.add(inventoryBox);
            }

            ((HBox) toolbar).setAlign(HBox.Align.Width);
            ((HBox) toolbar).setAlign(VBox.Align.Bottom);
        }

        toolbar.setRect(x, camera.height - toolbar.height(), camera.width, toolbar.height());
        add(toolbar);
    }

    public void pickup(Item item) {
        btnInventory.pickUp(item);
    }

    @Override
    public float top() {
        return toolbar.top();
    }

    // where the free space above the toolbar really starts - for the game
    // log. In landscape the small action buttons rise above the quickslot
    // strip and a few px above top(), so log lines anchored at top() ran
    // over the buttons once the log filled (bd ini0). Portrait stacks the
    // buttons in a side column the log never crosses.
    public float contentTop() {
        float top = top();
        if (!RemixedDungeon.landscape()) {
            return top;
        }
        for (Tool tool : new Tool[]{btnWait, btnSearch, btnInfo, btnPetInventory, btnSpells, btnInventory}) {
            // not laid out yet (before the first layout pass)
            if (tool.isVisible() && tool.getY() > 0) {
                top = Math.min(top, tool.top());
            }
        }
        return top;
    }
}