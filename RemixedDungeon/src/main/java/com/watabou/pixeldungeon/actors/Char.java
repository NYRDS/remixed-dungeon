
package com.watabou.pixeldungeon.actors;

import static com.watabou.pixeldungeon.Dungeon.level;

import com.nyrds.LuaInterface;
import com.nyrds.Packable;
import com.nyrds.lua.LuaEngine;
import com.nyrds.lua.LuaUtils;
import com.nyrds.pixeldungeon.ai.AiState;
import com.nyrds.pixeldungeon.ai.MobAi;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.ModQuirks;
import com.nyrds.pixeldungeon.items.ItemOwner;
import com.nyrds.pixeldungeon.items.Treasury;
import com.nyrds.pixeldungeon.items.artifacts.IActingItem;
import com.nyrds.pixeldungeon.levels.objects.LevelObject;
import com.nyrds.pixeldungeon.levels.objects.Presser;
import com.nyrds.pixeldungeon.mechanics.HasPositionOnLevel;
import com.nyrds.pixeldungeon.mechanics.LevelHelpers;
import com.nyrds.pixeldungeon.mechanics.LuaScript;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKind;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKindWithId;
import com.nyrds.pixeldungeon.mechanics.buffs.BuffFactory;
import com.nyrds.pixeldungeon.mechanics.spells.Spell;
import com.nyrds.pixeldungeon.ml.BuildConfig;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.ml.actions.CharAction;
import com.nyrds.pixeldungeon.ml.actions.Move;
import com.nyrds.pixeldungeon.utils.CharsList;
import com.nyrds.pixeldungeon.utils.EntityIdSource;
import com.nyrds.pixeldungeon.utils.ItemsList;
import com.nyrds.pixeldungeon.utils.Position;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.audio.Sample;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.platform.util.TrackedRuntimeException;
import com.nyrds.util.JsonHelper;
import com.nyrds.util.Scrambler;
import com.nyrds.util.Util;
import com.watabou.pixeldungeon.Assets;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.Facilitations;
import com.watabou.pixeldungeon.ResultDescriptions;
import com.watabou.pixeldungeon.actors.buffs.Buff;
import com.watabou.pixeldungeon.actors.buffs.BuffCallback;
import com.watabou.pixeldungeon.actors.hero.Belongings;
import com.watabou.pixeldungeon.actors.hero.Doom;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.actors.hero.HeroClass;
import com.watabou.pixeldungeon.actors.hero.HeroSubClass;
import com.watabou.pixeldungeon.actors.mobs.Fraction;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.actors.mobs.WalkingType;
import com.watabou.pixeldungeon.effects.Flare;
import com.watabou.pixeldungeon.effects.Speck;
import com.watabou.pixeldungeon.items.EquipableItem;
import com.watabou.pixeldungeon.items.Gold;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.items.weapon.Enchantment;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.levels.Terrain;
import com.watabou.pixeldungeon.levels.features.Door;
import com.watabou.pixeldungeon.mechanics.Ballistica;
import com.watabou.pixeldungeon.mechanics.ShadowCaster;
import com.watabou.pixeldungeon.scenes.CellSelector;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.scenes.InterlevelScene;
import com.watabou.pixeldungeon.sprites.CharSprite;
import com.watabou.pixeldungeon.sprites.DummySprite;
import com.watabou.pixeldungeon.sprites.Glowing;
import com.watabou.pixeldungeon.ui.QuickSlot;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Nlg;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.pixeldungeon.windows.WndBag;
import com.watabou.utils.Bundle;
import com.watabou.utils.Callback;
import com.watabou.utils.Random;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.Getter;
import lombok.Setter;
import lombok.val;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.TestOnly;
import org.json.JSONObject;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;


public abstract class Char extends Actor implements HasPositionOnLevel, Presser, ItemOwner, NamedEntityKindWithId, Nlg.Formed, Doom {

    public static final String IMMUNITIES = "immunities";
    public static final String RESISTANCES = "resistances";
    public static final String LEVEL = "lvl";
    private static final String DEFAULT_MOB_SCRIPT = "scripts/mobs/Dummy";
    static private final Map<String, JSONObject> defMap = new HashMap<>();
    public EquipableItem rangedWeapon = ItemsList.DUMMY;

    public CharAction lastAction = null;
    @Packable(defaultValue = "false")
    public boolean enemySeen;

    // caveman: quest/script mobs (chess pieces) must not be resurrected by
    // BlackSkull or raisable by RaiseDead - breaks scripted boards
    @Packable(defaultValue = "false")
    public boolean noResurrection = false;
    @Packable(defaultValue = "-1")//EntityIdSource.INVALID_ID
    public int enemyId = EntityIdSource.INVALID_ID;

    @Getter
    @Packable(defaultValue = "0")
    public int expForLevelUp = 0;

    protected LuaScript script;
    protected int baseStr = 10;
    protected int attackRange = 1;


    @Packable(defaultValue = "-1")//Level.INVALID_CELL
    @LuaInterface
    @Setter
    @Getter
    public int target = Level.INVALID_CELL;

    @NotNull
    protected ArrayList<Char> visibleEnemies = new ArrayList<>();
    protected AiState state = MobAi.getStateByTag("Sleeping");

    @Setter
    private Belongings belongings;

    @Packable(defaultValue = "-1")//EntityIdSource.INVALID_ID
    public int owner = EntityIdSource.INVALID_ID;

    // True while this char is being deserialized from a Bundle (save load OR clone via makeClone).
    // Suppresses buff side-effects that should only fire when a buff is freshly applied — e.g. a
    // restored Burning buff must not immediately deal "catch fire" damage. Without this, a split
    // clone took burn damage mid-construction, waking it and triggering seekRevenge->friendly on a
    // half-initialized owner chain. Transient: never persisted.
    public transient boolean restoringFromBundle = false;

    // One death per Char: set by the guarded die() wrapper, cleared by Hero's
    // resurrection exits (dew vial, LICH sub-class, ankh via resurrect()). A re-entrant
    // die() while the death flow is still running - another mob's wipe hook or a mod
    // script killing a char that is mid-die and still in level().mobs - is a no-op.
    // Transient: never persisted; a saved game never carries a half-finished death.
    protected transient boolean dying = false;

    @Packable(defaultValue = "-1")//Level.INVALID_CELL
    @Getter
    public int pos = Level.INVALID_CELL;

    @Packable(defaultValue = "0")
    public int layersMask = 0;

    transient private int prevPos = Level.INVALID_CELL;

    @Packable(defaultValue = "-1")//EntityIdSource.INVALID_ID
    public int id = EntityIdSource.INVALID_ID;

    protected int baseAttackSkill = 0;
    protected int baseDefenseSkill = 0;

    @LuaInterface
    public void setBaseAttackSkill(int value) {
        baseAttackSkill = value;
    }

    @LuaInterface
    public void setBaseDefenseSkill(int value) {
        baseDefenseSkill = value;
    }

    @LuaInterface
    public int getBaseAttackSkill() {
        return baseAttackSkill;
    }

    @LuaInterface
    public int getBaseDefenseSkill() {
        return baseDefenseSkill;
    }

    @Setter
    public Fraction fraction = Fraction.DUNGEON;

    protected CharSprite sprite;

    @Getter
    protected WalkingType walkingType = WalkingType.NORMAL;

    private int HT;
    private int HP;

    protected float baseSpeed = 1;
    @Getter
    protected boolean movable = true;

    public boolean paralysed = false;
    public boolean pacified = false;
    protected boolean flying = false;
    public int invisible = 0;

    @LuaInterface
    public void setViewDistance(int viewDistance) {
        this.viewDistance = viewDistance;
    }

    private int viewDistance = 8;

    protected final Set<String> immunities = new HashSet<>();
    protected final Set<String> resistances = new HashSet<>();

    // insertion-ordered: deterministic buff act/detach/save order for lockstep
    protected final Set<Buff> buffs = new LinkedHashSet<>();

    // O(1) buff-kind queries (bd 4gn2): hasBuff runs per candidate per turn
    // from friendly()/AI scans; a LinkedHashSet iterator per call was the top
    // allocation site of pet-horde turns. Count-only: the kind never changes
    // after attach. buffLevel(String) still scans the snapshot (levels are
    // script-mutable mid-life), but allocation-free now.
    private final Map<String, Integer> buffKindCounts = new HashMap<>();

    // snapshot for allocation-free iteration (forEachBuff, Class queries,
    // destroy loop); rebuilt on every add/remove - the callback may detach
    // buffs, so callers iterate their own local reference
    private Buff[] buffSnapshot = new Buff[0];

    // bd 4gn2: per-actor FoV cache (Level.updateFieldOfView). Plain mobs
    // recompute the shadowcast every act even while stationary; the cache
    // skips that until an input (pos, view distance, blindness, level LOS
    // state) changes. Chars with level-state-dependent vision extensions
    // (heroes, mind vision, awareness) never enter the cache.
    private boolean[] fovCache;
    private Level fovCacheLevel;
    private int fovCachePos = -1;
    private int fovCacheViewDistance = -1;
    private boolean fovCacheBlind;
    private long fovCacheLosVersion;

    private Map<String, Number> spellsUsage = new HashMap<>();

    @LuaInterface
    @Setter
    @Getter
    private CharAction curAction = null;

    private int lvl = Scrambler.scramble(1);
    private int magicLvl = Scrambler.scramble(1);
    private float lightness = 0.5f;
    private int glowColor = 0;
    private float glowPeriod = 0.0f;

    @Packable(defaultValue = "false")
    public boolean undead;

    // born undead (skeleton, wight, json-authored) vs artificially raised - moonlight cures only the latter
    @Packable(defaultValue = "false")
    public boolean naturalUndead;

    @Packable(defaultValue = "false")
    public boolean demon;

    @Getter
    private int buffsUpdatedCount;

    public Char() {
        fillMobStats(false);
    }

    protected void fillMobStats(boolean b) {
    }

