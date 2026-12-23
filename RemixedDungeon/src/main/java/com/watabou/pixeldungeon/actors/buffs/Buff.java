
package com.watabou.pixeldungeon.actors.buffs;

import static com.watabou.pixeldungeon.ui.BuffIndicator.NONE;
import static com.watabou.pixeldungeon.ui.BuffIndicator.SIZE;

import androidx.annotation.Keep;
import com.nyrds.LuaInterface;
import com.nyrds.Packable;
import com.nyrds.lua.LuaEngine;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.mechanics.LuaScript;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKind;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKindWithId;
import com.nyrds.pixeldungeon.mechanics.buffs.BuffFactory;
import com.nyrds.pixeldungeon.mechanics.spells.Spell;
import com.nyrds.pixeldungeon.utils.CharsList;
import com.nyrds.pixeldungeon.utils.ItemsList;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.platform.util.TrackedRuntimeException;
import com.nyrds.util.ModError;
import com.nyrds.util.Util;
import com.watabou.gltextures.TextureCache;
import com.watabou.noosa.Image;
import com.watabou.pixeldungeon.Assets;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.hero.Doom;
import com.watabou.pixeldungeon.items.Gold;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.items.bags.Bag;
import com.watabou.pixeldungeon.sprites.CharSprite;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Nlg;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.utils.Bundle;
import java.util.HashSet;
import java.util.Set;
import lombok.SneakyThrows;
import lombok.val;
import org.jetbrains.annotations.NotNull;
import org.luaj.vm2.LuaTable;


/**
 * Buff: plain java mechanics for its subclasses (ArtifactBuff/KindRingBuff/
 * DummyBuff), or, constructed with a kind string, a desc-driven script buff
 * (scripts/buffs/&lt;Kind&gt;.lua - the former CustomBuff, folded in here:
 * every desc kind has no java class left).
 */
public class Buff extends Actor implements NamedEntityKind, CharModifier, Doom, Nlg.Formed {

    protected final Set<String> EMPTY_STRING_SET = new HashSet<>();
    public Char target = CharsList.DUMMY;

    @Packable(defaultValue = "1")
    public int buffLevel = 1;

    @Packable(defaultValue = "-1")
    public int source = -1;

    // desc-kind plumbing (null for plain java subclass instances)
    @Packable
    public String scriptFile;

    private String name;
    private String desc;

    private int icon;

    private LuaScript script;

    @Keep
    public Buff() {
    }

    public Buff(String scriptFile) {
        initFromFile(scriptFile);
    }

    private void initFromFile(String scriptFile) {
        try {
            this.scriptFile = scriptFile;

            if(Util.isDebug()) {
                GLog.debug("Loading buff %s", scriptFile);
            }

            script = new LuaScript("scripts/buffs/" + scriptFile, this);
            script.asInstance();

            LuaTable Desc = script.run("buffDesc").checktable();

            icon = Desc.rawget("icon").checkint();
            name = StringsManager.maybeId(Desc.rawget("name").checkjstring());
            desc = StringsManager.maybeId(Desc.rawget("info").checkjstring());
        } catch (Exception e){
            throw new ModError("Buff",e);
        }
    }

    @Override
    public void storeInBundle(Bundle bundle) {
        super.storeInBundle(bundle);
        if (script != null) {
            bundle.put(LuaEngine.LUA_DATA, script.run("saveData").checkjstring());
        }
    }

    @Override
    public void restoreFromBundle(Bundle bundle) {
        super.restoreFromBundle(bundle);
        if (scriptFile == null) {
            return;
        }
        initFromFile(scriptFile);

        String luaData = bundle.optString(LuaEngine.LUA_DATA,null);
        if(luaData!=null) {
            script.run("loadData",luaData);
        }
    }

    @Override
    public int icon() {
        if (script == null) {
            return NONE;
        }
        return script.runOptional("icon",icon);
    }

    @Override
    public String getEntityKind() {
        if (scriptFile != null) {
            return scriptFile;
        }
        return super.getEntityKind();
    }

    public boolean attachTo(@NotNull Char target) {
        if (script == null) {
            if (target.immunities().contains(getEntityKind())) {
                return false;
            }
            this.target = target;
            return target.add(this);
        }
        try {
            if (target.immunities().contains(getEntityKind())) {
                return false;
            }

            if (script.run("attachTo", target).checkboolean()) {
                this.target = target;
                boolean attached = target.add(this);
                if (attached && charSpriteStatus() == CharSprite.State.INVISIBLE) {
                    target.invisible++;
                }
                if (attached) {
                    script.runOptionalNoRet("attached");
                }
                return attached;
            }
            return false;
        } catch (Exception e) {
            throw new ModError("Error in "+scriptFile+" attachTo", e);
        }
    }

