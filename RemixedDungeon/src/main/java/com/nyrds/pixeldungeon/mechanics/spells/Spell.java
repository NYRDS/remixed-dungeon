package com.nyrds.pixeldungeon.mechanics.spells;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.items.ItemUtils;
import com.nyrds.pixeldungeon.items.common.ItemFactory;
import com.nyrds.pixeldungeon.mechanics.LuaScript;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKind;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.ml.actions.UseSpell;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.ModError;
import com.watabou.gltextures.TextureCache;
import com.watabou.noosa.Image;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.hero.Belongings;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.items.EquipableItem;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.utils.Random;
import lombok.Getter;
import lombok.val;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.TestOnly;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;


/**
 * Spell: desc-driven script spell (scripts/spells/&lt;Kind&gt;.lua - the
 * former CustomSpell, folded in here: no java spell class is registered
 * anymore). The implicit no-arg state exists for subclasses' field init.
 */
public class Spell implements NamedEntityKind {

    protected      int level             = 1;
    protected      int spellCost         = 5;

    protected float castTime = 1f;
    protected float cooldown = 1f;

    @Getter
    protected String targetingType;
    @Getter
    protected String magicAffinity;

    protected String imageFile = "spellsIcons/common.png";

    protected String name = getClassParam("Name", StringsManager.getVar(R.string.Item_Name));
    protected String info = getClassParam("Info", StringsManager.getVar(R.string.Item_Info));

    protected int image = 0;
    protected int imageSize = 16;

    // desc-kind plumbing (null never happens today: all spells are script ones)
    protected String scriptFile;

    private LuaScript script;

    private SpellItem spellItem;

    public Spell(String scriptFile) {
        this.scriptFile = scriptFile;

        script = new LuaScript("scripts/spells/" + scriptFile, this);

        LuaTable desc = script.run("spellDesc").checktable();

        image = desc.rawget("image").checkint();
        imageSize = desc.rawget("imageSize").optint(imageSize);
        imageFile = desc.rawget("imageFile").checkjstring();
        name = StringsManager.maybeId(desc.rawget("name").checkjstring());
        info = StringsManager.maybeId(desc.rawget("info").checkjstring());
        magicAffinity = StringsManager.maybeId(desc.rawget("magicAffinity").checkjstring());
        targetingType = desc.rawget("targetingType").checkjstring();
        cooldown      = (float) desc.rawget("cooldown").checkdouble();

        level = (int) desc.rawget("level").checkdouble();
        spellCost = (int) desc.rawget("spellCost").checkdouble();
        castTime  = (float) desc.rawget("castTime").checkdouble();
    }

    @LuaInterface
    public boolean cast(@NotNull Char chr, int cell) {
        if (script == null) {
            return true;
        }
        boolean ret = script.run("castOnCell", chr, cell).optboolean(false);
        if(ret) {
            castCallback(chr);
        }
        return ret;
    }

    protected boolean cast(@NotNull Char chr, @NotNull Char target) {
        if (script == null) {
            return true;
        }
        boolean ret = script.run("castOnChar", chr, target).optboolean(false);
        if(ret) {
            castCallback(chr);
        }
        return ret;
    }


    // script veto hook: return false to deny the cast; anything else lets the
    // java base checks (cooldown, SP, possession) decide
    @LuaInterface
    public boolean canCast(@NotNull final Char chr, boolean reallyCast) {

        if (script != null && script.hasMethod("canCast")) {
            LuaValue verdict = script.run("canCast", chr, reallyCast);
            if (verdict.isboolean() && !verdict.toboolean()) {
                return false;
            }
        }

        float timeToCast = chr.spellCooldown(getEntityKind())-cooldown;
        if(timeToCast < 0) {

            if(reallyCast) {
                GLog.w(Utils.format(R.string.Spells_NotTooFast, name));
            }

            return false;
        }

        if (chr == Dungeon.hero()) {
            final Hero hero = (Hero) chr;

            if(hero.getControlTarget().getId()!=hero.getId()) {
                if(reallyCast) {
                    GLog.w(Utils.format(R.string.Spells_NotInOwnBody, name));
                }
                return false;
            }

            if (!hero.enoughSP(spellCost())) {
                if(reallyCast) {
                    GLog.w(Utils.format(R.string.Spells_NotEnoughSP, name));
                }
                return false;
            }

            return true;
        }
        return true;
    }

    @LuaInterface
    public boolean cast(@NotNull final Char chr) {

        if (!chr.isAlive()) {
            return false;
        }

        if(!canCast(chr, true)) {
            return false;
        }

        EventCollector.setSessionData("spell", getEntityKind());

        if (targetingType.equals(SpellHelper.TARGET_CELL)) {
            chr.selectCell(new SpellCellSelector(this, chr));
            return false;
        }

        if (targetingType.equals(SpellHelper.TARGET_CHAR)
                || targetingType.equals(SpellHelper.TARGET_CHAR_NOT_SELF)
            ) {
            chr.selectCell(new SpellCharSelector(this, chr, targetingType));
            return false;
        }

        chr.spend(castTime);
        chr.getSprite().zap(chr.getPos());

        if (script != null) {
            boolean ret = script.run("cast", chr).optboolean(false);
            if(ret) {
                castCallback(chr);
            }
            return ret;
        }
        return true;
    }

    @LuaInterface
    @TestOnly
    public void castOnRandomTarget(@NotNull Char caster) {
        if(targetingType.equals(SpellHelper.TARGET_SELF)) {
            cast(caster);
            return;
        }

        if(targetingType.equals(SpellHelper.TARGET_CELL)) {
            int cell = caster.level().getRandomVisibleCell();

            if (caster.level().cellValid(cell)) {
                cast(caster, caster.level().getRandomVisibleCell());
            }
            return;
        }

        if (targetingType.equals(SpellHelper.TARGET_CHAR)
                || targetingType.equals(SpellHelper.TARGET_CHAR_NOT_SELF)
        ) {
            var candidates = caster.level().getCopyOfMobsArray();
            if(candidates.length>0) {
                cast(caster, Random.oneOf(candidates));
            }
            return;
        }
    }