    @LuaInterface
    public boolean canSpawnAt(Level level, int cell) {
        boolean ret = walkingType.canSpawnAt(level, cell)
                && level.map[cell] != Terrain.ENTRANCE;
        GLog.debug("%s %d %b", getEntityKind(), cell, ret);
        return ret;
    }

    @LuaInterface
    public int respawnCell(Level level) {
        return walkingType.respawnCell(level);
    }

    public void spendAndNext(float time) {
        spend(time);
        next();
    }

    private boolean checkEnemyVisibility(ArrayList<Char> visible, Char m) {
        if (level.fieldOfView[m.getPos()] && !m.friendly(this) && m.invisible <= 0) {
            visible.add(m);
            if (!visibleEnemies.contains(m)) {
                return true;
            }
        }
        return false;
    }

    public boolean checkVisibleEnemies() {
        ArrayList<Char> visible = new ArrayList<>();
        Level level = level();

        boolean newMob = false;

        if (checkEnemyVisibility(visible, Dungeon.hero())) {
            newMob = true;
        }

        for (Mob m : level.mobs) {
            if (m == this) {
                continue;
            }

            if (checkEnemyVisibility(visible, m)) {
                newMob = true;
            }
        }

        visibleEnemies = visible;

        return newMob;
    }

    @Override
    protected void checkedAct(){
        if(BuildConfig.DEBUG) {
            resetSpendTrace();
        }
        final var preActAction = getCurAction();
        act();
        if(BuildConfig.DEBUG) {
            reportDoubleSpendIfNew(getEntityKind());
            GLog.debug("%s consumed %3.2f time in act", getEntityKind(), time - prevTime);
            GLog.debug("%s State: %s Action(pre=%s, post=%s)", getEntityKind(), getState().getTag(), preActAction, getCurAction());

            // caveman: hero with no action after act is waiting for player input -
            // legal zero-time act. hero that HAD an action and spent nothing is a bug.
            if (time == prevTime && isAlive() && !(this instanceof Hero && getCurAction() == null)) {
                throw new TrackedRuntimeException(Utils.format("%s consume no time in act [state=%s action(pre=%s, post=%s)]",
                        getEntityKind(), getState().getTag(), preActAction, getCurAction()));
            }
        }
    }

    @Override
    public void act() {
        if (prevTime < time) {
            prevTime = time;

            level().updateFieldOfView(this);
            checkVisibleEnemies();

            getScript().runOptional("onAct");

            forEachBuff(b -> b.charAct(this));

            for (Item item : getBelongings()) {
                item.charAct();
            }

            if (getBelongings().encumbranceCheck().valid()) {
                Buff.permanent(this, "Encumbrance");
            } else {
                Buff.detach(this, "Encumbrance");
            }
        }
    }

    private static final String TAG_HP = "HP";
    private static final String TAG_HT = "HT";
    private static final String BASE_STR = "baseStr";
    private static final String BUFFS = "buffs";
    private static final String SPELLS_USAGE = "spells_usage";

    @LuaInterface
    public int getOwnerPos() {
        return getOwner().getPos();
    }

    @Override
    public void storeInBundle(Bundle bundle) {
        getId(); // Ensure id
        super.storeInBundle(bundle);

        bundle.put(TAG_HP, hp());
        bundle.put(TAG_HT, ht());
        bundle.put(BASE_STR, baseStr);
        bundle.put(BUFFS, buffs);
        bundle.put(SPELLS_USAGE, spellsUsage);
        bundle.put(LEVEL, lvl());

        getBelongings().storeInBundle(bundle);

        bundle.put(LuaEngine.LUA_DATA, getScript().run("saveData").checkjstring());
    }

    @Override
    public void restoreFromBundle(Bundle bundle) {
        super.restoreFromBundle(bundle);

        if (id != EntityIdSource.INVALID_ID) {
            if (!CharsList.add(this, id)) {
                id = EntityIdSource.DUPLICATE_ID;
            }
        }

        if (this instanceof Hero && id == EntityIdSource.DUPLICATE_ID) { //Hack for 30.1.fix.[9,10] saves
            id = EntityIdSource.INVALID_ID;
        }

        getId(); // ensure id

        fillMobStats(true);

        hp(bundle.getInt(TAG_HP));
        ht(bundle.getInt(TAG_HT));
        // default: the ctor value (class STR()/mobsDesc/fillStats), not 10 - old
        // saves must not stomp explicit mob STR
        baseStr = bundle.optInt(BASE_STR, baseStr);
        lvl(bundle.getInt(LEVEL));

        restoringFromBundle = true;
        try {
            for (Buff b : bundle.getCollection(BUFFS, Buff.class)) {
                b.attachTo(this);
            }
        } finally {
            restoringFromBundle = false;
        }

        // caveman: the invisibility counter is maintained by attach/detach only -
        // re-derive it from the restored buff set so a mid-session desync can't
        // leak into the save and expose the hero to mobs on the next load
        invisible = invisibilitySources();

        spellsUsage = bundle.getMap(SPELLS_USAGE);

        setupCharData();

        getBelongings().restoreFromBundle(bundle);

        //pre 32 save compatibility
        expForLevelUp = bundle.optInt("exp", expForLevelUp);


        String luaData = bundle.optString(LuaEngine.LUA_DATA, null);
        if (luaData != null) {
            getScript().run("loadData", luaData);
        }
        getScript().run("fillStats");

        setUndead(undead);
    }

    // caveman: functional invisibility sources - on master every invisibility
    // is a lua buff (Invisibility/Shadows/Cloak), each wearing the INVISIBLE
    // sprite state, so counting INVISIBLE sprite states over all buffs is the
    // full set (script-less buffs report NONE)
    private int invisibilitySources() {
        int n = 0;
        for (Buff b : buffs()) {
            if (b.charSpriteStatus() == CharSprite.State.INVISIBLE) {
                n++;
            }
        }
        return n;
    }

    private String getClassParam(String paramName, String defaultValue, boolean warnIfAbsent) {
        return Utils.getClassParam(getEntityKind(), paramName, defaultValue, warnIfAbsent);
    }

    protected void setupCharData() {
        ///freshly created char or pre 28.6 save
        getId();

        if (getOwnerId() < 0) { //fix pre 29.4.fix.6 saves
            setOwnerId(id);
        }

        setBelongings(new Belongings(this));
    }

    @LuaInterface
    public void yell(int str) {
        GLog.n(StringsManager.getVar(R.string.Mob_Yell), this, StringsManager.getVar(str));
    }


    @LuaInterface
    public void yell(String str) {
        GLog.n(StringsManager.getVar(R.string.Mob_Yell), this, StringsManager.maybeId(str));
    }

    @LuaInterface
    public void say(String str) {
        GLog.i(StringsManager.getVar(R.string.Mob_Yell), this, StringsManager.maybeId(str));
    }

    @LuaInterface
    public void yell(String str, int index) {
        GLog.n(StringsManager.getVar(R.string.Mob_Yell), this, StringsManager.maybeId(str, index));
    }

    @LuaInterface
    public void say(String str, int index) {
        GLog.i(StringsManager.getVar(R.string.Mob_Yell), this, StringsManager.maybeId(str, index));
    }

    @LuaInterface
    public void showStatus(int color, String text) {
        getSprite().showStatus(color, text);
    }

    public void showStatus_a(int color, String text, Object... args) {
        getSprite().showStatus(color, text, args);
    }

    public boolean ignoreDr() {
        return false;
    }

    public boolean attack(@NotNull Char enemy) {

        if (enemy.invalid()) {
            EventCollector.logException(getEntityKind() + " attacking dummy enemy");
            return false;
        }

        if (!level().cellValid(enemy.getPos())) {
            EventCollector.logException(getEntityKind() + " attacking " + enemy.getEntityKind() + "on invalid cell");
            return false;
        }

        boolean visibleFight = CharUtils.isVisible(this) || CharUtils.isVisible(enemy);

        if (CharUtils.hit(this, enemy, false)) {

            if (visibleFight) {
                // bd cdpq: Nlg.msg output is resolved text - raw() skips the
                // guaranteed-miss maybeId hash of the whole message
                GLog.raw(Nlg.msg("Char_Hit", this, enemy));
            }

            int dmg = damageRoll();


            boolean isCriticalHit = checkCriticalHit(enemy);


            if (isCriticalHit) {
                dmg = (int) (dmg * 1.5f);
                enemy.getSprite().showStatus(CharSprite.NEGATIVE, "CRIT!");
            }

            int effectiveDamage = Math.max(dmg, 0);

            effectiveDamage = attackProc(enemy, effectiveDamage);
            effectiveDamage = enemy.defenseProc(this, effectiveDamage);
            enemy.damage(effectiveDamage, this);


            if (effectiveDamage > 0) {
                for (Item item : getBelongings()) {
                    if (item.isEquipped(this)) {
                        item.ownerDoesDamage(effectiveDamage);
                    }
                }

                if (ModQuirks.mobLeveling) {
                    if (this instanceof Mob) {
                        earnExp(1);
                    }
                }

            }

            if (visibleFight) {
                Sample.INSTANCE.play(Assets.SND_HIT, 1, 1, Random.Float(0.8f, 1.25f));

                final CharSprite enemySprite = enemy.getSprite();
                final CharSprite mySprite = getSprite();

                enemySprite.bloodBurstA(mySprite.center(), effectiveDamage);
                enemySprite.flash();

                if (!enemy.isAlive() && !Dungeon.isPlayerHero(enemy)) {
                    GLog.raw(Nlg.msg("Char_Defeat", this, enemy));
                }
            }


            return true;
        } else {

            if (visibleFight) {
                String defense = enemy.defenseVerb();
                enemy.showStatus(CharSprite.NEUTRAL, defense);
                if (this == Dungeon.hero()) {
                    GLog.i(StringsManager.getVar(R.string.Char_YouMissed), enemy, defense);
                } else {
                    GLog.i(StringsManager.getVar(R.string.Char_SmbMissed), enemy, defense, this);
                }

                Sample.INSTANCE.play(Assets.SND_MISS);
            }
            return false;
        }
    }