    public void detach() {
        if (script == null) {
            deactivateActor();
            target.remove(this);
            return;
        }
        // caveman: state-based, not history-based - a restored buff's attachTo
        // may not have run the increment branch, but the restore re-derivation
        // counts it, so the decrement must fire unconditionally (same contract
        // as java Invisibility.detach)
        if (charSpriteStatus() == CharSprite.State.INVISIBLE) {
            target.invisible--;
        }
        deactivateActor();
        target.remove(this);
        script.runOptionalNoRet("detach");
    }

    @Override
    public void act() {
        if (script != null) {
            script.runOptional("act");
            return;
        }
        deactivateActor();
    }

    public void attachVisual() {
        if (script != null) {
            script.runOptionalNoRet("attachVisual");
        }
        val charSpriteState = charSpriteStatus();
        if(charSpriteState!= CharSprite.State.NONE) {
            target.getSprite().add(charSpriteState);
        }
    }

    // java callers poking script-only state (Shadows prolong, Burning reignite)
    public void runScriptVoid(String fn, Object... args) {
        if (script != null) {
            script.runOptionalNoRet(fn, args);
        }
    }

    // hunger model bridge (scripts/buffs/Hunger.lua): fixed-arity so lua can
    // call them too; the script-less dummy (BuffFactory.hungerDummy) no-ops
    @LuaInterface
    public void satisfy(float energy) {
        if (script == null) {
            return;
        }
        script.runOptionalNoRet("satisfy", energy);
    }

    @LuaInterface
    public boolean isHungry() {
        return script != null && script.runOptional("isHungry", false);
    }

    @LuaInterface
    public boolean isStarving() {
        return script != null && script.runOptional("isStarving", false);
    }

    @LuaInterface
    public float getHungerLevel() {
        if (script == null) {
            return 0f;
        }
        return script.runOptional("getHungerLevel", 0f);
    }

    // non-varargs sibling: lua must not call varargs java methods (luaj drops
    // the trailing args) - feeds loadData with a save-data string
    // (LuaTableIO envelope, or legacy serpent text from old saves)
    public void loadScriptData(String saveStr) {
        if (script != null) {
            script.runOptionalNoRet("loadData", saveStr);
        }
    }

    public int drBonus(Char chr) {
        if (script == null) {
            return 0;
        }
        return script.runOptional("drBonus",0, chr);
    }

    public int stealthBonus(Char chr) {
        if (script == null) {
            return 0;
        }
        return script.runOptional("stealthBonus",0, chr);
    }

    public float speedMultiplier(Char chr) {
        if (script == null) {
            return 1;
        }
        return script.runOptional("speedMultiplier",1.f, chr);
    }

    @Override
    public float hasteLevel(Char chr) {
        if (script == null) {
            return 0;
        }
        return script.runOptional("hasteLevel",0, chr);
    }

    public int defenceProc(Char defender, Char enemy, int damage) {
        if (script == null) {
            return damage;
        }
        return script.runOptional("defenceProc", damage, enemy, damage);
    }

    @Override
    public int attackProc(Char attacker, Char defender, int damage) {
        if (script == null) {
            return damage;
        }
        return script.runOptional("attackProc", damage, defender, damage);
    }

    @Override
    public int charGotDamage(int damage, NamedEntityKind src, Char target) {
        if (script == null) {
            return damage;
        }
        return  script.runOptional("damage",damage, damage, src);
    }

    @Override
    public int regenerationBonus(Char chr) {
        if (script == null) {
            return 0;
        }
        return script.runOptional("regenerationBonus",0, chr);
    }

    @Override
    public int manaRegenerationBonus(Char chr) {
        if (script == null) {
            return 0;
        }
        return script.runOptional("manaRegenerationBonus",0, chr);
    }

    @Override
    public void charAct(Char chr) {
        if (script != null) {
            script.runOptionalNoRet("charAct", chr);
        }
    }

    @Override
    public void spellCasted(Char caster, Spell spell) {
        if (script != null) {
            script.runOptionalNoRet("spellCasted", caster, spell);
        }
    }

    @Override
    public int dewBonus(Char chr) {
        if (script == null) {
            return 0;
        }
        return script.runOptional("dewBonus",0, chr);
    }

