
package com.watabou.pixeldungeon.ui;

import static com.watabou.pixeldungeon.scenes.PixelScene.uiCamera;

import android.annotation.SuppressLint;
import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.items.common.ItemFactory;
import com.nyrds.pixeldungeon.mechanics.spells.Spell;
import com.nyrds.pixeldungeon.mechanics.spells.SpellFactory;
import com.nyrds.pixeldungeon.mechanics.spells.SpellHelper;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.utils.CharsList;
import com.nyrds.pixeldungeon.utils.ItemsList;
import com.nyrds.platform.input.Keys;
import com.nyrds.platform.util.StringsManager;
import com.watabou.noosa.BitmapText;
import com.watabou.noosa.Image;
import com.watabou.noosa.ui.Button;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.DungeonTilemap;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.hero.Belongings;
import com.watabou.pixeldungeon.items.EquipableItem;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.pixeldungeon.windows.WndBag;
import com.watabou.utils.Bundle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;

@LuaInterface
public class QuickSlot extends Button implements WndBag.Listener, SpellHelper.SpellListener {

    private static final String QUICKSLOT       = "quickslot";

    private static final ArrayList<QuickSlot>     slots   = new ArrayList<>();

    @SuppressLint("UseSparseArrays")
    private static final Map<Integer, Item> qsStorage = new HashMap<>();

    @NotNull
    @Getter
    private Item quickslotItem = ItemsList.DUMMY;

    private ItemSlot slot;
    
    private BitmapText hotkeyDisplay;
    private boolean hasHotkey;

    private Image crossB;
    private Image crossM;

    private boolean targeting  = false;
    private Item    lastItem   = null;

    @NotNull
    private Char    lastTarget = CharsList.DUMMY;
    final private Char hero;

    private final int index;

    public QuickSlot(Char hero) {
        super();
        this.hero = hero;
        slots.add(this);

        index = slots.size() - 1;
        if (qsStorage.containsKey(index)) {
            selectItem(qsStorage.get(index), index);
        } else {
            item(quickslotItem);
        }
    }

    @Override
    public void destroy() {
        super.destroy();
        slots.clear();
        lastItem = null;
        lastTarget = CharsList.DUMMY;
    }

    @Override
    protected void createChildren() {
        super.createChildren();

        slot = new ItemSlot() {
            @Override
            protected void onClick() {

                if (objectForSlot != null) {
                    updateSlotBySelection();
                    return;
                }

                if (targeting && lastTarget.valid()) {
                    GameScene.handleCell(lastTarget.getPos());
                } else {
                    if (quickslotItem == lastItem) {
                        useTargeting();
                    } else {
                        lastItem = quickslotItem;
                    }
                    if (quickslotItem.valid()) {

                        if (!Dungeon.hero().isAlive()) {
                            return;
                        }

                        quickslotItem.execute(Dungeon.hero());
                    }
                }
            }

            @Override
            protected boolean onLongClick() {
                return QuickSlot.this.onLongClick();
            }

            @Override
            protected void onTouchDown() {
                icon.lightness(0.7f);
            }

            @Override
            protected void onTouchUp() {
                icon.resetColor();
            }
        };
        slot.setInQuickSlot(true);
        add(slot);
        
        // Add hotkey display
        hotkeyDisplay = new BitmapText(PixelScene.getFont1x());
        hotkeyDisplay.setScaleXY(0.6f, 0.6f);
        hotkeyDisplay.setVisible(false);
        add(hotkeyDisplay);

        crossB = Icons.TARGET.get();
        crossB.setVisible(false);
        add(crossB);

        crossM = new Image();
        crossM.copy(crossB);
    }

    @Override
    public void layout() {
        super.layout();

        slot.fill(this);
        
        // Position hotkey display in top-right corner
        if (hotkeyDisplay != null) {
            hotkeyDisplay.setX(x + width - hotkeyDisplay.width());
            hotkeyDisplay.setY(y);
        }

        crossB.setX(PixelScene.align(x + (width - crossB.width) / 2));
        crossB.setY(PixelScene.align(y + (height - crossB.height) / 2));
    }