    public boolean shoot(Char enemy, EquipableItem wep) {

        rangedWeapon = wep;

        boolean result = attack(enemy);
        rangedWeapon = ItemsList.DUMMY;

        return result;
    }

    public boolean bowEquipped() {
        return EquipableItem.isBowKind(getItemFromSlot(Belongings.Slot.WEAPON));
    }

    @LuaInterface
    public int attackSkill(Char target) {

        int[] bf = {0};
        forEachBuff(b -> bf[0] += b.attackSkillBonus(this));

        int bonus = bf[0];

        float accuracy = (float) Math.pow(1.4, bonus);

        if (target == null) { // Mainly to mask bug in Remixed RPG
            target = CharsList.DUMMY;
        }

        if (rangedWeapon.valid() && level().distance(getPos(), target.getPos()) == 1) {
            accuracy *= 0.5f;
        }

        float mainAccuracyFactor = getActiveWeapon().accuracyFactor(this);
        float secondaryAccuracyFactor = getSecondaryWeapon().accuracyFactor(this);

        float skillFactor = Utils.min(20f, mainAccuracyFactor, secondaryAccuracyFactor);

        int aSkill = (int) ((baseAttackSkill + lvl()) * accuracy * skillFactor);

        GLog.debug("%s attacking %s with factor %2.2f, resulting skill %d", getEntityKind(), target.getEntityKind(), skillFactor, aSkill);

        return aSkill;
    }

    @LuaInterface
    public int defenseSkill(Char enemy) {

        int defenseSkill = baseDefenseSkill + lvl();

        final int[] bf = {0};
        forEachBuff(b -> bf[0] += b.defenceSkillBonus(this));

        int bonus = bf[0];

        float evasion = (float) Math.pow(1.2, bonus);
        if (paralysed) {
            evasion /= 2;
        }

        int aEnc = getItemFromSlot(Belongings.Slot.ARMOR).requiredSTR() - effectiveSTR();

        if (aEnc > 0) {
            return (int) (defenseSkill * evasion / Math.pow(1.5, aEnc));
        } else {

            if (getHeroClass() == HeroClass.ROGUE) {

                if (getCurAction() != null && getSubClass() == HeroSubClass.FREERUNNER && !isStarving()) {
                    evasion *= 2;
                }

                return (int) ((defenseSkill - aEnc) * evasion);
            } else {
                return (int) (defenseSkill * evasion);
            }
        }
    }

    public String defenseVerb() {
        val defenceVerb = getDefenceVerb();
        if (defenceVerb != null) {
            return defenceVerb;
        }
        return Nlg.statusLabel("Char_StaDodged", getGender());
    }


    @LuaInterface
    public int defenceRoll(Char enemy) {
        if (enemy.ignoreDr()) {
            return 0;
        }

        final int[] dr = {dr()};
        forEachBuff(b -> dr[0] += b.drBonus(this));
        return Random.IntRange(0, dr[0]);
    }

    public int dr() {
        return getItemFromSlot(Belongings.Slot.ARMOR).effectiveDr();
    }


    public boolean actMeleeAttack(Char enemy) {
        if (canAttack(enemy)) {

            spend(attackDelay());

            meleeAnimated(enemy, enemy.getPos());

            return false;
        }
        return getCloserIfVisible(enemy.getPos());
    }

    // MP lockstep (bd 5mmz S2d): one melee resolution entry for hero and mob.
    // Turn-based: the attack resolves at queue time; the swing animation is
    // cosmetics and, when it plays, releases the parked actor on completion
    // (CharSprite.onComplete). Realtime keeps its legacy callback pacing.
    private void meleeAnimated(Char enemy, int enemyPos) {
        final boolean realtime = Dungeon.realtime();

        if (realtime) {
            if (Dungeon.isCellVisible(enemyPos)) {
                getSprite().attack(enemyPos);
            } else {
                onAttackComplete();
                next();
            }
            return;
        }

        final boolean animated = hasSprite() && Dungeon.isCellVisible(enemyPos);
        if (animated) {
            getSprite().attack(enemyPos);
        }
        onAttackComplete();
        if (!animated) {
            next();
        }
    }

    private Item arrowInBackpack() {
        for (Item item : getBelongings()) {
            if (EquipableItem.isArrowKind(item)) {
                return item;
            }
        }
        return null;
    }

    public boolean actBowAttack(Char enemy) {

        EquipableItem kindOfBow = getItemFromSlot(Belongings.Slot.WEAPON);

        Item arrow = getBelongings().getItem(kindOfBow.arrowType());
        if (arrow == null || arrow.quantity() == 0) {
            arrow = arrowInBackpack();
        }

        if (arrow != null && arrow.quantity() > 0) { // We have arrows!
            arrow.cast(this, enemy.getPos());
            readyAndIdle();
            return false;
        } // no arrows? Go Melee

        return actMeleeAttack(enemy);
    }

    public boolean getCloserIfVisible(int pos) {
        if (level.fieldOfView[pos] && getCloser(pos)) {
            return true;
        } else {
            readyAndIdle();
            return false;
        }
    }

    public int attackProc(@NotNull Char enemy, int damage) {
        final int[] dmg = {damage};
        forEachBuff(b -> dmg[0] = b.attackProc(this, enemy, dmg[0]));

        int d = level().distance(getPos(), enemy.getPos());

        if (d <= getActiveWeapon().range() || rangedWeapon.valid()) {
            getActiveWeapon().attackProc(this, enemy, dmg[0]);
        }

        if (d <= getSecondaryWeapon().range()) {
            getSecondaryWeapon().attackProc(this, enemy, dmg[0]);
        }

        // default onAttackProc (scripts/lib/mob.lua) returns damage unchanged
        // unless the module defines attackProc - skip the lua round trip then
        if (getScript().scriptFieldIsAbsent("attackProc")) {
            return dmg[0];
        }
        return getScript().run("onAttackProc", enemy, dmg[0]).optint(dmg[0]);
    }

    public int defenseProc(Char enemy, int baseDamage) {
        int dr = defenceRoll(enemy);

        final int[] damage = {baseDamage - dr};

        forEachBuff(b -> damage[0] = b.defenceProc(this, enemy, damage[0]));
        damage[0] = getItemFromSlot(Belongings.Slot.ARMOR).defenceProc(enemy, this, damage[0]);


        if (getOwnerId() != enemy.getId()) {
            setEnemy(enemy);
        }

        if (getScript().scriptFieldIsAbsent("defenceProc")) {
            return damage[0];
        }
        return getScript().run("onDefenceProc", enemy, damage[0]).optint(damage[0]);

    }

    @LuaInterface
    @NotNull
    public EquipableItem getActiveWeapon() {
        if (rangedWeapon.valid()) {
            return rangedWeapon;
        }

        return getItemFromSlot(Belongings.Slot.WEAPON);
    }

    @LuaInterface
    @NotNull
    public EquipableItem getSecondaryWeapon() {
        EquipableItem leftItem = getItemFromSlot(Belongings.Slot.LEFT_HAND);

        if (leftItem.goodForMelee()) {
            return leftItem;
        }

        return ItemsList.DUMMY;
    }

    @Override
    public int priceSell(Item item) {
        return getScript().run("priceSell", item, item.price() * 5 * (Dungeon.depth / 5 + 1)).toint();
    }

    public int damageRoll() {
        int dmg = effectiveSTR() > 10 ? Random.IntRange(1, effectiveSTR() - 9) : 1;

        dmg += getActiveWeapon().damageRoll(this);

        if (!rangedWeapon.valid()) {
            dmg += getSecondaryWeapon().damageRoll(this);
        }

        return dmg;
    }

    @LuaInterface
    public float speed() {
        final float[] speed = {baseSpeed};
        forEachBuff(b -> speed[0] *= b.speedMultiplier(this));

        // armor overload slows every carrier, pets included (same term as in defenseSkill)
        int aEnc = getItemFromSlot(Belongings.Slot.ARMOR).requiredSTR() - effectiveSTR();
        if (aEnc > 0) {
            speed[0] *= (float) Math.pow(1.3, -aEnc);
        }

        return speed[0];
    }

    @LuaInterface
    public void heal(int heal) {
        heal(heal, CharsList.DUMMY, false);
    }

    @LuaInterface
    public void heal(int heal, @NotNull NamedEntityKind src) {
        heal(heal, src, false);
    }

    @LuaInterface
    public void heal(int heal, @NotNull NamedEntityKind src, boolean noAnim) {
        if (!isAlive()) {
            return;
        }

        heal = resist(heal, src);
        heal = Math.min(ht() - hp(), heal);

        if (heal <= 0) {
            return;
        }

        if (Util.isDebug()) {
            GLog.i("%s <- heal %d (%s)", getEntityKind(), heal, src.getEntityKind());
        }

        hp(hp() + heal);

        if (!noAnim && hasSprite()) {
            getSprite().emitter().burst(Speck.factory(Speck.HEALING), Math.max(1, heal * 5 / ht()));
        }
    }

    @LuaInterface
    public void damage(int dmg, @NotNull NamedEntityKind src) {

        GLog.debug("%s: <- %d dmg from %s", getEntityKind(), dmg, src.getEntityKind());

        if (!isAlive()) {
            return;
        }

        // numeric script return replaces the incoming damage (pre-buff/pre-resist,
        // where a java damage() override would have shifted it); nil/boolean ignored
        LuaValue scriptedDamage = getScript().run("onDamage", dmg, src);
        if (scriptedDamage.isnumber()) {
            dmg = scriptedDamage.toint();
        }
        getState().gotDamage(this, src, dmg);

        final int[] dmg_ = {dmg};
        forEachBuff(b -> dmg_[0] = b.charGotDamage(dmg_[0], src, this));
        dmg = dmg_[0];

        dmg = resist(dmg, src);

        if (dmg <= 0) {
            GLog.debug("Resisted!!!", getEntityKind(), dmg, src.getEntityKind());
            return;
        }

        hp(hp() - dmg);

        if (hp() > 0) {
            final int appliedDmg = dmg;
            forEachBuff(b -> b.afterDamage(appliedDmg, src, this));
        }

        getSprite().showStatus(hp() > ht() / 2 ?
                        CharSprite.WARNING :
                        CharSprite.NEGATIVE,
                Integer.toString(dmg));

        if (hp() <= 0) {
            die(src);
        }
    }

