package com.watabou.pixeldungeon.windows;

import com.nyrds.pixeldungeon.alchemy.AlchemyRecipes;
import com.nyrds.pixeldungeon.items.Carcass;
import com.nyrds.pixeldungeon.items.ItemUtils;
import com.nyrds.platform.audio.Sample;
import com.watabou.gltextures.TextureCache;
import com.watabou.noosa.BitmapText;
import com.watabou.noosa.ColorBlock;
import com.watabou.pixeldungeon.Assets;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.items.Gold;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.items.armor.Armor;
import com.watabou.pixeldungeon.items.food.RottenFood;
import com.watabou.pixeldungeon.items.scrolls.BlankScroll;
import com.watabou.pixeldungeon.items.scrolls.Scroll;
import com.watabou.pixeldungeon.items.wands.Wand;
import com.watabou.pixeldungeon.items.weapon.melee.KindOfBow;
import com.watabou.pixeldungeon.items.weapon.melee.MeleeWeapon;
import com.watabou.pixeldungeon.items.weapon.missiles.Arrow;
import com.watabou.pixeldungeon.items.weapon.missiles.Boomerang;
import com.watabou.pixeldungeon.plants.Seed;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.ui.ItemSlot;
import com.watabou.pixeldungeon.ui.QuickSlot;


class ItemButton extends ItemSlot {
    
    private static final int NORMAL		= 0xFF4A4D44;
    private static final int EQUIPPED	= 0xFF63665B;

    private final WndBag wndBag;
    private final Item item;
    private ColorBlock bg;
    private BitmapText alchemyIndicator;
    
    public ItemButton(WndBag wndBag, Item item) {

        super( item );
        this.wndBag = wndBag;
        this.item = item;

        if (item instanceof Gold) {
            bg.setVisible(false);
        }

        placeItem(item, wndBag.getMode());

        width = height = WndBag.SLOT_SIZE;
    }

    @Override
    public boolean setActive(boolean value) {
        // ItemSlot.item() runs from the super constructor before our fields
        // exist - pass through untouched there
        if (item == null) {
            return super.setActive(value);
        }
        // empty-slot buttons are disabled by ItemSlot.item() and must stay so:
        // once active, ItemSprite.update() re-shows the "?" placeholder icon
        // (beta.13: missile-equip dialog dismissed by outside tap re-enabled
        // them via WndBag.setItemsActive(true) and filled the bag with "?")
        return super.setActive(value && item.valid());
    }
    
    @Override
    protected void createChildren() {
        bg = new ColorBlock( WndBag.SLOT_SIZE, WndBag.SLOT_SIZE, NORMAL );
        add( bg );

        // Create alchemy indicator
        alchemyIndicator = new BitmapText(PixelScene.getFont1x());
        alchemyIndicator.text("*");
        alchemyIndicator.hardlight(0xFFFF00); // Yellow color for alchemy indicator
        add(alchemyIndicator);

        super.createChildren();
    }
    
    @Override
    public void layout() {
        bg.setX(x);
        bg.setY(y);

        // Position the alchemy indicator in the bottom-left corner
        if (alchemyIndicator != null) {
            alchemyIndicator.x = x + 1;
            alchemyIndicator.y = y + height - alchemyIndicator.height() - 1;
        }

        super.layout();
    }