    private void updateSlotBySelection() {
        selectItem(objectForSlot, index);
        objectForSlot = null;
        GameLoop.scene().remove(prompt);
    }

    @Override
    protected void onClick() {
        if(!hero.isReady()) {
            return;
        }

        if (objectForSlot != null) {
            updateSlotBySelection();
            return;
        }

        if (quickslotItem.valid()) {
            slot.simulateClick();
            return;
        }

        GameScene.selectItem(hero, this, WndBag.Mode.QUICKSLOT, StringsManager.getVar(R.string.QuickSlot_SelectedItem));
    }

    @Override
    protected boolean onLongClick() {
        if(!hero.isReady()) {
            return true;
        }

        if (hero.isSpellUser()) {
            GameScene.selectSpell(this);
        } else {
            GameScene.selectItem(hero, this, WndBag.Mode.QUICKSLOT, StringsManager.getVar(R.string.QuickSlot_SelectedItem));
        }
        return true;
    }

    private void item(@NotNull Item item) {
        slot.item(item);
        enableSlot();
    }

    public void enable(boolean value) {
        setActive(value);
        if (value) {
            enableSlot();
        } else {
            slot.enable(false);
        }
    }

    private void enableSlot() {

        slot.enable(quickslotItem.valid() && quickslotItem.usableByHero());
    }

    private void useTargeting() {

        updateTargetingState();

        if (!targeting) {
            if (EquipableItem.isWandFamily(lastItem) || EquipableItem.isWeaponFamily(lastItem)) {
                lastTarget = hero.getNearestEnemy();
                updateTargetingState();
            }
        }

        if (targeting) {
            if (Actor.all().contains(lastTarget)) {
                lastTarget.getSprite().getParent().add(crossM);
                crossM.point(DungeonTilemap.tileToWorld(lastTarget.getPos()));
                crossB.setVisible(true);
            } else {
                lastTarget = CharsList.DUMMY;
            }
        }
    }

    private void updateTargetingState() {
        targeting = lastTarget.valid() && lastTarget.isAlive() && Dungeon.isCellVisible(lastTarget.getPos());
    }

    private void refreshSelf() {
        if(quickslotItem.valid() && !(quickslotItem instanceof Spell.SpellItem)) {
            Item item;

            Belongings belongings = hero.getBelongings();
            if(quickslotItem.valid()) {
                item = belongings.checkItem(quickslotItem);
            } else {
                item = hero.getItem(quickslotItem.getEntityKind());
            }
            if(item.valid()) {
                quickslotItem = item.quickSlotContent();
            } else {
                quickslotItem = ItemFactory.virtual(quickslotItem);
            }
        }

        if(quickslotItem instanceof Spell.SpellItem) {
            quickslotItem = quickslotItem.quickSlotContent();
        }

        item(quickslotItem);
    }

    private static boolean refreshRequested;

    @LuaInterface
    public static void refresh(Char owner) {
        if(owner!=Dungeon.hero()) {
            return;
        }

        refreshRequested = true;
    }

    public static void target(Item item, Char target) {

        Char newTarget = target;

        if(newTarget==null) {
            newTarget = CharsList.DUMMY;
        }

        for (QuickSlot slot : slots) {
            if (item == slot.lastItem && newTarget != slot.hero) {
                slot.lastTarget = newTarget;
                HealthIndicator.instance.target(newTarget);
            }
        }
    }

    public static void cancel() {
        for (QuickSlot slot : slots) {
            if (slot != null && slot.targeting) {
                slot.crossB.setVisible(false);
                slot.crossM.remove();
                slot.targeting = false;
            }
        }
    }

    public static Item getEarlyLoadItem(int n) {
        if (qsStorage.containsKey(n)) {
            return qsStorage.get(n);
        }
        return null;
    }

    public static void reset() {
        qsStorage.clear();
    }