    private int resist(int dmg, @NotNull NamedEntityKind src) {
        String srcName = src.getEntityKind();
        if (immunities().contains(srcName)) {
            dmg = 0;
        } else if (resistances().contains(srcName)) {
            dmg = Random.IntRange(0, dmg);
        }
        return dmg;
    }

    public void destroy() {
        getScript().runOptional("onDestroy");
        hp(0);
        Actor.remove(this);

        for (Buff buff : buffSnapshot) {
            buff.detach();
        }

        Actor.freeCell(this);
        CharsList.destroy(getId());
    }

    //Compatibility fix for Epic
    @LuaInterface
    public void die() {
        die(CharsList.DUMMY);
    }

    // Guarded entry: every death routes through here (damage(), Chasm, debug endpoints,
    // lua scripts, Mob.remove). Subclasses implement dieInternal; the no-arg Epic shim
    // and the re-entrancy invariant live only in this wrapper.
    @LuaInterface
    public void die(@NotNull NamedEntityKind cause) {
        if (dying) {
            return; // already mid-die (or dead): a wipe hook killing a corpse must not re-run the flow
        }
        dying = true;
        dieInternal(cause);
    }

    protected void dieInternal(@NotNull NamedEntityKind cause) {

        getState().onDie(this);

        if (cause == null) {
            cause = CharsList.DUMMY; //Mods may and will misbehave
            EventCollector.logException("null_death_cause");
        }

        getScript().run("onDie", cause);

        Level level = level();

        // death visuals only when a sprite exists; headless (and any scene
        // still building) has none - getSprite() would throw "scene not ready"
        if (level.cellValid(getPos()) && sprite != null) {
            if (level.pit[getPos()]) {
                sprite.fall();
            } else {
                sprite.die();
            }
        }
        destroy();
    }

    public boolean isAlive() {
        return valid() && hp() > 0;
    }

    protected float _attackDelay() {
        return 1.f;
    }

    @LuaInterface
    public float attackDelay() {
        float mainDelayFactor = getActiveWeapon().attackDelayFactor(this);
        float secondaryDelayFactor = getSecondaryWeapon().attackDelayFactor(this);

        float delayFactor = Utils.max(0.05f, mainDelayFactor, secondaryDelayFactor);
        final float aDelay = _attackDelay() * delayFactor;


        GLog.debug("%s attackDelay factor %2.2f final delay %2.2f", getEntityKind(), delayFactor, aDelay);

        return aDelay;
    }


    public float timeScale() {
        final int[] bf = {0};
        forEachBuff(b -> bf[0] += b.hasteLevel(this));

        float hasteLevel = bf[0];

        return Util.clamp((float) Math.pow(1.1f, -hasteLevel), 0.25f, 4.f);
    }

    @Override
    @LuaInterface
    public void spend(float d_t) {
        // A dead/dying char never advances time. On death Belongings.dropAll() -> doDrop/doUnequip
        // calls spend per carried item, which would bill N*spend to a corpse during someone else's
        // turn (double-spend). Skipping here also avoids waste (artifact cooldowns, spell timers,
        // spend-trace recording) for a char that is about to leave the actor queue.
        if (!isAlive()) {
            return;
        }

        float scaledTime = d_t * timeScale();

        for (Item item : getBelongings()) {
            if (item instanceof IActingItem && item.isEquipped(this)) {
                ((IActingItem) item).spend(this, scaledTime);
            }
        }

        for (Map.Entry<String, Number> spell : spellsUsage.entrySet()) {
            spell.setValue(spell.getValue().floatValue() + scaledTime);
        }

        super.spend(scaledTime);

        QuickSlot.refresh(this);

        if (getCurAction() != null && Util.isDebug()) {
            // bd cdpq: the arg was built before GLog.debug's own debug check -
            // release builds paid CharAction.toString (tileName + 2x findChar +
            // heap lookups) per spend for a log line that never prints
            GLog.debug("%s", getCurAction().toString());
        }
    }

    public Set<Buff> buffs() {
        return buffs;
    }

    @SuppressWarnings("unchecked")
    public <T extends Buff> HashSet<T> buffs(Class<T> c) {
        HashSet<T> filtered = new HashSet<>();
        for (Buff b : buffs) {
            if (c.isInstance(b)) {
                filtered.add((T) b);
            }
        }
        return filtered;
    }

    @SuppressWarnings("unchecked")
    public <T extends Buff> T buff(Class<T> c) {
        for (Buff b : buffs) {
            if (c.isInstance(b)) {
                return (T) b;
            }
        }
        return null;
    }


    @LuaInterface
    public Buff buff(String buffName) {
        for (Buff b : buffs) {
            if (buffName.equals(b.getEntityKind())) {
                return b;
            }
        }
        return null;
    }

    @LuaInterface
    public boolean hasBuff(String buffName) {
        Integer count = buffKindCounts.get(buffName);
        return count != null && count > 0;
    }

    @LuaInterface
    public int buffLevel(String buffName) {
        int level = 0;
        for (Buff b : buffSnapshot) {
            if (buffName.equals(b.getEntityKind())) {
                level += b.level();
            }
        }
        return level;
    }

    @Deprecated
    public int buffLevel(Class<? extends Buff> c) {
        int level = 0;
        for (Buff b : buffSnapshot) {
            if (c.isInstance(b)) {
                level += b.level();
            }
        }
        return level;
    }

    @Deprecated
    public boolean hasBuff(Class<? extends Buff> c) {
        for (Buff b : buffSnapshot) {
            if (c.isInstance(b)) {
                return true;
            }
        }
        return false;
    }

    public void nextAction(CharAction action) {
        setCurAction(action);

        if (getCurAction() instanceof Move) {
            lastAction = null;
        }
        next();

        if (Util.isDebug()) {
            GLog.debug("action: %s", getCurAction().toString());
        }
        getControlTarget().setCurAction(getCurAction());
    }

    public boolean add(Buff buff) {
        if (!isAlive()) {
            return false;
        }

        // data-defined mobs: script handled the buff entirely (e.g. elemental
        // Burning-heal/Frost-damage reactions) - base attach is skipped
        if (getScript().runOptional("onAddBuff", false, buff)) {
            return false;
        }

        //GLog.debug("%s (%s) added to %s", buff.getEntityKind(), buff.getSource().getEntityKind(), getEntityKind());

        if (!Dungeon.isLoading() && !restoringFromBundle) {
            if (BuffFactory.BURNING.equals(buff.getEntityKind())) {
                damage(Random.NormalIntRange(1, ht() / 8), buff);
            }
        }

        // caveman: the index tracks the SET mutation, not the call - attach and
        // detach are both idempotent re-entry safe (Buff.detach may fire twice:
        // self-detach then the destroy loop), the old plain buffs.remove was a
        // no-op then and the index must no-op too (bd 4gn2 twin-divergence fix)
        boolean added = buffs.add(buff);
        Actor.add(buff);

        if (added) {
            indexBuff(buff, 1);
        }

        buffsUpdatedCount++;

        if (!isOnStage()) {
            return true;
        }

        // caveman: char outside field of view shows buff particles to player -
        // emitters draw in own pass, sprite visibility does not stop them
        if (Dungeon.isCellVisible(getPos())) {
            buff.attachVisual();
        }
        return true;
    }

    public void remove(@Nullable Buff buff) {
        final boolean removed = buff != null && buffs.remove(buff);
        if (removed) {
            indexBuff(buff, -1);
        }
        Actor.remove(buff);

        if (buff != null) {
            buffsUpdatedCount++;
            GLog.debug("%s removed from %s", buff.getEntityKind(), getEntityKind());
        }

        if (buff != null && sprite != null) {
            sprite.remove(buff.charSpriteStatus());
        }
    }

    @NotNull
    public Buff hunger() {
        if (!(this instanceof Hero)) { //fix it later
            return BuffFactory.hungerDummy();
        }

        if (!isAlive() || Dungeon.isFacilitated(Facilitations.NO_HUNGER)) {
            return BuffFactory.hungerDummy();
        }

        Buff hunger = buff(BuffFactory.HUNGER);

        if (hunger == null) {
            EventCollector.logEvent("null_hunger_on_alive_char");
            hunger = Buff.affect(this, BuffFactory.HUNGER);
        }

        return hunger;
    }

    public boolean isStarving() {
        return hunger().isStarving();
    }

    public int stealth() {
        final int[] bonus = {0};

        forEachBuff(b -> bonus[0] += b.stealthBonus(this));

        return bonus[0];
    }

    public void placeTo(int cell) {
        setPos(cell);

        if (!isFlying()) {
            level().press(cell, this);
        }

        if (isFlying() && level().map[cell] == Terrain.DOOR) {
            Door.enter(getPos());
        }

        if (!Dungeon.isPlayerHero(this)) {
            getSprite().setVisible(Dungeon.isCellVisible(cell) && invisible >= 0);
        }
    }

    @LuaInterface
    public void move(int step) {
        if (!isMovable() || hasBuff(BuffFactory.ROOTS)) {
            return;
        }

        if (hasBuff(BuffFactory.VERTIGO) && level().adjacent(getPos(), step)) { //ignore vertigo when blinking or teleporting

            step = level().getEmptyCellNextTo(step);

            if (!level().cellValid(step)) { // Nowhere to move? just stay then
                return;
            }
        }

        getScript().run("onMove", step);
        getSprite().move(getPos(), step);

        placeTo(step);
    }

    public int distance(@NotNull Char other) {
        return level().distance(getPos(), other.getPos());
    }