    @Override
    public int defenceSkillBonus(Char chr) {
        if (script == null) {
            return 0;
        }
        return script.runOptional("defenceSkillBonus",0, chr);
    }

    @Override
    public int attackSkillBonus(Char chr) {
        if (script == null) {
            return 0;
        }
        return script.runOptional("attackSkillBonus",0, chr);
    }

    @Override
    public Set<String> resistances(Char chr) {
        if (script == null) {
            return EMPTY_STRING_SET;
        }
        val table = script.runOptional("resistances", LuaEngine.emptyTable, chr);

        var ret = new HashSet<String>();

        LuaEngine.forEach(table, (key,val)->ret.add(val.checkjstring()));
        return ret;
    }

    @Override
    public Set<String> immunities(Char chr) {
        if (script == null) {
            return EMPTY_STRING_SET;
        }
        val table = script.runOptional("immunities", LuaEngine.emptyTable, chr);

        var ret = new HashSet<String>();

        LuaEngine.forEach(table, (key,val)->ret.add(val.checkjstring()));
        return ret;
    }

    public CharSprite.State charSpriteStatus() {
        if (script == null) {
            return CharSprite.State.NONE;
        }
        return CharSprite.State.valueOf(script.runOptional("charSpriteStatus",CharSprite.State.NONE.name()));
    }

    @Override
    public String name() {
        if (script == null) {
            String id = getEntityKind() + "Buff_Name";
            return StringsManager.maybeId(id);
        }
        return StringsManager.maybeId(script.runOptional("name",name));
    }

    /** The buff name in a grammatical role, see {@link Nlg.Formed}: a stored
     * {@code <Kind>Buff_Name_<Role>} wins (the same Buff suffix the name id
     * uses - a buff kind must not collide with the being kinds), then the
     * regular rules of the language. A buff goes into a sentence slot as the
     * entity, never as {@link #name()}. */
    @Override
    public String nameForm(String role) {
        return Nlg.entityForm(getEntityKind() + "Buff", name(), role, features());
    }

    /** The grammatical features words agree with, see {@link Nlg.Formed}: the
     * {@code <Kind>_Gender} of the buff kind - most buffs carry none and
     * report neuter. */
    @Override
    public Nlg.Features features() {
        return new Nlg.Features(
                Utils.genderFromString(StringsManager.getVar(getEntityKind() + "_Gender")), false, false);
    }

    @Override
    public String desc() {
        if (script == null) {
            String id = getEntityKind() + "Buff_Info";
            if(Util.isDebug()) {
                if(StringsManager.getVar(id).equals(Utils.EMPTY_STRING)) {
                    throw new TrackedRuntimeException(Utils.format("missing Buff_Info for %s", getEntityKind()));
                }
            }
            return StringsManager.maybeId(id);
        }
        return StringsManager.maybeId(script.runOptional("info", desc));
    }

    @Override
    public boolean dontPack() {
        if (script == null) {
            return super.dontPack();
        }
        return script.runOptional("dontPack", false);
    }

    @Override
    public String textureLarge() {
        if (script == null) {
            return Assets.BUFFS_LARGE;
        }
        return script.runOptional("textureLarge",Assets.BUFFS_LARGE);
    }

    @Override
    public String textureSmall() {
        if (script == null) {
            return Assets.BUFFS_SMALL;
        }
        return script.runOptional("textureSmall",Assets.BUFFS_SMALL);
    }

    @Override
    public String getEntitySystem() {
        return "buff";
    }

    @Override
    public void onHeroDeath() {
        if (script != null) {
            script.runOptionalNoRet("onHeroDeath");
        }
    }

    public Image smallIcon() {
        int icon = icon();
        if (icon != NONE) {
            return new Image(TextureCache.get(textureSmall()), SIZE, icon);
        }
        return null;
    }

    @SneakyThrows
    public static <T extends Buff> T affect(@NotNull Char target, Class<T> buffClass) {
        T buff = target.buff(buffClass);
        if (buff == null) {
            buff = buffClass.newInstance();
            buff.attachTo(target);
        } else {
            buff.buffLevel++;
        }
        return buff;
    }

    @LuaInterface
    public static Buff permanent(Char target, String buffClass) {
        Buff buff = affect(target, buffClass);
        buff.deactivateActor();
        return buff;
    }

    @LuaInterface
    public static <T extends Buff> T permanent(Char target, Class<T> buffClass) {
        T buff = affect(target, buffClass);
        buff.deactivateActor();
        return buff;
    }

