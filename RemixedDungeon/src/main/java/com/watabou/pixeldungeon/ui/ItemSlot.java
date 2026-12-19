
package com.watabou.pixeldungeon.ui;

import com.watabou.noosa.BitmapText;
import com.watabou.noosa.particles.Emitter;
import com.watabou.noosa.ui.Button;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.items.EquipableItem;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.items.PseudoItem;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.sprites.ItemSprite;
import com.watabou.pixeldungeon.sprites.ItemSpriteSheet;
import com.watabou.pixeldungeon.utils.Utils;
import lombok.Setter;
import org.jetbrains.annotations.NotNull;

public class ItemSlot extends Button {

    public static final int DEGRADED = 0xFF4444;
    public static final int UPGRADED = 0x44FF44;
    public static final int WARNING  = 0xFF8800;

    private static final float ENABLED  = 1.0f;
    private static final float DISABLED = 0.3f;

    protected ItemSprite icon;
    protected Emitter    emitter;

    private BitmapText topLeft;
    private BitmapText topRight;
    private BitmapText bottomRight;

    @Setter
    private boolean inQuickSlot;

    // the Char the status texts read against when set (the shop buy lists
    // display the SELLER's items: the strength requirement must tint against
    // the buying hero, not the item's owner, bd bug1) - null = the owner
    @Setter
    private Char viewer;

    private static final String TXT_LEVEL = "%+d";

    // Special items for containers
    public static final Item CHEST        = new PseudoItem() {
        public int image() {
            return ItemSpriteSheet.CHEST;
        }
    };
    public static final Item LOCKED_CHEST = new PseudoItem() {
        public int image() {
            return ItemSpriteSheet.LOCKED_CHEST;
        }
    };
    public static final Item TOMB         = new PseudoItem() {
        public int image() {
            return ItemSpriteSheet.TOMB;
        }
    };
    public static final Item SKELETON     = new PseudoItem() {
        public int image() {
            return ItemSpriteSheet.BONES;
        }
    };

    public ItemSlot() {
        super();
    }

    public ItemSlot(Item item) {
        this();
        item(item);
    }

    @Override
    protected void createChildren() {

        super.createChildren();

        icon = new ItemSprite();
        add(icon);

        emitter = new Emitter();
        add(emitter);

        topLeft = new BitmapText(PixelScene.getFont1x());
        topLeft.setScaleXY(0.8f, 0.8f);
        add(topLeft);

        topRight = new BitmapText(PixelScene.getFont1x());
        topRight.setScaleXY(0.8f, 0.8f);
        add(topRight);

        bottomRight = new BitmapText(PixelScene.getFont1x());
        bottomRight.setScaleXY(0.8f, 0.8f);
        add(bottomRight);
    }

    @Override
    public boolean isKeyNavigable() {
        return false;
    }

    @Override
    public void layout() {
        super.layout();

        icon.setX(x + (width - icon.width * icon.scale.x) / 2);
        icon.setY(y + (height - icon.height * icon.scale.y) / 2);

        emitter.pos(icon);

        if (topLeft != null) {
            topLeft.setX(x);
            topLeft.setY(y);
        }

        if (topRight != null) {
            topRight.setX(x + (width - topRight.width()));
            topRight.setY(y);
        }

        if (bottomRight != null) {
            bottomRight.setX(x + (width - bottomRight.width()));
            bottomRight.setY(y + (height - bottomRight.height()));
        }
    }

    public void item(@NotNull Item item) {
        if (!item.valid()) {
            setActive(false);

            icon.setVisible(false);
            emitter.setVisible(false);
            emitter.on = false;
            topLeft.setVisible(false);
            topRight.setVisible(false);
            bottomRight.setVisible(false);
            return;
        }

        setActive(true);
        icon.setVisible(true);
        topLeft.setVisible(true);
        topRight.setVisible(true);
        bottomRight.setVisible(true);

        icon.view(item);

        if (item.emitter() != null) {
            emitter.setVisible(true);
            emitter.pour(item.emitter(), item.emitterInterval());
        } else {
            emitter.setVisible(false);
            emitter.on = false;
        }

        topLeft.text(item.status());

        if(item instanceof EquipableItem) {

            EquipableItem eitem = (EquipableItem)item;
            int typicalStr = eitem.typicalSTR();

            if(typicalStr>0 && !inQuickSlot) {
                if (item.isLevelKnown()) {
                    topRight.text(eitem.knownStatsText());
                    if (!eitem.statsRequirementsSatisfiedFor(viewer)) {
                        topRight.hardlight(DEGRADED);
                    } else {
                        topRight.resetColor();
                    }
                } else {
                    topRight.text(eitem.unknownStatsText());
                    topRight.hardlight(WARNING);
                }
            } else {
                topRight.text(Utils.EMPTY_STRING);
            }
        }

        int level = item.visiblyUpgraded();

        if (level != 0) {
            bottomRight.text(Utils.format(TXT_LEVEL, level));
            bottomRight.hardlight(level > 0 ? UPGRADED : DEGRADED);
        } else {
            bottomRight.text(Utils.EMPTY_STRING);
        }

        String text = item.getText();

        if (text != null) {
            topLeft.text(text);
            topLeft.hardlight(item.getColor());
            topLeft.setVisible(true);
        }

        layout();
    }

    public void enable(boolean value) {

        setActive(value);

        float alpha = value ? ENABLED : DISABLED;
        icon.alpha(alpha);
        topLeft.alpha(alpha);
        topRight.alpha(alpha);
        bottomRight.alpha(alpha);
    }

    public void showParams(boolean value) {
        if (value) {
            add(topRight);
            add(bottomRight);
        } else {
            remove(topRight);
            remove(bottomRight);
        }
    }

    // colored top-right marker overriding the stats text (the WndPetBag
    // equippability badge: ⚔/💡/💍 green when equippable, ⚠ red when not)
    public void indicate(@NotNull String text, int color) {
        topRight.text(text);
        topRight.hardlight(color);
        topRight.setVisible(true);
    }

}