    public void onMotionComplete() {
        next();
    }

    // MP lockstep (bd 5mmz S2d): resolution only - the attack lands HERE, in
    // queue order, never on the sprite's animation callback (wall-clock frame
    // order, machine-paced: twins diverge on slow frames). Releasing the turn
    // loop (`next()`) is the caller's business: while the swing animation
    // plays the loop stays parked and is released by CharSprite.onComplete -
    // visible pacing unchanged, computation pacing-independent.
    @LuaInterface
    public void onAttackComplete() {
        if (isAlive()) {
            Char enemy = getEnemy();

            if (enemy.valid()) {
                belongings.forEachEquipped(item -> item.preAttack(enemy));

                if (attack(enemy)) {
                    belongings.forEachEquipped(item -> item.postAttack(enemy));
                }
            }

            setCurAction(null);

            CharUtils.dispelInvisibility(this);
        }
    }

    @LuaInterface
    public void playExtra(String key) {
        if (Dungeon.isCellVisible(getPos())) {
            getSprite().playExtra(key);
        }
    }

    @LuaInterface
    public void playAttack(int cell) {
        final boolean realtime = Dungeon.realtime();

        if (Dungeon.isCellVisible(cell) && !realtime) {
            getSprite().dummyAttack(cell);
        } else {
            next();
        }
    }

    public void doAttack(Char enemy) {

        setEnemy(enemy);
        spend(attackDelay());

        final int pos = getPos();
        final int enemyPos = enemy.getPos();

        if (level().distance(pos, enemyPos) <= 1) {
            meleeAnimated(enemy, enemyPos);
        } else {
            zapAnimated(pos, enemyPos);
        }
    }

    // MP lockstep (bd 5mmz S2d): ranged resolution entry, same contract as
    // meleeAnimated - the zap lands in queue order, the animation is
    // cosmetics. Realtime keeps its legacy callback pacing.
    private void zapAnimated(int pos, int enemyPos) {
        final boolean realtime = Dungeon.realtime();

        if (realtime) {
            if (Dungeon.isPathVisible(pos, enemyPos)) {
                getSprite().zap(enemyPos);
            } else {
                onZapComplete();
            }
            return;
        }

        final boolean animated = hasSprite() && Dungeon.isPathVisible(pos, enemyPos);
        if (animated) {
            getSprite().zap(enemyPos);
        }
        onZapComplete();
        if (!animated) {
            next();
        }
    }

    public void onZapComplete() {
        next();
    }

    public void doOperate() {
        doOperate(0, getPos());
    }

    public void doOperate(float time) {
        doOperate(time, getPos());
    }

    public void doOperate(float time, int cell) {
        spend(time);
        getSprite().operate(cell);

        if (Dungeon.realtime()) {
            onOperateComplete();
        }
    }

    public void doOperate(float time, int cell, Callback onComplete) {
        spend(time);

        if (Dungeon.realtime()) {
            getSprite().operate(cell);
            onComplete.call();
        } else {
            // MP lockstep (bd cvrq): the operate settles HERE, in queue order
            // - heap.open rolls and unlocks must not wait on the animation's
            // last frame (CharSprite.onComplete operate branch). The anim is
            // release-only; without a sprite no completion ever fires, so
            // release directly. The closures end in hero.next() - a no-op
            // once current has moved on (Actor.next guards current==this).
            if (hasSprite()) {
                getSprite().operate(cell);
            }
            onComplete.call();
            if (!hasSprite()) {
                onOperateComplete();
            }
        }
    }

    public void onOperateComplete() {
        next();
    }

    public void spendGold(int spend) {
        Belongings belongings = getBelongings();

        Gold gold = belongings.getItem(Gold.class);
        if (gold != null) {
            gold.quantity(gold.quantity() - spend);
        }
    }

    public Set<String> resistances() {
        HashSet<String> ret = new HashSet<>(resistances);

        forEachBuff(b -> ret.addAll(b.resistances(this)));

        return ret;
    }

    public Set<String> immunities() {
        HashSet<String> ret = new HashSet<>(immunities);

        forEachBuff(b -> ret.addAll(b.immunities(this)));


        return ret;
    }

    public void updateSprite() {
        Level level = level();

        if (level != null && level.cellValid(getPos()) && valid()) {
            updateSprite(getSprite());
        }
    }

    private void updateSprite(CharSprite sprite) {
        if (!isOnStage()) {
            sprite = DummySprite.instance;
        } else {
            if (level().cellValid(getPos())) {
                sprite.setVisible(Dungeon.isCellVisible(getPos()) && invisible >= 0);
            } else {
                EventCollector.logException("invalid pos " + getPos() + " for:" + this + ":" + getEntityKind());
            }
        }
        GameScene.addMobSpriteDirect(this, sprite);

        if (sprite.getParent() == null) {
            String err = String.format("sprite addition failed for %s %b", getEntityKind(), GameScene.isSceneReady());
            GLog.debug(err);
        }

        sprite.link(this);
    }

    public void regenSprite() {
        if (sprite != null) {
            sprite.killAndErase();
        }
        sprite = null;
    }

//	public Group getSpriteParent() {
//		Group parent = getSprite()
//	}

    @LuaInterface
    public CharSprite getSprite() {

        if (invalid()) {
            if (Util.isDebug()) {
                throw new TrackedRuntimeException(Utils.format("Attempt to get sprite for invalid char %s, id %d", getEntityKind(), getId()));
            }
        }

        if (sprite == null) {
            if (!GameScene.mayCreateSprites()) {
                // scene still building (or headless - no sprites at all):
                // hand out the dummy instead of throwing, game logic keeps
                // running without visuals
                return DummySprite.instance;
            }
            if (isAlive()) {
                sprite = newSprite();
                sprite.lightness(lightness);
                setGlowing(glowColor, glowPeriod);
            } else {
                sprite = DummySprite.instance;
            }
        }

        if (sprite == null) {
            throw new TrackedRuntimeException("Sprite creation for: " + getEntityKind() + " failed");
        }

        sprite.layersMask = layersMask;

        if (sprite.getParent() == null) {
            updateSprite(sprite);
        }

        if (sprite.getParent() == null) {
            sprite = DummySprite.instance;
        }

        return sprite;
    }

    public boolean hasSprite() {
        return sprite != null;
    }

    public Fraction fraction() {
        return fraction;
    }

    // caveman: lua-safe neutral check. `self:fraction()` from scripts resolves
    // the public FIELD (userdata) before the method, and calling it crashes
    // with "attempt to call a userdata value" (NeutralKing damage handler).
    public boolean isNeutral() {
        return fraction == Fraction.NEUTRAL;
    }

    public int getOwnerId() {
        if (owner < 0) {
            setOwnerId(getId());
        }
        return owner;
    }

    @NotNull
    @LuaInterface
    public Char getOwner() {
        return CharsList.getById(getOwnerId());
    }

    public boolean followOnLevelChanged(InterlevelScene.Mode changeMode) {
        return false;
    }

    @LuaInterface
    public abstract CharSprite newSprite();

    @LuaInterface
    public int ht() {
        return Scrambler.descramble(HT);
    }

    @LuaInterface
    public int ht(int hT) {
        HT = Scrambler.scramble(hT);
        return hT;
    }

    @LuaInterface
    public int hp() {
        return Scrambler.descramble(HP);
    }

    @LuaInterface
    public void hp(int hP) {
        HP = Scrambler.scramble(hP);
    }

    public void _stepBack() {
        if (level().cellValid(prevPos)) {
            setPos(prevPos);
        }
    }

    public void setPos(int pos) {
        if (pos == Level.INVALID_CELL) { // level may be not yet available here
            throw new TrackedRuntimeException("Trying to set invalid pos " + pos + " for " + getEntityKind());
        }
        final int oldPos = this.pos;
        prevPos = this.pos;
        freeCell(this);
        this.pos = pos;
        occupyCell(this);
        closeDoorBehind(oldPos);
    }

    // every position change (walk, swap, blink, teleport, spawn reposition) closes
    // the door it left; runs after freeCell so the mover no longer counts as
    // standing in the doorway
    private void closeDoorBehind(int oldPos) {
        if (!GameScene.isSceneReady()) {
            return;
        }
        if (level().cellValid(oldPos) && level().map[oldPos] == Terrain.OPEN_DOOR) {
            Door.leave(oldPos);
        }
    }

    @LuaInterface
    public boolean collect(@NotNull Item item) {
        item = Treasury.get().check(item);

        if (!item.collect(this)) {
            Level level = level();
            if (level != null && level.cellValid(getPos())) {
                level.animatedDrop(item, getPos());
            }
            return false;
        }
        return true;
    }

    @LuaInterface
    public void collectAnimated(@NotNull Item item) {
        collect(item);
    }

    //backward compatibility with mods
    @LuaInterface
    public int magicLvl() {
        return skillLevel();
    }

    @Override
    public boolean affectLevelObjects() {
        return true;
    }

    public boolean isFlying() {
        return !paralysed && (flying || hasBuff(BuffFactory.LEVITATION));
    }

    @LuaInterface
    public boolean isParalysed() {
        return paralysed;
    }

    public void paralyse(boolean paralysed) {
        this.paralysed = paralysed;
        if (paralysed && isOnStage()) {
            level().press(getPos(), this);
        }
    }

    public void setState(@NotNull AiState state) {
        if (!state.equals(this.state)) {
            //GLog.debug("%s now will %s, was doing %s before", getEntityKind(), this.state.getTag(), state.getTag());
            this.state = state;
        }
    }

    public void onSpawn(Level level) {
        if (!undead) {
            Buff.affect(this, BuffFactory.REGENERATION);
        }

        getScript().run("onSpawn", level);
    }

    protected JSONObject getClassDef() {
        String entityKind = getEntityKind();
        if (!defMap.containsKey(entityKind)) {
            GLog.debug("Loading mob def: " + entityKind);
            defMap.put(entityKind, JsonHelper.tryReadJsonFromAssets("mobsDesc/" + entityKind + ".json"));
        }

        return defMap.get(entityKind);
    }