    @LuaInterface
    public static Buff affect(Char target, String buffClass) {
        Buff buff = target.buff(buffClass);
        if (buff == null) {
            buff = BuffFactory.getBuffByName(buffClass);
            buff.attachTo(target);
        } else {
            buff.buffLevel++;
        }

        return buff;
    }

    @LuaInterface
    public static Buff affect(Char target, String buffClass, float duration) {
        Buff buff = affect(target,buffClass);

        buff.spend(duration);
        GLog.debug("%s cooldown %3.2f", buff.getEntityKind(), buff.cooldown());
        return buff;
    }

    @LuaInterface
    public static <T extends Buff> T affect(Char target, Class<T> buffClass, float duration) {
        T buff = affect(target, buffClass);
        buff.spend(duration);
        GLog.debug("%s cooldown %3.2f", buff.getEntityKind(), buff.cooldown());
        return buff;
    }

    @LuaInterface
    public static Buff prolong(Char target, String buffClass, float duration) {
        // caveman: reuse an existing same-kind buff like the Class overload does -
        // a fresh getBuffByName instance every call stacked duplicates (Char.add
        // does not dedup by kind and BuffIndicator draws one icon per instance)
        Buff buff = target.buff(buffClass);
        if (buff == null) {
            buff = BuffFactory.getBuffByName(buffClass);
            buff.attachTo(target);
        }
        buff.postpone(duration);
        return buff;
    }

    @LuaInterface
    public static <T extends Buff> T prolong(Char target, Class<T> buffClass, float duration) {
        T buff = affect(target, buffClass);
        buff.postpone(duration);
        return buff;
    }

    public static void detach(Buff buff) {
        if (buff != null) {
            buff.detach();
        }
    }

    @LuaInterface
    public static void detach(@NotNull Char target, String cl) {
        detach(target.buff(cl));
    }

    @LuaInterface
    public static void detach(@NotNull Char target, Class<? extends Buff> cl) {
        detach(target.buff(cl));
    }

    @LuaInterface
    public static void detachAllBySource(@NotNull Char target, NamedEntityKindWithId source) {

        if(target==null) { // mods may not honor @NotNull
            return;
        }

        var buffsToRemove = new HashSet<Buff>();
        for(Buff buff:target.buffs()) {
            if(buff.getSourceId() == source.getId()) {
                buffsToRemove.add(buff);
            }
        }

        for(Buff buff:buffsToRemove) {
            buff.detach();
        }
    }

    @LuaInterface
    public NamedEntityKindWithId getSource() {
        NamedEntityKindWithId ret = ItemsList.getById(source);
        if(ret.valid()) {
            return ret;
        }
        ret = CharsList.getById(source);
        if(ret.valid()) {
            return ret;
        }
        return ItemsList.DUMMY;
    }

    public int getSourceId() {
        return source;
    }

    @LuaInterface
    public void level(int level) {
        this.buffLevel = level;
    }

    @LuaInterface
    public int level() {
        return buffLevel;
    }

    public float durationFactor() {
        return 1;
    }

    public void applyToCarriedItems(ItemAction action) {

        if(Dungeon.isLoading()) { // already applied
            return;
        }

        int n = 1;

        if (GameLoop.getDifficulty() >= 3) {
            n = 5;
        }

        for (int i = 0; i < n; i++) {
            Item item = target.getBelongings().randomUnequipped();

            if (item == ItemsList.DUMMY || item instanceof Bag || item instanceof Gold) {
                continue;
            }

            Item srcItem = item.detach(target.getBelongings().backpack);

            if (srcItem == null) {
                EventCollector.logException(item.getEntityKind());
                continue;
            }

            item = action.act(srcItem);

            if (item == srcItem) { // item unaffected by buff
                collectOrDropItem(item);
                continue;
            }

            String actionText = null;

            if (item == null || item == ItemsList.DUMMY) {
                actionText = action.actionText(srcItem);
                action.carrierFx();
            } else {
                if (!item.equals(srcItem)) {
                    actionText = action.actionText(srcItem);
                    collectOrDropItem(item);

                    action.carrierFx();
                }
            }

            // caveman: hero-targeted freeze with no action text (non-potion item)
            // used to log a literal null into the chat
            if (actionText != null) {
                GLog.w(actionText);
            }
        }
    }

    private void collectOrDropItem(Item item) {
        if (!item.collect(target.getBelongings().backpack)) {
            item.doDrop(target);
        }
    }

    @LuaInterface
    public void setSource(@NotNull NamedEntityKindWithId source) {
        setSource(source.getId());
    }

    private void setSource(int id) {
        source = id;
    }
}