    public void placeItem( Item item, WndBag.Mode mode ) {
        if (item.valid()) {
            Char owner = item.getOwner();
            bg.texture( TextureCache.createSolid( item.isEquipped( owner ) ? EQUIPPED : NORMAL ) );
            ItemUtils.tintBackground(item, bg);

            // Check if this item can be used in alchemy recipes
            boolean isUsableInAlchemy = false;
            if (mode == WndBag.Mode.ALL || mode == WndBag.Mode.QUICKSLOT) {
                // Calculate player's inventory
                var playerInventory = AlchemyRecipes.buildAlchemyInventory(owner);

                // Check if the player has enough ingredients for recipes that include this item
                var recipesWithItem =
                    AlchemyRecipes.getRecipesContainingItem(item.getEntityKind());

                for (var recipe : recipesWithItem) {
                    if (AlchemyRecipes.hasRequiredIngredients(recipe.getInput(), playerInventory)) {
                        isUsableInAlchemy = true;
                        break;
                    }
                }
            }

            // Show or hide the alchemy indicator
            if (alchemyIndicator != null) {
                alchemyIndicator.setVisible(isUsableInAlchemy);
            }

            if(item.selectedForAction() || item instanceof ItemPlaceholder) {
                enable(false);
            } else {
                boolean enableItem = false;
                switch (mode) {

                    case ALL:
                    case QUICKSLOT:
                    case FOR_BUY:
                        enableItem = true;
                        break;
                    case UNIDENTIFED:
                        enableItem = !item.isIdentified();
                        break;
                    case UPGRADEABLE:
                        enableItem = item.isUpgradable();
                        break;
                    case FOR_SALE:
                        enableItem=(item.price() > 0) && (!item.isEquipped(owner) || !item.isCursed());
                        break;
                    case WEAPON:
                        enableItem=(!(item instanceof KindOfBow) && (item instanceof MeleeWeapon || item instanceof Boomerang));
                        break;
                    case ARMOR:
                        enableItem=(item instanceof Armor);
                        break;
                    case WAND:
                        enableItem=item instanceof Wand;
                        break;
                    case SEED:
                        enableItem=(item instanceof Seed);
                        break;
                    case INSCRIBABLE:
                        enableItem=(item instanceof Armor || item instanceof BlankScroll);
                        break;
                    case MOISTABLE:
                        enableItem=(item instanceof Arrow || item instanceof Scroll || item instanceof RottenFood);
                        break;
                    case FUSEABLE:
                        enableItem=(item instanceof Scroll || item instanceof MeleeWeapon || item instanceof Armor || item instanceof KindOfBow || item instanceof Wand || item.getEntityKind().contains("Shield"));
                        break;
                    case UPGRADABLE_WEAPON:
                        enableItem=((item instanceof MeleeWeapon || item instanceof Boomerang) && (item.isUpgradable()));
                        break;
                    case ARROWS:
                        enableItem=(item instanceof Arrow);
                        break;
                    case CARCASS:
                        enableItem=(item instanceof Carcass);
                        break;
                    case ENTITY_NAMES:
                        if (wndBag.getEntityNames() != null) {
                            String itemEntityKind = item.getEntityKind();
                            for (String entityName : wndBag.getEntityNames()) {
                                if (itemEntityKind.equals(entityName)) {
                                    enableItem = true;
                                    break;
                                }
                            }
                        }
                        break;
                }
                enable(enableItem);
            }
        } else {
            bg.color( NORMAL );
            if (alchemyIndicator != null) {
                alchemyIndicator.setVisible(false);
            }
        }
    }

    @Override
    protected void onTouchDown() {
        bg.brightness( 1.5f );
        Sample.INSTANCE.play( Assets.SND_CLICK, 0.7f, 0.7f, 1.2f );
    }

    protected void onTouchUp() {
        bg.brightness( focused ? 1.5f : 1.0f );
    }

    // keyboard cursor highlight - the same brightness step as the touch
    // feedback; brightness multiplies, so unfocus divides it back out
    private boolean focused;

    void setFocused( boolean value ) {
        if (focused == value) {
            return;
        }
        focused = value;
        bg.brightness( value ? 1.5f : 1.0f );
    }

    // keyboard cursor activation - the same path a tap takes
    public void activate() {
        onClick();
    }

    // B on a focused cell: the long-press path (quickslot binding)
    public void bindQuickslot() {
        onLongClick();
    }

    @Override
    protected void onClick() {
        if (wndBag.getListener() != null) {
            if(wndBag.hideOnSelect()) {
                wndBag.hide();
            }
            wndBag.getListener().onSelect( item, item.getOwner());
        } else {
            wndBag.add( new WndItem(wndBag, item ) );
        }
    }
    
    @Override
    protected boolean onLongClick() {
        if (wndBag.getListener() == null) {
            if(wndBag.hideOnSelect()) {
                wndBag.hide();
            }
            QuickSlot.selectSlotFor(item.quickSlotContent());
            return true;
        } else {
            return false;
        }
    }
}