    @LuaInterface
    public boolean friendly(@NotNull Char chr) {
        return friendly(chr, 0);
    }

    public boolean friendly(@NotNull Char chr, int r_level) {
        return !fraction.isEnemy(chr.fraction);
    }

    public Level level() {
        return level;
    }

    @LuaInterface
    public boolean valid() {
        return !(this instanceof DummyChar) && id > EntityIdSource.INVALID_ID;
    }

    @LuaInterface
    public boolean doStepTo(final int target) {
        int oldPos = getPos();
        spend(1 / speed());
        if (level().cellValid(target) && getCloser(target)) {

            moveSprite(oldPos, getPos());
            return true;
        }
        return false;
    }

    @LuaInterface
    public boolean doStepFrom(final int target) {
        int oldPos = getPos();
        spend(1 / speed());
        if (level().cellValid(target) && getFurther(target)) {
            moveSprite(oldPos, getPos());
            return true;
        }
        return false;
    }

    @LuaInterface
    public int skillLevel() {
        return Scrambler.descramble(magicLvl);
    }

    @LuaInterface
    public boolean isEnemyInFov() {
        final Char enemy = getEnemy();
        final int enemyPos = enemy.getPos();
        return enemy.valid() && enemy.isAlive() && level().cellValid(enemyPos) && level().fieldOfView[enemyPos]
                && enemy.invisible <= 0;
    }

    protected abstract void moveSprite(int oldPos, int pos);

    public int visibleEnemies() {
        return visibleEnemies.size();
    }

    public Char visibleEnemy(int index) {
        if (index >= visibleEnemies.size()) {
            return CharsList.DUMMY;
        }
        return visibleEnemies.get(index);
    }

    @NotNull
    @LuaInterface
    public Char randomEnemy() {
        if (visibleEnemies.isEmpty()) {
            return CharsList.DUMMY;
        }
        return Random.element(visibleEnemies);
    }

    @LuaInterface
    @NotNull
    public Char getNearestEnemy() {
        Char nearest = CharsList.DUMMY;
        int dist = Integer.MAX_VALUE;
        for (Char mob : visibleEnemies) {
            int mobDist = level().distance(getPos(), mob.getPos());
            if (mobDist < dist) {
                dist = mobDist;
                nearest = mob;
            }
        }
        return nearest;
    }

    public abstract boolean getCloser(final int cell, boolean ignorePets);

    public boolean getCloser(final int cell) {
        return getCloser(cell, false);
    }

    protected abstract boolean getFurther(final int cell);

    @NotNull
    @Override
    public Belongings getBelongings() {
        if (belongings == null) {
            belongings = new Belongings(this);
        }
        return belongings;
    }

    /** Returns the equipment slots available for this character type.
     * Subclasses should override to provide their slot configuration. */
    @NotNull
    public Set<Belongings.Slot> getAvailableEquipmentSlots() {
        return Collections.emptySet();
    }

    @LuaInterface
    public int gold() {
        Belongings belongings = getBelongings();
        Gold gold = belongings.getItem(Gold.class);
        if (gold != null) {
            return gold.quantity();
        }
        return 0;
    }

    public void spellCasted(Spell spell) {
        getSubClass().spellCasted(this, spell);
        getHeroClass().spellCasted(this, spell);

        forEachBuff((buff) -> buff.spellCasted(this, spell));

        spellsUsage.put(spell.getEntityKind(), 0.f);
    }

    public float spellCooldown(String spellName) {
        if (spellsUsage.containsKey(spellName)) {
            return spellsUsage.get(spellName).floatValue();
        }
        return Float.MAX_VALUE;
    }

    public void addImmunity(String namedEntity) {
        immunities.add(namedEntity);
    }

    public void addImmunity(Class<?> buffClass) {
        immunities.add(buffClass.getSimpleName());
    }

    public void addResistance(Class<?> buffClass) {
        resistances.add(buffClass.getSimpleName());
    }

    public void addResistanceKind(String kind) {
        resistances.add(kind);
    }

    public void removeImmunity(String namedEntity) {
        immunities.remove(namedEntity);
    }

    public void removeImmunity(Class<?> buffClass) {
        immunities.remove(buffClass.getSimpleName());
    }

    public void removeResistance(Class<?> buffClass) {
        resistances.remove(buffClass.getSimpleName());
    }

    @Override
    @LuaInterface
    public String getEntityKind() {
        return super.getEntityKind();
    }

    @Override
    public String getEntitySystem() {
        return "mob";
    }

    @Override
    public String name() {
        return getName();
    }

    @LuaInterface
    public boolean push(Char chr) {

        if (!isMovable()) {
            return false;
        }

        int nextCell = LevelHelpers.pushDst(chr, this, false);

        if (!level().cellValid(nextCell)) {
            return false;
        }

        LevelObject lo = level().getTopLevelObject(nextCell);

        if (lo != null && !lo.push(this)) {
            lo.bump(this);
            if (lo.nonPassable(this)) {
                return false;
            }
        }

        Char ch = Actor.findChar(nextCell);

        if (ch != null) {
            if (!ch.isMovable()) {
                return false;
            }

            if (!ch.push(this)) {
                return false;
            }
        }

        moveSprite(getPos(), nextCell);
        placeTo(nextCell);
        return true;
    }

    // bd 4gn2: keep the kind→count index and the iteration snapshot in step
    // with `buffs` - called from add/remove(Buff) only
    private void indexBuff(@NotNull Buff buff, int delta) {
        String kind = buff.getEntityKind();
        if (kind != null) {
            if (delta > 0) {
                buffKindCounts.merge(kind, 1, Integer::sum);
            } else {
                Integer count = buffKindCounts.get(kind);
                if (count == null) {
                    EventCollector.logException("buff index underflow for " + kind + " on " + getEntityKind());
                } else if (count <= 1) {
                    buffKindCounts.remove(kind);
                } else {
                    buffKindCounts.put(kind, count - 1);
                }
            }
        }
        rebuildBuffSnapshot();
    }

    private void rebuildBuffSnapshot() {
        buffSnapshot = buffs.toArray(new Buff[0]);
    }

    // bd 4gn2 FoV cache - see the field comments. Only plain sighted mobs
    // (no hero pet-extension, no mind vision / awareness level-state loops)
    // may use it; gaining one of those buffs just bypasses the cache.
    public boolean fovCacheable() {
        return !(this instanceof Hero)
                && isAlive()
                && buffLevel(BuffFactory.MIND_VISION) == 0
                && buffLevel(BuffFactory.AWARENESS) == 0;
    }

    public boolean fovCacheValid(Level level, int pos, int viewDistance, boolean blind) {
        return fovCache != null
                && fovCache.length == level.getLength()
                && fovCacheLevel == level
                && fovCachePos == pos
                && fovCacheViewDistance == viewDistance
                && fovCacheBlind == blind
                && fovCacheLosVersion == level.losVersion;
    }

    public void storeFovCache(Level level, int pos, int viewDistance, boolean blind, boolean[] fov) {
        if (fovCache == null || fovCache.length != fov.length) {
            fovCache = new boolean[fov.length];
        }
        System.arraycopy(fov, 0, fovCache, 0, fov.length);
        fovCacheLevel = level;
        fovCachePos = pos;
        fovCacheViewDistance = viewDistance;
        fovCacheBlind = blind;
        fovCacheLosVersion = level.losVersion;
    }

    public boolean[] fovCacheArray() {
        return fovCache;
    }

    public void forEachBuff(BuffCallback cb) {
        Buff[] snapshot = buffSnapshot;
        for (Buff b : snapshot) {
            cb.onBuff(b);
        }

        cb.onBuff(getHeroClass());
        cb.onBuff(getSubClass());
    }

    @LuaInterface
    public boolean swapPosition(final Char chr) {
        if (!movable) {
            return false;
        }

        if (!walkingType.canWalkOn(level(), chr.getPos())) {
            return false;
        }

        if (hasBuff(BuffFactory.ROOTS)) {
            return false;
        }

        int myPos = getPos(), chPos = chr.getPos();
        moveSprite(myPos, chPos);
        placeTo(chPos);
        ensureOpenDoor();

        chr.getSprite().move(chPos, myPos);
        chr.placeTo(myPos);
        chr.ensureOpenDoor();

        float timeToSwap = 1 / chr.speed();
        chr.spend(timeToSwap);
        spend(timeToSwap);

        return true;
    }

    protected void ensureOpenDoor() {
        if (level().map[getPos()] == Terrain.DOOR) {
            Door.enter(getPos());
        }
    }

    public boolean canBePet() {
        return false;
    }

    public boolean interact(Char chr) {

        if (getScript().run("onInteract", chr).optboolean(true)) {
            return true;
        }

        if (friendly(chr)) {
            swapPosition(chr);
            return true;
        }

        return false;
    }

    public String className() {
        return name();
    }

    @LuaInterface
    public int lvl() {
        return Scrambler.descramble(lvl);
    }

    @LuaInterface
    public void lvl(int lvl) {
        this.lvl = Scrambler.scramble(lvl);
    }

    @LuaInterface
    public HeroClass getHeroClass() {
        return HeroClass.NONE;
    }

    public HeroSubClass getSubClass() {
        return HeroSubClass.NONE;
    }

    @LuaInterface
    static public HeroSubClass getSubClassByName(String subClassName) {
        return HeroSubClass.valueOf(subClassName);
    }

    public int countPets() {
        int ret = 0;
        for (Mob mob : level().mobs) {
            if (mob.getOwnerId() == getId()) {
                ret++;
            }
        }
        return ret;
    }

    @LuaInterface
    @NotNull
    public LuaTable getPets_l() {
        ArrayList<Char> pets = new ArrayList<>();

        for (Integer id : getPets()) {
            pets.add(CharsList.getById(id));
        }

        return LuaUtils.CollectionToTable(pets);
    }