    @TestOnly
    public void castOnTarget(@NotNull Char caster, @NotNull Char target) {
        if(targetingType.equals(SpellHelper.TARGET_CHAR)
                || targetingType.equals(SpellHelper.TARGET_CHAR_NOT_SELF)
        ) {
            cast(caster, target);
        } else if(targetingType.equals(SpellHelper.TARGET_CELL)) {
            cast(caster, target.getPos());
        } else if(targetingType.equals(SpellHelper.TARGET_SELF)) {
            cast(caster);
        }
    }

	protected void castCallback(Char chr) {
		chr.spellCasted(this);
		chr.spendSkillPoints(spellCost());
		identifySourceBook(chr);
	}

	// casting a spell from a spellbook reveals the book to the caster
	private void identifySourceBook(Char chr) {
		if (chr != Dungeon.hero()) {
			return;
		}
		EquipableItem artifact = chr.getBelongings().getItemFromSlot(Belongings.Slot.ARTIFACT);
		if (artifact != null && artifact.getEntityKind().equals(ItemFactory.SPELL_BOOK)) {
			String bookSpell = ItemUtils.spellBookSpell(artifact);
			if (getEntityKind().equals(bookSpell) && !artifact.isIdentified()) {
				artifact.identify();
			}
		}
	}

	// an unidentified book hides its spell icon in the targeting prompt
	public Image castIcon(@NotNull Char caster) {
		if (caster == Dungeon.hero()) {
			EquipableItem artifact = caster.getBelongings().getItemFromSlot(Belongings.Slot.ARTIFACT);
			if (artifact != null && artifact.getEntityKind().equals(ItemFactory.SPELL_BOOK)) {
				String bookSpell = ItemUtils.spellBookSpell(artifact);
				if (getEntityKind().equals(bookSpell) && !artifact.isIdentified()) {
					Image bookImage = new Image(TextureCache.get(artifact.imageFile()));
					bookImage.frame(TextureCache.getFilm(artifact.imageFile(), 16, 16).get(artifact.image()));
					return bookImage;
				}
			}
		}
		return image();
	}

    @LuaInterface
    public String name() {
        return name;
    }

    @LuaInterface
    public String desc() {
        // descText(self, spell) returning a string replaces the static Info text
        // (dynamic descriptions, e.g. SummonDeathling's level-scaled summon limit)
        if (script != null && script.hasMethod("descText")) {
            LuaValue text = script.run("descText");
            if (text.isstring()) {
                return text.tojstring();
            }
        }
        return info;
    }

    public String texture() {
        return imageFile;
    }

    @LuaInterface
    public Image image() {
        val texture = TextureCache.get(texture());
        var spellImage = new Image(texture);

        spellImage.frame(TextureCache.getFilm(texture, imageSize, imageSize).get(getImage()));
        spellImage.setScale((float) 16 /imageSize);

        return spellImage;
    }

    protected int getImage() {
        if (script != null) {
            return script.runOptional("image", image, Dungeon.hero());
        }
        return image;
    }

    @LuaInterface
    public int spellCost() {
        if(spellCost==0) {
            ModError.doReport("Spell cost for "+ getEntityKind() + " must be > 1", new Exception("spell cost is 0"));
            spellCost = 1;
        }
        return spellCost;
    }

    private String getClassParam(String paramName, String defaultValue) {
        return Utils.getClassParam(getEntityKind(), paramName, defaultValue, false);
    }

    @LuaInterface
    public int level() {
        return level;
    }

    public int getLevelModifier(Char chr) {
        return chr.skillLevel() - level;
    }

    @NotNull
    @LuaInterface
    public SpellItem itemForSlot() {
        if (spellItem == null) {
            spellItem = new SpellItem() {
                @Override
                public String imageFile() {
                    return texture();
                }

                @Override
                public int image() {
                    return Spell.this.getImage();
                }

                @Override
                public Image getCustomImage() {
                    return Spell.this.image();
                }

                @Override
                public void execute(@NotNull Char hero) {
                    hero.nextAction(new UseSpell(Spell.this));
                }

                @Override
                public String name() {
                    return Spell.this.name();
                }

                @Override
                public String info() {
                    return Spell.this.desc();
                }

                public Spell spell() {
                    return Spell.this;
                }

                @Override
                public String getEntityKind() {
                    return Spell.this.getEntityKind();
                }

                @Override
                public Item quickSlotContent() {
                    if (spellCost() > 0)
                        quantity(Dungeon.hero().getSkillPoints()/spellCost());

                    quantity(1);
                    return this;
                }

                @Override
                public boolean usableByHero() {
                    if (spellCost() > 0)
                        return quantity() > 0 && canCast(Dungeon.hero(), false);
                    else
                        return canCast(Dungeon.hero(), false);
                }

                @Override
                public boolean isIdentified() {
                    return true;
                }

            };
        }
        return spellItem;
    }

    @LuaInterface
    public float getCooldownFactor(Char chr) {
        float chrCooldown = chr.spellCooldown(getEntityKind());
        if(chrCooldown > cooldown) {
            return 1;
        }
        return chrCooldown/cooldown;
    }

    @Override
    public String getEntityKind() {
        if (scriptFile != null) {
            return scriptFile;
        }
        return getClass().getSimpleName();
    }

    public abstract static class SpellItem extends Item {
            abstract public Spell spell();
    }

}