    private void quickslotItem(Item _quickslotItem) {

        if (quickslotItem.valid()) {
            quickslotItem.setQuickSlotIndex(-1);
        }

        if (_quickslotItem.valid()) {

            int oldQsIndex = _quickslotItem.getQuickSlotIndex();
            if (oldQsIndex >= 0 && oldQsIndex < slots.size()) {
                slots.get(oldQsIndex).quickslotItem(ItemsList.DUMMY);
                slots.get(oldQsIndex).refreshSelf();
            }


            _quickslotItem.setQuickSlotIndex(index);
        }

        qsStorage.put(index, _quickslotItem);
        quickslotItem = _quickslotItem;
    }

    public static void save(Bundle bundle) {
        ArrayList<String> classes = new ArrayList<>();

        for (int i = 0; i < slots.size(); i++) {
            Item item = qsStorage.get(i);
            if(item != null) {
                classes.add(item.getEntityKind());
            } else {
                classes.add(Utils.EMPTY_STRING);
            }
        }

        bundle.put(QUICKSLOT, classes.toArray(new String[0]));
    }

    public static void restore(Bundle bundle) {
        qsStorage.clear();
        String[] classes = bundle.getStringArray(QUICKSLOT);
        for (int i = 0; i < classes.length; i++) {
            if (!classes[i].isEmpty()) {
                if (SpellFactory.hasSpellForName(classes[i])) {
                    Spell spell = SpellFactory.getSpellByName(classes[i]);
                    selectItem(spell.itemForSlot(), i);
                    continue;
                }
                selectItem(ItemFactory.itemByName(classes[i]).quickSlotContent(), i);
            }
        }
        refresh(Dungeon.hero());
    }

    public static void selectItem(Item object, int n) {
        if (n < slots.size()) {
            QuickSlot slot = slots.get(n);
            slot.quickslotItem(object);
            slot.onSelect(slot.quickslotItem, slot.hero);
        } else {
            qsStorage.put(n, object);
        }
    }

    @Override
    public void onSelect(Item item, Char selector) {
        if (item != null) {
            quickslotItem(item.quickSlotContent());
            refresh(selector);
        }
    }

    @Override
    public void onSelect(Spell.SpellItem spell, Char hero) {
        if (spell != null) {
            quickslotItem(spell);
            refresh(hero);
        }
    }

    private static Item objectForSlot;
    private static Toast  prompt;

    @LuaInterface
    static public void selectSlotFor(Item item) {
        objectForSlot = item;
        prompt = new Toast(StringsManager.getVar(R.string.QuickSlot_SelectSlot)) {
            @Override
            protected void onClose() {
                GameLoop.scene().remove(this);
                objectForSlot = null;

            }
        };
        prompt.camera = uiCamera;
        prompt.setPos((uiCamera.width - prompt.width()) / 2, uiCamera.height - 60);

        GameLoop.addToScene(prompt);
    }

    public void setHotKey(int keyCode) {
        // First call the parent method to set up the hotkey functionality
        super.setHotKey(keyCode);
        
        // Then update the display (the digit badge is keyboard-only decoration)
        hasHotkey = keyCode != -1;
        if (keyCode != -1) {
            // Convert key code to a displayable string
            String keyLabel = Keys.getKeyLabel(keyCode);
            hotkeyDisplay.text(keyLabel);
            hotkeyDisplay.setVisible(true);
        } else {
            hotkeyDisplay.setVisible(false);
        }
        
        layout(); // Re-layout to ensure proper positioning
    }


    @Override
    public void update() {
        super.update();

        if (hotkeyDisplay != null && hotkeyDisplay.getVisible() != (hasHotkey && GamePreferences.keyHints())) {
            hotkeyDisplay.setVisible(hasHotkey && GamePreferences.keyHints());
        }

        if(refreshRequested) {
            for (QuickSlot slot : slots) {
                slot.refreshSelf();
            }
            refreshRequested = false;
        }
    }
}