    @NotNull
    public Collection<Integer> getPets() {
        ArrayList<Integer> pets = new ArrayList<>();
        for (Mob mob : level().mobs) {
            if (mob.getOwnerId() == getId()) {
                pets.add(mob.getId());
            }
        }
        return pets;
    }

    public void releasePets() {
        for (Mob mob : level().mobs) {
            if (mob.getOwnerId() == getId()) {
                mob.releasePet();
            }
        }
    }

    @LuaInterface
    public int effectiveSTR() {
        return baseStr + lvl() / 5;
    }

    public void busy() {
    }

    @LuaInterface
    public void interrupt() {
    }

    public void itemPickedUp(Item item) {
    }

    @LuaInterface
    public void setEnemy(@NotNull Char enemy) {
        if (enemy == this) {
            EventCollector.logException(enemy.getEntityKind() + " gonna suicidal");
        }

        if (Util.isDebug()) {

            if (enemy == this) {
                //GLog.i("WTF???");
                throw new TrackedRuntimeException(enemy.getEntityKind());
            }

            if (enemyId != enemy.getId() && enemy.valid()) {
                //GLog.i("%s  my enemy is %s now ", this.getEntityKind(), enemy.getEntityKind());
            }
        }

        enemyId = enemy.getId();
    }

    @NotNull
    public Char getEnemy() {
        return CharsList.getById(enemyId);
    }

    protected void zapMiss(@NotNull Char enemy) {
        getScript().run("onZapMiss", enemy);
    }

    protected int zapProc(@NotNull Char enemy, int damage) {
        if (getScript().scriptFieldIsAbsent("zapProc")) {
            return damage;
        }
        return getScript().run("onZapProc", enemy, damage).optint(damage);
    }

    @LuaInterface
    public String getMobClassName() { //Used by some mods, such as RA
        return getEntityKind();
    }


    @LuaInterface
    public boolean isPet() { //Used by some mods, such as RA
        return false;
    }

    public abstract Char makeClone();

    public void setOwnerId(int owner) {
        this.owner = owner;
    }

    @TestOnly
    public void resetBelongings(Belongings belongings) {
        setBelongings(belongings);
        updateSprite();
    }

    public void selectCell(CellSelector.Listener listener) {
        GLog.w("select cell for %s niy.", getEntityKind());
    }

    @LuaInterface
    public int getSkillPointsMax() {
        return 10;
    }

    @LuaInterface
    public int getSkillPoints() {
        return 10;
    }

    @LuaInterface
    public void spendSkillPoints(int cost) {
    }

    @LuaInterface
    public void setSkillPoints(int i) {
    }

    @LuaInterface
    @Deprecated // keep it for old version of Remixed Additions
    public void setSoulPoints(int i) {
        setSkillPoints(i);
    }

    public boolean canAttack(@NotNull Char enemy) {
        if (enemy.invalid() || enemy.friendly(this)) {
            return false;
        }

        if (adjacent(enemy) && !meleeBlockedByCorner(enemy)) {
            return true;
        }

        var weapon = getItemFromSlot(Belongings.Slot.WEAPON);

        if (weapon.range() > 1) {
            Ballistica.cast(getPos(), enemy.getPos(), false, true);

            for (int i = 1; i <= Math.min(Ballistica.distance, weapon.range()); i++) {
                Char chr = Actor.findChar(Ballistica.trace[i]);
                if (chr == enemy) {
                    return true;
                }
            }
        }

        if (EquipableItem.isBowKind(getItemFromSlot(Belongings.Slot.WEAPON))) {
            if (arrowInBackpack() != null) {
                return enemy.getPos() == Ballistica.cast(getPos(), enemy.getPos(), false, true);
            }
        }

        return false;
    }

    /**
     * A solid corner post between diagonal neighbours blocks melee - no hitting
     * around corners (beta.10 feedback round). At diagonal distance 1 a ballistica
     * check always passes because the flanking cells are never sampled, so melee
     * needs its own corner rule. Ranged weapons and spells keep theirs.
     */
    @LuaInterface
    public boolean meleeBlockedByCorner(@NotNull Char enemy) {
        Level level = level();
        int dx = level.cellX(enemy.getPos()) - level.cellX(getPos());
        int dy = level.cellY(enemy.getPos()) - level.cellY(getPos());
        if (Math.abs(dx) != 1 || Math.abs(dy) != 1) {
            return false; // orthogonal adjacency has no corner post
        }

        int x = level.cellX(getPos());
        int y = level.cellY(getPos());

        boolean side1Open = level.cellValid(x + dx, y) && level.passable[level.cell(x + dx, y)];
        boolean side2Open = level.cellValid(x, y + dy) && level.passable[level.cell(x, y + dy)];
        return !side1Open && !side2Open;
    }

    @LuaInterface
    public void eat(Item food, float energy, String message) {
    }

    @LuaInterface
    public void setSkillLevel(int level) {
        magicLvl = Scrambler.scramble(level);
    }

    @LuaInterface
    public void skillLevelUp() {
    }


    @LuaInterface
    public void teleportTo(int newPos) {
        if (!level().cellValid(newPos)) {
            return;
        }

        CharUtils.appear(this, newPos);
        level().press(newPos, this);
    }

    @LuaInterface
    public void teleportTo(Position target) {
    }

    @Getter
    private final Map<String, String> layersOverrides = new HashMap<>();

    @LuaInterface
    public void overrideSpriteLayer(String layer, String texture) {
        layersOverrides.put(layer, texture);
    }

    public int getViewDistance() {
        int computedViewDistance = viewDistance;
        int levelViewDistance = level() != null ? level().getViewDistance() : viewDistance;

        if (hasBuff(BuffFactory.BLINDNESS)) {
            computedViewDistance = 1;
        } else {
            if (hasBuff(BuffFactory.LIGHT)) {
                computedViewDistance = Utils.max(computedViewDistance, Level.MIN_VIEW_DISTANCE + 1, levelViewDistance);
            }
        }

        return Math.min(computedViewDistance, ShadowCaster.MAX_DISTANCE);
    }

    @Override
    public boolean useBags() {
        return true;
    }

    @LuaInterface
    public boolean canStepOn() {
        return walkingType.canSpawnAt(level(), getPos());
    }

    public boolean invalid() {
        return !valid();
    }

    public void readyAndIdle() {
        // caveman: no spend here. some callers spend async (bow shot spends in
        // missile callback), auto-spend made every failed/idle act eat full tick.
        setCurAction(null);
    }

    public void clearActions() {
    }

    public void handle(int cell) {
    }

    public boolean adjacent(@NotNull HasPositionOnLevel chr) {
        return level().adjacent(getPos(), chr.getPos());
    }

    @NotNull
    public Char getControlTarget() {
        return this;
    }

    public void notice() {
        getSprite().showAlert();
    }

    @LuaInterface
    public AiState getState() {
        return MobAi.getStateByTag("Passive");
    }

    public void assignNextId() {
        id = EntityIdSource.getNextId();
        CharsList.add(this, id);
    }

    @LuaInterface
    public int getId() {
        if (id == EntityIdSource.INVALID_ID || id == EntityIdSource.DUPLICATE_ID) {
            assignNextId();
        }
        return id;
    }

    @LuaInterface
    @NotNull
    public EquipableItem getItemFromSlot(@NotNull String slot) {
        return getBelongings().getItemFromSlot(Belongings.Slot.valueOf(slot));
    }

    /**
     * Constructs (golems, statues, elementals) and non-corporeal beings have
     * nothing dissectable - Doctor harvest and BoneSaw crit drops check this.
     */
    @LuaInterface
    public boolean hasBodyParts() {
        return true;
    }

    @NotNull
    public EquipableItem getItemFromSlot(Belongings.Slot slot) {
        return getBelongings().getItemFromSlot(slot);
    }

    protected void fx(int cell, Callback callback) {
    }


    @LuaInterface
    @NotNull
    public Item getItem(String itemClass) {
        for (Item item : getBelongings()) {
            if (itemClass.equals(item.getEntityKind())) {
                return item;
            }
        }
        return ItemsList.DUMMY;
    }

    @LuaInterface
    @Deprecated
    public String description() { // Still used in Remixed Additions
        return getDescription();
    }

    public void execute(Char chr, String action) {
        CharUtils.execute(this, chr, action);
    }

    public float getAttentionFactor() {
        return 1f;
    }

    public void onActionTarget(String action, Char actor) {
    }

    @Override
    public void generateNewItem() {
    }

    @Override
    public int priceBuy(Item item) {
        return getScript().run("priceBuy", item, (item.price())).toint();
    }


    @LuaInterface
    public String getDescription() {
        // script hook first - mobs with item-dependent descriptions (statues)
        String scriptDesc = getScript().runOptional("description", "");
        if (scriptDesc != null && !scriptDesc.isEmpty()) {
            return scriptDesc;
        }

        var description = getClassParam("Desc", "missing desc", true);

        description = StringsManager.maybeId(getClassDef().optString("description", getEntityKind() + "_Desc"));

        for (Buff buff : buffs) {
            if (buff.getEntityKind().startsWith("Champion")) {
                description = Nlg.format("{0}\n\n{1}\n{2}", description,
                        StringsManager.maybeId(buff.name()), StringsManager.maybeId(buff.desc()));
            }
        }

        String levelLine = Utils.format(R.string.CharInfo_Level, lvl(), this);
        if (!Util.isDebug()) {
            return Nlg.format("{0}\n\n{1}", description, levelLine);
        }

        return Nlg.format("{0}\n\n{1}\n\n{2}", description, levelLine,
                Utils.format("id: %d owner: %d", getId(), getOwnerId()));
    }

    public void setControlTarget(Char controlTarget) {
    }

    @LuaInterface
    public Position getPosition() {
        return new Position(level().levelId, getPos());
    }

    public void resurrectAnim() {
        new Flare(8, 32).color(0xFFFF66, true).show(getSprite(), 2f);
    }

    public abstract void resurrect();

    public void resurrect(Char parent) {
    }


    public void setSubClass(HeroSubClass subClass) {
    }

    @LuaInterface
    public void setMaxSkillPoints(int points) {
    }

    @LuaInterface
    public void STR(int sTR) {
        baseStr = sTR;
    }

    public int STR() {
        return effectiveSTR();
    }

    @LuaInterface
    public void accumulateSkillPoints(int n) {
    }

    // NPC-profile chars (npc:true data mobs, java town NPCs): no context
    // actions, excluded from domination/chaos/necrotism etc.
    @LuaInterface
    public boolean isNpc() {
        return false;
    }

    @LuaInterface
    public boolean isBoss() {
        return false;
    }

    @LuaInterface
    public void detachBuff(String buffClass) {
        Buff.detach(this, buffClass);
    }

    @LuaInterface
    public int getAttackRange() {
        return Math.max(attackRange, getBelongings().getItemFromSlot(Belongings.Slot.WEAPON).range());
    }

    public void earnExp(int exp) {
        if (undead) {
            return;
        }

        this.expForLevelUp += exp;

        boolean levelUp = false;

        while (this.getExpForLevelUp() >= expToLevel()) {
            this.expForLevelUp -= expToLevel();
            lvl(lvl() + 1);

            ht((int) (ht() + GameLoop.getDifficultyFactor() * 2));
            heal(lvl(), this);

            levelUp = true;
        }

        if (levelUp) {
            getSprite().showStatus(CharSprite.POSITIVE, StringsManager.getVar(R.string.Hero_LevelUp));
        }
    }

    public int expToLevel() {
        return (int) (5 + lvl() * 5 + Math.pow(1.3, lvl()));
    }

    public boolean isReady() {
        return true;
    }

    public boolean isSpellUser() {
        return true;
    }

    public void resume() {
    }

    public void lightness(float value) {
        lightness = value;
    }

    public ArrayList<String> actions(Char hero) {
        ArrayList<String> actions = CharUtils.actions(this, hero);

        LuaValue ret = getScript().run("actionsList", hero);
        LuaEngine.forEach(ret, (key, val) -> actions.add(val.tojstring()));

        return actions;
    }

    @LuaInterface
    public int emptyCellNextTo() {
        return level().getEmptyCellNextTo(getPos());
    }


    @LuaInterface
    public void setLayersMask(int layersMask) {
        this.layersMask = layersMask;
        updateSprite();
    }

    public String getName() {
        return StringsManager.maybeId(getClassDef().optString("name", getEntityKind() + "_Name"));
    }

    public String getName_objective() {
        return StringsManager.maybeId(getClassDef().optString("name_objective", getEntityKind() + "_Name_Objective"));
    }

    /**
     * The name in a grammatical role. A stored form ({@code name_<role>} in the class def,
     * {@code <Kind>_Name_<Role>} string) wins; otherwise the regular rules of the
     * current language apply to the plain name.
     */
    @Override
    public String nameForm(String role) {
        if (role == null || role.isEmpty() || "nom".equals(role)) {
            return getName();
        }
        if ("obj".equals(role)) {
            String stored = getName_objective();
            String key = getClassDef().optString("name_objective", getEntityKind() + "_Name_Objective");
            // maybeId returns its argument when the string is absent; a value the
            // locale never wrote is the English fallback, not a stored form
            boolean missing = stored.isEmpty() || stored.equals(key)
                    || !StringsManager.hasLocalString(key);
            return missing || stored.equals(getName()) ? Nlg.inflect(getName(), role) : stored;
        }
        String own = getClassDef().optString("name_" + role);
        if (!own.isEmpty()) {
            return StringsManager.maybeId(own);
        }
        return Nlg.entityForm(getEntityKind(), getName(), role, features());
    }

    public String getDefenceVerb() {
        return Nlg.statusLabel("Char_StaDodged", getGender());
    }

    public int getGender() {
        return Utils.genderFromString(StringsManager.maybeId(getClassDef().optString("gender", getEntityKind() + "_Gender")));
    }

    /** The grammatical features words agree with (see Nlg.Formed): the gender
     * above, the class-def "number" field ("pl" - YogsTeeth is the one
     * plural-named being), never a proper name. */
    @Override
    public Nlg.Features features() {
        return new Nlg.Features(getGender(), "pl".equals(getClassDef().optString("number")), false);
    }

    public LuaScript getScript() {
        if (script == null) {
            script = new LuaScript("scripts/mobs/" + getEntityKind(), DEFAULT_MOB_SCRIPT, this);
            script.asInstance();
        }
        return script;
    }

    // generic fire-and-forget hook dispatch from java (Sheep setLifespan,
    // MirrorImage onClone): a missing handler is fine, script errors are
    // logged by the engine, never thrown. JAVA-ONLY: luaj drops trailing
    // args on annotated varargs methods, lua callers use the script table.
    public void runInScript(@NotNull String method, @Nullable Object... args) {
        getScript().runOptionalNoRet(method, args);
    }

    @LuaInterface
    public void setGlowing(int color, float period) {
        this.glowColor = color;
        this.glowPeriod = period;

        if (sprite != null) {
            if (glowPeriod > 0) {
                sprite.setGlowing(new Glowing(color, period));
            } else {
                sprite.setGlowing(Glowing.NO_GLOWING);
            }
        }
    }

    public int getSpriteLayer() {
        return 0;
    }

    @LuaInterface
    public void observe() {
    }

    public void buffsUpdated() {
        buffsUpdatedCount++;
    }

    public Item carcass() {
        return ItemsList.DUMMY;
    }

    @LuaInterface
    public boolean isMob() {
        return this instanceof Mob;
    }

    @LuaInterface
    public void setPacified(boolean value) {
        pacified = value;
    }

    @LuaInterface
    public void adjustInvisibility(int delta) {
        invisible += delta;
    }

    // lua cannot cross forEachBuff lambda bridges; sums for the regen buffs
    @LuaInterface
    public int regenerationBonusSum() {
        final int[] bonus = {0};
        forEachBuff(b -> bonus[0] += b.regenerationBonus(this));
        return bonus[0];
    }

    @LuaInterface
    public int manaRegenerationBonusSum() {
        final int[] bonus = {0};
        forEachBuff(b -> bonus[0] += b.manaRegenerationBonus(this));
        return bonus[0];
    }

    @LuaInterface
    public boolean isUndead() {
        return undead;
    }

    @LuaInterface
    public boolean isDemon() {
        return demon;
    }

    public void setUndead(boolean flag) {
        undead = flag;
        if (undead) {
            addImmunity(BuffFactory.PARALYSIS);
            addImmunity(BuffFactory.STUN);
            addImmunity("ToxicGas");
            addImmunity(BuffFactory.TERROR);
            addImmunity(Enchantment.KIND_DEATH);
            addImmunity(BuffFactory.AMOK);
            addImmunity(BuffFactory.BLINDNESS);
            addImmunity(BuffFactory.SLEEP);
            addImmunity(BuffFactory.POISON);
            addImmunity(BuffFactory.VERTIGO);
            addImmunity(BuffFactory.BLEEDING);
            addImmunity(BuffFactory.REGENERATION);

            setGlowing(0xff333333, 5f);
        } else {
            removeImmunity(BuffFactory.PARALYSIS);
            removeImmunity(BuffFactory.STUN);
            removeImmunity("ToxicGas");
            removeImmunity(BuffFactory.TERROR);
            removeImmunity(Enchantment.KIND_DEATH);
            removeImmunity(BuffFactory.AMOK);
            removeImmunity(BuffFactory.BLINDNESS);
            removeImmunity(BuffFactory.SLEEP);
            removeImmunity(BuffFactory.POISON);
            removeImmunity(BuffFactory.VERTIGO);
            removeImmunity(BuffFactory.BLEEDING);
            removeImmunity(BuffFactory.REGENERATION);

            setGlowing(0xffffffff, 0f);
        }
    }

    @LuaInterface
    public Item checkItem(String itemClass) {
        return getBelongings().checkItem(itemClass);
    }

    public void unequip(EquipableItem equipableItem) {
        getBelongings().unequip(equipableItem);
    }

    @Override
    protected void useCell() {
        if (level().cellValid(getPos())) {
            Actor.occupyCell(this);
            if (hasSprite() && !sprite.isMoving) {
                sprite.place(getPos());
            }
        }
    }

    public void onHeroDeath() {
        if (isBoss()) {
            Dungeon.fail(Utils.format(ResultDescriptions.getDescription(ResultDescriptions.Reason.BOSS), this, Dungeon.depth));
        } else {
            // the killer entity: the {0:indef}/{0:obj} role of the locale
            // template asks the stored forms and the language rules, no
            // "a/an" is welded on in code
            Dungeon.fail(Utils.format(ResultDescriptions.getDescription(ResultDescriptions.Reason.MOB),
                    this, Dungeon.depth));
        }

        GLog.raw(GLog.NEGATIVE + Nlg.msg("Char_Kill", this));
    }

    public WndBag.Mode sellMode(Char chr) {
        return (WndBag.Mode) getScript().run("_sellMode", chr).optuserdata(WndBag.Mode.class, WndBag.Mode.ALL);
    }

    public WndBag.Mode buyMode(Char chr) {
        return (WndBag.Mode) getScript().run("_buyMode", chr).optuserdata(WndBag.Mode.class, WndBag.Mode.ALL);
    }

    public void detachItemList(List<Item> itemsToRemove) {
        for (Item itemToRemove : itemsToRemove) {
            // Belongings.removeItem also handles equipped items (slots), unlike detachAll(backpack)
            getBelongings().removeItem(itemToRemove);
        }
    }

    private boolean checkCriticalHit(Char enemy) {
        int attackSkill = attackSkill(enemy);
        int defenseSkill = enemy.defenseSkill(this);

        float acuRoll = Random.Float(attackSkill);
        float defRoll = Random.Float(defenseSkill);

        return acuRoll > defRoll * 2f;
    }

}
