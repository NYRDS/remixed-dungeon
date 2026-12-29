
package com.watabou.pixeldungeon.actors.hero;

import com.nyrds.LuaInterface;
import com.nyrds.Packable;
import com.nyrds.pixeldungeon.ai.AiState;
import com.nyrds.pixeldungeon.ai.MobAi;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.levels.objects.LevelObject;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKind;
import com.nyrds.pixeldungeon.mechanics.buffs.BuffFactory;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.ml.actions.CharAction;
import com.nyrds.pixeldungeon.mobs.common.MobFactory;
import com.nyrds.pixeldungeon.utils.CharsList;
import com.nyrds.pixeldungeon.utils.EntityIdSource;
import com.nyrds.pixeldungeon.utils.ItemsList;
import com.nyrds.pixeldungeon.utils.Position;
import com.nyrds.pixeldungeon.windows.MovieRewardTask;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.audio.Sample;
import com.nyrds.platform.game.Game;
import com.nyrds.platform.game.RemixedDungeon;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.ModdingBase;
import com.nyrds.util.Scrambler;
import com.watabou.noosa.Camera;
import com.watabou.noosa.Text;
import com.watabou.pixeldungeon.Assets;
import com.watabou.pixeldungeon.Badges;
import com.watabou.pixeldungeon.Bones;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.Facilitations;
import com.watabou.pixeldungeon.Statistics;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.CharUtils;
import com.watabou.pixeldungeon.actors.buffs.Buff;
import com.watabou.pixeldungeon.actors.mobs.Fraction;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.effects.CheckedCell;
import com.watabou.pixeldungeon.effects.SpellSprite;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.levels.Terrain;
import com.watabou.pixeldungeon.levels.features.Chasm;
import com.watabou.pixeldungeon.levels.traps.TrapHelper;
import com.watabou.pixeldungeon.scenes.CellSelector;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.scenes.InterlevelScene;
import com.watabou.pixeldungeon.sprites.CharSprite;
import com.watabou.pixeldungeon.sprites.HeroSpriteDef;
import com.watabou.pixeldungeon.ui.AttackIndicator;
import com.watabou.pixeldungeon.ui.QuickSlot;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Nlg;
import com.watabou.pixeldungeon.windows.ResurrectHelper;
import com.watabou.pixeldungeon.windows.WndSaveSlotSelect;
import com.watabou.utils.Bundle;
import com.watabou.utils.Random;
import com.watabou.utils.RandomVisual;
import com.watabou.utils.SystemTime;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;


public class Hero extends Char implements Nlg.SecondPersonSubject {
    private static final String TXT_EXP = "%+dEXP";

    private static final int STARTING_STR = 10;

    private static final float TIME_TO_REST = 1f;
    private static final float TIME_TO_SEARCH = 2f;

    @Nullable
    static public Runnable doOnNextAction;

    public Set<Mob> initialAlies = new HashSet<>();

    private HeroClass heroClass = HeroClass.ROGUE;
    private HeroSubClass subClass = HeroSubClass.NONE;

    @Packable(defaultValue = "-1")//EntityIdSource.INVALID_ID
    public int controlTargetId;

    @Packable
    public static boolean movieRewardPending;

    @Packable
    public static Item movieRewardPrize = ItemsList.DUMMY;

    public boolean restoreHealth = false;

    // prompt answers for hazardous steps (pit / visible trap): per-hero game
    // state instead of the old process-global Chasm.jumpConfirmed /
    // TrapHelper.stepConfirmed statics - in lockstep (bd w78k) the answering
    // confirm-jump / confirm-trap order writes these, so a confirmation made
    // on one client is exactly the same state on every client
    private boolean jumpConfirmed = false;
    private boolean stepConfirmed = false;

    @LuaInterface
    public void setJumpConfirmed(boolean value) {
        jumpConfirmed = value;
    }

    @LuaInterface
    public boolean isJumpConfirmed() {
        return jumpConfirmed;
    }

    @LuaInterface
    public void setStepConfirmed(boolean value) {
        stepConfirmed = value;
    }

    @LuaInterface
    public boolean isStepConfirmed() {
        return stepConfirmed;
    }

    // death while set skips dew vial / lich / ankh revives (chess duel loss)
    private boolean permanentDeath;

    private float awareness;

    private int scrambledExp = Scrambler.scramble(0);
    private int sp = Scrambler.scramble(0);
    private int maxSp = Scrambler.scramble(0);

    @Packable(defaultValue = "unknown")
    public String levelId;

    @Packable
    public Position portalLevelPos;

    private int difficulty;

    public Hero() {
        super();
        setupCharData();

        fraction = Fraction.HEROES;

        STR(STARTING_STR);
        awareness = 0.1f;
        baseDefenseSkill = 5;
        baseAttackSkill = 10;

        controlTargetId = getId();
    }

    public Hero(int difficulty) {
        this();
        setDifficulty(difficulty);

        if (getDifficulty() != 0) {
            hp(ht(20));
        } else {
            hp(ht(30));
        }
        live();
    }

    public int effectiveSTR() {
        int weaknessLevel = buffLevel(BuffFactory.WEAKNESS);
        return (int) Math.max(STR() - Math.log(Math.pow(weaknessLevel + 1, RemixedDungeon.getDifficultyFactor())), 1);
    }

    public void STR(int sTR) {
        baseStr = Scrambler.scramble(sTR);
    }

    public int STR() {
        return Scrambler.descramble(baseStr);
    }

    private static final String STRENGTH = "STR";
    private static final String EXPERIENCE = "exp";
    public static final String DIFFICULTY = "difficulty";
    private static final String SP = "sp";
    private static final String MAX_SP = "maxsp";
    private static final String MAGIC_LEVEL = "magicLvl";
    private static final String AIMODE = "aiMode";
    private static final String HOSTILE = "hostile";
    private static final String TURN_OFFSET = "turnOffset";

    // default ai state of an aiMode party hero (scripts/ai/HeroParty.lua)
    public static final String HERO_AI_STATE = "HeroParty";

    // when true, this hero acts on its own while it is not the active hero
    // (fights nearby hostiles, follows the party) - suspended while the hero
    // is under player control
    private boolean aiMode = false;

    // MP step 3 (bd 5mmz): per-hero hostility, plain game state (ruled
    // 2026-12-07: a player may turn hostile at any time). State only here -
    // the set-hostile/peace orders and the friendly() dispatch change land
    // with the order log (bd 062h, vlzi step 4).
    private boolean hostile = false;

    // MP step 3 (bd 5mmz, ruled 2026-12-07): small per-hero offset drawn once
    // from the seeded stream when the hero joins the run. Not added to actor
    // time (that would reshuffle level-entry order vs the mobs); it is the
    // collision tie-break among equal-time heroes in Actor.nextActor - the
    // timeline resolves who acts first without a stable "hero 1 always wins".
    private float turnOffset = 0f;

    // called exactly where a hero joins a run (new game / companion add):
    // one draw per hero lifetime, then it rides the save
    public void initTurnOffset() {
        if (turnOffset == 0f) {
            turnOffset = Random.Float(0.01f, 0.10f);
        }
    }

    public float getTurnOffset() {
        return turnOffset;
    }

    @Override
    public void storeInBundle(Bundle bundle) {
        super.storeInBundle(bundle);

        heroClass.storeInBundle(bundle);
        subClass.storeInBundle(bundle);

        bundle.put(STRENGTH, STR());

        bundle.put(EXPERIENCE, getExpForLevelUp());
        bundle.put(DIFFICULTY, getDifficulty());


        bundle.put(SP, getSkillPoints());
        bundle.put(MAX_SP, getSkillPointsMax());

        bundle.put(MAGIC_LEVEL, skillLevel());

        bundle.put(AIMODE, aiMode);
        bundle.put(HOSTILE, hostile);
        bundle.put(TURN_OFFSET, turnOffset);
    }

    @Override
    public void restoreFromBundle(Bundle bundle) {
        super.restoreFromBundle(bundle);

        if (controlTargetId == EntityIdSource.INVALID_ID) {
            controlTargetId = getId();
        }

        setHeroClass(HeroClass.restoreFromBundle(bundle));
        setSubClass(HeroSubClass.restoreFromBundle(bundle));

        STR(bundle.getInt(STRENGTH));
        updateAwareness();

        setExp(bundle.getInt(EXPERIENCE));
        setDifficulty(bundle.optInt(DIFFICULTY, 2));

        sp = Scrambler.scramble(bundle.optInt(SP, 0));
        maxSp = Scrambler.scramble(bundle.optInt(MAX_SP, 10));

        setSkillLevel(bundle.getInt(MAGIC_LEVEL));

        aiMode = bundle.optBoolean(AIMODE, false); // saves predating aiMode stay manual
        hostile = bundle.optBoolean(HOSTILE, false); // saves predating MP are all-friendly
        turnOffset = bundle.optFloat(TURN_OFFSET, 0f); // saves predating MP tie-break by seqKey
    }

    @Override
    public int getGender() {
        return heroClass.getGender();
    }

    public String className() {
        return subClass == null || subClass == HeroSubClass.NONE ? heroClass.title() : subClass.title();
    }

    private void live() {

        Buff.affect(this, BuffFactory.MAGIC_REGENERATION);
        Buff.affect(this, BuffFactory.REGENERATION);
        if (!Dungeon.isFacilitated(Facilitations.NO_HUNGER)) {
            Buff.affect(this, BuffFactory.HUNGER);
        }
    }

    @Override
    public int defenseSkill(Char enemy) {

        float skillFactor = 1;
        if (getDifficulty() == 0) {
            skillFactor *= 1.2f;
        }

        return (int) (super.defenseSkill(enemy) * skillFactor);
    }

    @Override
    public int attackSkill(Char target) {

        float attackSkillFactor = 1;
        if (getDifficulty() == 0) {
            attackSkillFactor *= 1.2;
        }

        return (int) (super.attackSkill(target) * attackSkillFactor);
    }


    @Override
    public int dr() {
        return Math.max(getItemFromSlot(Belongings.Slot.ARMOR).effectiveDr(), 0);
    }

    @Override
    public float speed() {

        float speed = super.speed();

        int aEnc = getItemFromSlot(Belongings.Slot.ARMOR).requiredSTR() - effectiveSTR();
        if (aEnc > 0) {
            return speed;
        }

        return getHeroSprite().sprint(subClass == HeroSubClass.FREERUNNER && !isStarving()) ? 1.6f * speed : speed;
    }

    @Override
    public void act() {
        if (controlTargetId == getId()) {
            super.act();
        }

        // inactive party hero: fully passive - buffs tick on the shared
        // timeline, it never takes input and never parks the loop on ready.
        // With aiMode on it plays itself instead: runs its ai state like a mob.
        if (!Dungeon.isActiveHero(this)) {
            setCurAction(null);
            if (aiMode && !paralysed) {
                runAiStateAct();
            } else {
                spendAndNext(TICK);
            }
            return;
        }

        observe();

        if (paralysed) {
            setCurAction(null);
            spendAndNext(TICK);
            return;
        }

        if (controlTargetId != getId()) {
            setCurAction(null);
        }

        if (getCurAction() == null) {
            if (restoreHealth) {
                if (isStarving() || hp() >= ht() || level().isSafe()) {
                    restoreHealth = false;
                } else {
                    spend(TIME_TO_REST);
                    next();
                    return;
                }
            }
            // caveman: only burn tick when game keeps moving without hero input
            // (realtime mode or controlling a mob). turn-based hero waits for free.
            if (Dungeon.realtime() ||
                    (controlTargetId != getId() && getControlTarget().getCurAction() != null)) {
                    spend(TICK);
                    next();
            } else {
                readyAndIdle();
            }
            return;
        }

        SystemTime.updateLastActionTime();

        restoreHealth = false;

        GLog.debug("action: %s", getCurAction());

        // from here on the queued action is executing: a hit may interrupt the
        // rest of it (a multi-step Move)
        curActionStarted = true;

        getCurAction().act(this);
    }

    public void readyAndIdle() {
        super.readyAndIdle();

        GameScene.ready();
        getSprite().idle();
    }

    @Override
    public void interrupt() {
        if (getCurAction() != null && getCurAction().dst != getPos()) {
            lastAction = getCurAction();
        }

        setCurAction(null);
        curActionStarted = false;
    }

    @LuaInterface
    public void resume() {
        setCurAction(lastAction);
        lastAction = null;

        // a resumed action is a continuation - it may be interrupted again
        curActionStarted = true;

        getControlTarget().setCurAction(getCurAction());
        getControlTarget().act();
    }

    // queued-but-not-yet-started actions survive a hit: with attacks resolving
    // at queue time (bd 5mmz S2d) an enemy counter can land before the hero's
    // turn inside the same input window - the animation deferral used to hide
    // that, and a tap eaten by an unstarted action's interrupt is a regression.
    // A started action (the remaining steps of a Move) still interrupts.
    private boolean curActionStarted = false;

    @Override
    public void nextAction(CharAction action) {
        curActionStarted = false;
        super.nextAction(action);
    }

    public void itemPickedUp(Item item) {

        var itemText = item.name();

        if (item.announcePickUp()) {
            if ((Item.SCROLL_UPGRADE.equals(item.getEntityKind()) && item.isIdentified())
                    || (item.isPotionFamily() && Item.POTION_STRENGTH.equals(item.getEntityKind()) && item.isKnown())) {
                itemText = Text.color(item.name(), CharSprite.POSITIVE);
            }
        }

        GLog.i(StringsManager.getVar(R.string.Hero_YouNowHave), Nlg.formed(itemText));
    }

    @Override
    public Char makeClone() {
        // MirrorImage kind is lua data now (batch 17d-5): the script hook
        // snapshots combat stats and pet ownership, java captures the look
        Mob image = MobFactory.mobByName(MobFactory.MIRROR_IMAGE);
        image.runInScript("onClone", this);
        image.setHeroLook(getHeroSprite().getLayersDesc(), getHeroSprite().getDeathEffect());
        return image;
    }

    public void rest(boolean tillHealthy) {
        spendAndNext(TIME_TO_REST);
        if (!tillHealthy) {
            getSprite().showStatus(CharSprite.DEFAULT, StringsManager.getVar(R.string.Hero_Wait));
        }
        restoreHealth = tillHealthy;
    }

    @Override
    public void damage(int dmg, @NotNull NamedEntityKind src) {
        if (!isAlive()) {
            return;
        }

        restoreHealth = false;
        super.damage(dmg, src);


        setControlTarget(this);

        if (!myMove() && curActionStarted) {
            // see curActionStarted: a queued-but-unstarted action keeps its
            // turn when a counter lands first (the old animation deferral
            // guaranteed that order); only started actions interrupt
            interrupt();
        }

        for (Item item : getBelongings()) {
            if (item.isEquipped(this)) {
                if (!BuffFactory.HUNGER.equals(src.getEntityKind())) {
                    item.ownerTakesDamage(dmg);
                }
            }
        }
    }

    @Override
    public boolean checkVisibleEnemies() {
        boolean newMob = super.checkVisibleEnemies();

        if (newMob) {
            interrupt();
            restoreHealth = false;
        }

        AttackIndicator.updateState(this);
        return newMob;
    }

    @Override
    protected boolean getFurther(int cell) {
        return false;
    }

    @Override
    public void handle(int cell) {

        if (doOnNextAction != null) {
            doOnNextAction.run();
            doOnNextAction = null;
            return;
        }

        if (movieRewardPending) {
            new MovieRewardTask(true).run();
            movieRewardPending = false;
            return;
        }

        if (!isReady()) {
            return;
        }

        Level level = level();

        if (!level.cellValid(cell)) {
            return;
        }

        level.updateFieldOfView(getControlTarget());

        var action = CharUtils.actionForCell(this, cell, level);
        if (action.valid()) {
            nextAction(action);
        }
    }

    @Override
    public void earnExp(int exp) {

        this.setExp(this.getExpForLevelUp() + exp);

        showStatus_a(CharSprite.POSITIVE, TXT_EXP, exp);

        boolean levelUp = false;

        while (this.getExpForLevelUp() >= expToLevel()) {
            this.setExp(this.getExpForLevelUp() - expToLevel());
            lvl(lvl() + 1);

            EventCollector.levelUp(heroClass.name() + "_" + subClass.name(), lvl());

            ht(ht() + 5);
            heal(5, this);

            if (lvl() < 10) {
                updateAwareness();
            }

            levelUp = true;
        }

        if (levelUp) {

            GLog.p(StringsManager.getVar(R.string.Hero_NewLevel), lvl());
            getSprite().showStatus(CharSprite.POSITIVE, StringsManager.getVar(R.string.Hero_LevelUp));
            Sample.INSTANCE.play(Assets.SND_LEVELUP);

            if (getSkillPointsMax() > 0) {
                setMaxSkillPoints(getSkillPointsMax() + 1);
                accumulateSkillPoints(getSkillPointsMax() / 3);
            }

            if (lvl() % 5 == 0 && heroClass == HeroClass.GNOLL) {
                skillLevelUp();
            }

            Badges.validateLevelReached();
        }

        if (subClass == HeroSubClass.WARLOCK) {
            int value = Math.min(ht() - hp(), 1 + (Dungeon.depth - 1) / 5);
            heal(value, this);
            hunger().satisfy(10);
        }
    }

    @Override
    @LuaInterface
    public int expToLevel() {
        if (getDifficulty() != 0) {
            return 5 + lvl() * 5;
        } else {
            return 5 + lvl() * 4;
        }
    }

    void updateAwareness() {
        awareness = (float) (1 - Math.pow((heroClass == HeroClass.ROGUE ? 0.85 : 0.90), (1 + Math.min(lvl(), 9)) * 0.5));
    }

    @Override
    public boolean add(Buff buff) {
        super.add(buff);

        if (!isOnStage()) {
            return false;
        }

        switch (buff.getEntityKind()) {
            case BuffFactory.BURNING:
                GLog.w(StringsManager.getVar(R.string.Hero_StaBurning));
                interrupt();
                break;
            case BuffFactory.PARALYSIS:
                GLog.w(StringsManager.getVar(R.string.Hero_StaParalysis));
                interrupt();
                break;
            case BuffFactory.POISON:
                GLog.w(StringsManager.getVar(R.string.Hero_StaPoison));
                interrupt();
                break;
            case BuffFactory.OOZE:
                GLog.w(StringsManager.getVar(R.string.Hero_StaOoze));
                break;
            case BuffFactory.ROOTS:
                GLog.w(StringsManager.getVar(R.string.Hero_StaRoots));
                break;
            case BuffFactory.WEAKNESS:
                GLog.w(StringsManager.getVar(R.string.Hero_StaWeakness));
                break;
            case BuffFactory.BLINDNESS:
                GLog.w(StringsManager.getVar(R.string.Hero_StaBlindness));
                break;
            case BuffFactory.FURY:
                GLog.w(StringsManager.getVar(R.string.Hero_StaFury));
                getSprite().showStatus(CharSprite.POSITIVE, StringsManager.getVar(R.string.Hero_StaFurious));
                break;
            case BuffFactory.CHARM:
                GLog.w(StringsManager.getVar(R.string.Hero_StaCharm));
                break;
            case BuffFactory.CRIPPLE:
                GLog.w(StringsManager.getVar(R.string.Hero_StaCripple));
                break;
            case BuffFactory.BLEEDING:
                GLog.w(StringsManager.getVar(R.string.Hero_StaBleeding));
                break;
            case BuffFactory.VERTIGO:
                GLog.w(StringsManager.getVar(R.string.Hero_StaVertigo));
                interrupt();
                break;
        }

        return true;
    }

    @Override
    protected void dieInternal(@NotNull NamedEntityKind cause) {
        Map<String, String> deathDesc = new HashMap<>();

        deathDesc.put("class", heroClass.name());
        deathDesc.put("subClass", subClass.name());
        deathDesc.put("level", Dungeon.level.levelId);
        deathDesc.put("cause", cause.getEntityKind());
        deathDesc.put("duration", Float.toString(Statistics.duration));

        deathDesc.put("difficulty", Integer.toString(GameLoop.getDifficulty()));
        deathDesc.put("version", GameLoop.version);
        deathDesc.put("mod", ModdingBase.activeMod());
        deathDesc.put("modVersion", Integer.toString(ModdingBase.activeModVersion()));

        deathDesc.put("donation", Integer.toString(GamePreferences.supporterLevel()));
        deathDesc.put("heroLevel", Integer.toString(lvl()));
        deathDesc.put("gameId", Dungeon.gameId);


        EventCollector.logEvent("HeroDeath", deathDesc);

        clearActions();

        if (!permanentDeath && CharUtils.autoDrinkDewVial(this)) {
            dying = false; // hero stays alive - allow a later death
            resurrectAnim();
            return;
        }

        if (!permanentDeath && getSubClass() == HeroSubClass.LICH && getSkillPoints() == getSkillPointsMax()) {
            setSkillPoints(0);
            dying = false; // before the dialog: decline/abort/debug-reset must leave the hero killable
            ResurrectHelper.show(null, cause); // scripts/windows/resurrect.lua (r4)
            return;
        }

        Actor.fixTime();

        super.dieInternal(cause);

        if (permanentDeath || !CharUtils.ankhResurrect(this, cause)) {
            // party: the run ends with the LAST hero, a fallen one just drops
            // out - control passes to the next living member
            if (Dungeon.hasHeroParty()) {
                fallInParty(cause);
                return;
            }
            Dungeon.deleteGame(false);
            Hero.reallyDie(this, cause);
        }
    }

    /**
     * Runs AFTER {@link #dieInternal} (hooks, death animation and destroy
     * already happened exactly once, same as the single-hero path).
     */
    private void fallInParty(@NotNull NamedEntityKind cause) {
        // control passes to the next living member; the run ends with the LAST hero
        boolean handedOver = false;
        if (Dungeon.isActiveHero(this)) {
            for (Hero companion : Dungeon.heroes()) {
                if (companion != this && companion.isAlive()) {
                    Dungeon.setHero(companion);
                    handedOver = true;
                    break;
                }
            }
        }
        Dungeon.heroes().remove(this);

        if (!Dungeon.hero().isAlive()) {
            // last one standing fell - ordinary game over
            Actor.fixTime();
            Dungeon.deleteGame(false);
            Hero.reallyDie(this, cause);
            return;
        }

        if (handedOver) {
            Actor.fixTime();
            Dungeon.observe();
            // scene UI (toolbar, status pane, indicators) is bound to the hero it
            // was built around - rebuild it around the new one, as switchToHero does.
            // A death during scene creation lands the same way: the create in
            // progress finishes and the reset replaces it on the next frame.
            if (GameLoop.scene() instanceof GameScene) {
                GameLoop.resetScene();
            }
        }
    }

    public void clearActions() {
        setCurAction(null);
        lastAction = null;
    }

    public static void reallyDie(Hero hero, final NamedEntityKind cause) {

        if (hero.getDifficulty() < 2 && !Game.isPaused()) {
            WndSaveSlotSelect.show(false, StringsManager.getVar(R.string.Hero_AnotherTry));
            return;
        }

        hero.level().discover();

        Bones.leave(hero);

        Dungeon.observe();

        hero.getBelongings().identify();

        GameScene.gameOver();

        if (cause instanceof Doom) {
            ((Doom) cause).onHeroDeath();
        }

        Dungeon.gameOver();
    }

    @Override
    public void move(int step) {
        super.move(step);

        // perception refresh for every kind of step, in the queue: it must not
        // run from the sprite's motion-complete callback (wall-clock frame
        // order, races queued mob draws)
        refreshPerception();

        if (!isFlying()) {

            if (level().water[getPos()]) {
                Sample.INSTANCE.play(Assets.SND_WATER, 1, 1, RandomVisual.Float(0.8f, 1.25f));
            } else {
                Sample.INSTANCE.play(Assets.SND_STEP);
            }
        }
    }

    // observe + the passive search roll; every hero does it on every step
    // (aiMode companions included - ruled 2026-12-06, intended party
    // perception). Game-thread only: search draws the seeded stream
    private void refreshPerception() {
        if (Dungeon.isLoading()) {
            return;
        }
        observe();
        search(false);
    }

    @Override
    public void onMotionComplete() {
        // no game work here: this callback fires on the sprite's frame, in
        // wall-clock frame order, racing the queued mob draws and shuffling
        // the seeded stream differently on every client (twin runs diverged on
        // exactly this). Perception refresh lives in move()/getCloser.
        super.onMotionComplete();
    }

    @Override
    public void onAttackComplete() {
        super.onAttackComplete();

        AttackIndicator.target(getEnemy());
        setEnemy(CharsList.DUMMY);
    }

    @LuaInterface
    public boolean search(boolean intentional) {

        boolean smthFound = false;

        int distance = 1 + buffLevel(BuffFactory.RING_OF_DETECTION);

        float searchLevel = intentional ? (2 * awareness - awareness * awareness) : awareness;
        if (distance <= 0) {
            searchLevel /= 2 - distance;
            distance = 1;
        }

        Level level = Dungeon.level;

        int cx = level.cellX(getPos());
        int cy = level.cellY(getPos());
        int ax = cx - distance;
        if (ax < 0) {
            ax = 0;
        }
        int bx = cx + distance;
        if (bx >= level.getWidth()) {
            bx = level.getWidth() - 1;
        }
        int ay = cy - distance;
        if (ay < 0) {
            ay = 0;
        }
        int by = cy + distance;
        if (by >= level.getHeight()) {
            by = level.getHeight() - 1;
        }

        for (int y = ay; y <= by; y++) {
            for (int x = ax, p = ax + y * level.getWidth(); x <= bx; x++, p++) {

                if (Dungeon.isCellVisible(p)) {

                    if (intentional) {
                        GameScene.addToMobLayer(new CheckedCell(p));
                    }

                    if (intentional || Random.Float() < searchLevel) {

                        if (level.secret[p]) {
                            int oldValue = level.map[p];
                            GameScene.discoverTile(p);
                            level.set(p, Terrain.discover(oldValue));
                            GameScene.updateMapPair(p);
                            Item.discoverStatic(p);
                            smthFound = true;
                        }

                        LevelObject obj = level.getTopLevelObject(p);
                        if (obj != null && obj.secret()) {
                            obj.discover();
                            Item.discoverStatic(p);
                            smthFound = true;
                        }
                    }
                }
            }
        }

        if (intentional) {
            getSprite().showStatus(CharSprite.DEFAULT, StringsManager.getVar(R.string.Hero_Search));

            float time = TIME_TO_SEARCH;
            if (smthFound) {
                time = Random.Float() < searchLevel ? TIME_TO_SEARCH : TIME_TO_SEARCH * 2;
            }

            doOperate(time);
        }

        if (smthFound) {
            GLog.w(StringsManager.getVar(R.string.Hero_NoticedSmth));
            Sample.INSTANCE.play(Assets.SND_SECRET);
            interrupt();
        }

        return smthFound;
    }

    public void resurrect() {
        dying = false; // ankh path: die() set the flag, the dialog's "Yes" brings the hero back
        hp(ht());
        setExp(0);

        live();
    }

    @Override
    public Set<String> resistances() {
        Set<String> resistances = super.resistances();
        resistances.addAll(heroClass.resistances(this));
        resistances.addAll(subClass.resistances(this));
        return resistances;
    }

    @Override
    public Set<String> immunities() {
        Set<String> immunities = super.immunities();
        immunities.addAll(heroClass.immunities(this));
        immunities.addAll(subClass.immunities(this));
        return immunities;
    }

    @Override
    public String getDescription() {
        return getHeroClass().getDescription();
    }

    @Override
    public CharSprite newSprite() {
        return HeroSpriteDef.createHeroSpriteDef(this);
    }

    public HeroSpriteDef getHeroSprite() {
        return (HeroSpriteDef) getSprite();
    }

    @Override
    public CharSprite getSprite() {
        CharSprite sprite = super.getSprite();
        sprite.setVisible(true);
        return sprite;
    }

    @LuaInterface
    public int getExpForLevelUp() {
        return Scrambler.descramble(scrambledExp);
    }

    public void setExp(int exp) {
        this.scrambledExp = Scrambler.scramble(exp);
    }

    @Override
    public void eat(@NotNull Item food, float energy, String message) {
        food.consumedOneBy(this);

        hunger().satisfy(energy);

        GLog.i(message);

        if (heroClass == HeroClass.WARRIOR) {
            if (hp() < ht()) {
                heal(5, food);
            }
        } else if (heroClass == HeroClass.MAGE) {
            getBelongings().charge(false);
            Item.chargeFx(this);
        }

        doOperate(Item.TIME_TO_EAT);

        SpellSprite.show(this, SpellSprite.FOOD);
        Sample.INSTANCE.play(Assets.SND_EAT);

        Statistics.foodEaten++;
        Badges.validateFoodEaten();
    }

    @Override
    public void setControlTarget(Char controlTarget) {
        if (getControlTarget().valid()){
            if (getControlTarget() instanceof Mob) {
                Mob controlledMob = (Mob) getControlTarget();
                controlledMob.releasePet();
                controlledMob.setState(MobAi.getStateByTag("Sleeping"));
            }
            Camera.main.panFollow(controlTarget.getSprite(), 5f);
        }
        this.controlTargetId = controlTarget.getId();

    }

    @NotNull
    @Override
    public Char getControlTarget() {

        Char controlTarget = CharsList.getById(controlTargetId);
        if (controlTarget.invalid()) {
            controlTargetId = getId();
            return this;
        }

        return controlTarget;
    }

    public float getAwareness() {
        return awareness;
    }

    @Override
    public HeroClass getHeroClass() {
        return heroClass;
    }

    public void setHeroClass(HeroClass heroClass) {
        EventCollector.setSessionData("class", heroClass.name());
        this.heroClass = heroClass;
    }

    @Override
    public HeroSubClass getSubClass() {
        return subClass;
    }

    @LuaInterface
    public void setSubClass(String subClass) { //To conceal strange behavior in RemixedRPG
        EventCollector.setSessionData("subclass", subClass);
        EventCollector.logException("RemixedPRG setSubClass bug");
        try {
            setSubClass(HeroSubClass.valueOf(subClass));
        } catch (IllegalArgumentException e) {
            setSubClass(HeroSubClass.NONE);
        }
    }

    public void setSubClass(HeroSubClass subClass) {
        EventCollector.setSessionData("subClass", subClass.name());
        this.subClass = subClass;
    }

    @LuaInterface
    public void setPermanentDeath(boolean value) {
        permanentDeath = value;
    }

    @Override
    public void updateSprite() {
        super.updateSprite();
        getHeroSprite().heroUpdated(this);
        readyAndIdle();
    }

    @LuaInterface
    public void setAiMode(boolean value) {
        aiMode = value;
        if (aiMode) {
            setState(MobAi.getStateByTag(HERO_AI_STATE));
        }
    }

    @LuaInterface
    public boolean isAiMode() {
        return aiMode;
    }

    // the honest state for heroes: Char.getState() is a Passive stub (only
    // Mob overrides it with the real state), which silently routed the hero's
    // gotDamage dispatch (Char.damage) to Passive.lua's seekRevenge - every
    // hit ejected the aiMode hero from the party state. The state FIELD stays
    // authoritative here (bd 206m).
    @Override
    public AiState getState() {
        return state;
    }

    // hostility toggle: game state only until the order log lands (bd 062h) -
    // nothing in the simulation dispatch reads it yet
    @LuaInterface
    public void setHostile(boolean value) {
        hostile = value;
    }

    @LuaInterface
    public boolean isHostile() {
        return hostile;
    }

    // aiMode act: dispatch the current ai state like Mob.act does, with the
    // same no-time-spent guard - a wedged state must not stall the actor queue.
    // Reads the state FIELD: Char.getState() is a Passive stub, only Mob
    // overrides it with the real state
    private void runAiStateAct() {
        if (MobAi.getStateByTag("Sleeping").getTag().equals(state.getTag())) {
            // heroes idle in the default Sleeping state; ai mode starts at the
            // party state unless someone set a specific one via RPD.setAi
            setState(MobAi.getStateByTag(HERO_AI_STATE));
        }

        float timeBeforeAct = actorTime();
        String aiTag = state.getTag();

        for (int i = 0; i < 5; i++) {
            state.act(this);
            if (actorTime() != timeBeforeAct) {
                return;
            }
            String newTag = state.getTag();
            if (aiTag.equals(newTag)) { // decided to idle this turn
                spendAndNext(TICK);
                return;
            }
            aiTag = newTag;
        }

        EventCollector.logException(String.format(
                "hero %s really confused! ai states=%s", getEntityKind(), aiTag));
        GLog.w("Hero %s cannot decide what to do", getEntityKind());
        spendAndNext(TICK);
    }

    public boolean isReady() {
        if(Dungeon.realtime()) {
            return isAlive();
        }
        return isAlive() && myMove() && Dungeon.isActiveHero(this);
    }

    public int getDifficulty() {
        return difficulty;
    }

    public void setDifficulty(int difficulty) {
        this.difficulty = difficulty;
        GameLoop.setDifficulty(difficulty);
    }

    public void accumulateSkillPoints() {
        accumulateSkillPoints(1);
    }

    @Override
    public void accumulateSkillPoints(int n) {
        setSkillPoints(Math.min(Scrambler.descramble(sp) + n, getSkillPointsMax()));
    }

    @LuaInterface
    public int getSkillPoints() {
        return Scrambler.descramble(sp);
    }

    public int getSkillPointsMax() {
        return Scrambler.descramble(maxSp);
    }

    public void spendSkillPoints(int cost) {
        setSkillPoints(Scrambler.descramble(sp) - cost);
    }

    public boolean enoughSP(int cost) {
        return getSkillPoints() >= cost;
    }

    @LuaInterface
    public void setSkillPoints(int points) {
        sp = Scrambler.scramble(Math.max(0, Math.min(points, getSkillPointsMax())));
        QuickSlot.refresh(this);
    }

    @LuaInterface
    public void setMaxSkillPoints(int points) {
        maxSp = Scrambler.scramble(points);
    }

    private long extraAnimStallStart = 0;

    @Override
    protected boolean timeout() {
        if (SystemTime.now() - SystemTime.getLastActionTime() > Dungeon.moveTimeout()) {
            if (getSprite().isPlayingExtraAnimation()) {
                // caveman: stuck extra animation (mod lua gone wrong) must not
                // freeze hero forever. after 10s wall clock, force the timeout.
                long now = SystemTime.now();
                if (extraAnimStallStart == 0) {
                    extraAnimStallStart = now;
                    return false;
                }
                if (now - extraAnimStallStart < 10_000) {
                    return false;
                }
                EventCollector.logException("hero extra animation stalled >10s, forcing turn timeout");
                extraAnimStallStart = 0;
                // fall through: force timeout
            } else {
                extraAnimStallStart = 0;
            }
            SystemTime.updateLastActionTime();
            spend(TIME_TO_REST);
            return true;
        }
        return false;
    }

    public void setPortalLevelCoordinates(Position position) {
        portalLevelPos = position;
    }

    @Override
    protected void moveSprite(int oldPos, int pos) {
        getSprite().move(oldPos, getPos());

    }

    @Override
    public boolean getCloser(int target, boolean ignorePets) {
        if (hasBuff(BuffFactory.ROOTS)) {
            return false;
        }

        int step = -1;

        Level level = level();

        Buff wallWalkerBuff = null;

        if (!level.isBossLevel()) {
            wallWalkerBuff = buff(BuffFactory.RING_OF_STONE_WALKING);
        }

        if (level.adjacent(getPos(), target)) {
            if (Actor.findChar(target) == null) {
                // the jump / trap prompts below are for the player-controlled
                // hero only - a hero nobody controls (aiMode companion) must not
                // enter them: it just does not step there and the party AI
                // falls back to the party
                if (!Dungeon.isActiveHero(this)
                        && (level.pit[target] || TrapHelper.isVisibleTrap(level, target))) {
                    return false;
                }
                if (!hasBuff(BuffFactory.BLINDNESS)) {
                    if (level.pit[target] && !isFlying() && !jumpConfirmed) {
                        Chasm.heroJump(this);
                        interrupt();
                        return false;
                    }
                    if (TrapHelper.isVisibleTrap(level, target) && !isFlying() && !stepConfirmed) {
                        TrapHelper.heroTriggerTrap(this);
                        interrupt();
                        return false;
                    }
                }

                if (wallWalkerBuff == null && (level.passable[target] || level.avoid[target])) {
                    step = target;
                }
                if (wallWalkerBuff != null && level.solid[target]) {
                    step = target;
                }

                LevelObject obj = level.getTopLevelObject(target);

                if (obj != null && obj.pushable(this)) {

                    if (obj.pushable(this)) {
                        interrupt();
                        if (!obj.push(this)) {
                            return false;
                        }
                    }

                    if (obj.nonPassable(this)) {
                        interrupt();
                        return false;
                    }
                }
            }

        } else {

            int len = level.getLength();
            boolean[] p = wallWalkerBuff != null ? level.solid : level.passable;
            boolean[] v = level.visited;
            boolean[] m = level.mapped;
            boolean[] passable = new boolean[len];
            if (aiMode && !Dungeon.isActiveHero(this)) {
                // ai companion: mob-style pathing - it walks toward its hero
                // through the whole level, not just the cells the party has
                // explored (it has no map knowledge of its own)
                for (int i = 0; i < len; i++) {
                    passable[i] = p[i];
                }
            } else {
                for (int i = 0; i < len; i++) {
                    passable[i] = p[i] && (v[i] || m[i]);
                }
            }

            step = Dungeon.findPath(this, target, passable, level.fieldOfView);
        }

        if (level.cellValid(step)) {

            int oldPos = getPos();

            LevelObject obj = level.getTopLevelObject(step);
            if (obj != null) {

                if (obj.nonPassable(this)) {
                    interrupt();
                    return false;
                }

                if (step == target) {
                    interrupt();
                    if (!obj.interact(this)) {
                        return false;
                    }
                } else {
                    if (!obj.stepOn(this)) {
                        interrupt();
                        return false;
                    }
                }
            }

            Char actor = Actor.findChar(step);
            if (actor instanceof Mob) {
                Mob mob = ((Mob) actor);
                if (actor.friendly(this)) {
                    if (!mob.swapPosition(this)) {
                        return false;
                    }
                    refreshPerception();
                    return true;
                }
            }

            move(step);

            if (wallWalkerBuff != null) {
                int dmg = Math.max(hp() / 2, 2);
                damage(dmg, wallWalkerBuff);
            }

            // perception already refreshed by move(step)

            spend(1 / speed());

            return true;
        }

        return false;

    }

    public void skillLevelUp() {
        setSkillLevel(skillLevel() + 1);
    }

    @Override
    public boolean friendly(@NotNull Char chr) {
        if (chr instanceof Mob) {
            Mob mob = (Mob) chr;
            // the class list is a "gnoll-kin spare gnoll heroes" feature; pets are
            // answered by fraction - a heroes-side pet is a comrade regardless of
            // kind, own or another hero's
            if (mob.isPet()) {
                return super.friendly(chr);
            }
            // kin that turned on us (betrayal revenge, a shove) is no longer
            // spared - mirrors the getEnemy() check on the mob side, without it
            // an aggroed gnoll chases forever but canAttack() is always false
            if (mob.getEnemy() == this) {
                return false;
            }
            return heroClass.friendlyTo(mob.getEntityKind());
        }
        return super.friendly(chr);
    }

    @Override
    public boolean ignoreDr() {
        return rangedWeapon.valid() && subClass == HeroSubClass.SNIPER;
    }


    @Override
    public boolean collect(@NotNull Item item) {
        if (super.collect(item)) {
            QuickSlot.refresh(this);
            return true;
        }
        return false;
    }

    @LuaInterface
    public void teleportTo(@NotNull Position newPos) {
        if (newPos.levelId.equals(levelId)) {
            newPos.computeCell(level());
            CharUtils.appear(this, newPos.cellId);
            level().press(newPos.cellId, this);
            observe();
        } else {
            InterlevelScene.returnTo = new Position(newPos);
            InterlevelScene.Do(InterlevelScene.Mode.RETURN);
        }
    }

    @Override
    public void selectCell(CellSelector.Listener listener) {
        GameScene.selectCell(listener, this);
    }

    public static void performTests() {
        int difficulty = GameLoop.getDifficulty();
        var hero = new Hero(2);
        var buffsNames = BuffFactory.getAllBuffsNames();

        for (var buffName : buffsNames) {
            try {
                var buff = Buff.affect(hero, buffName, 10);
                buff.detach();
            } catch (Exception e) {
                GLog.toFile("Buffs auto-test: %s caused %s", buffName, e);
            }
        }
        GameLoop.setDifficulty(difficulty);
    }

    @Override
    public void setPos(int pos) {
        super.setPos(pos);
        if (!Dungeon.isLoading()) {
            level().visited[pos] = true;
        }
    }

    public boolean isSpellUser() {
        return !heroClass.getMagicAffinity().isEmpty();
    }

    @Override
    public void observe() {
        Dungeon.observe();
    }

    @Override
    @NotNull
    public Set<Belongings.Slot> getAvailableEquipmentSlots() {
        return EnumSet.of(Belongings.Slot.WEAPON, Belongings.Slot.ARMOR,
                Belongings.Slot.LEFT_HAND, Belongings.Slot.ARTIFACT, Belongings.Slot.LEFT_ARTIFACT);
    }

    public void collectAnimated(@NotNull Item item) {
        if (item.doPickUp( this )) {
            itemPickedUp(item);
        } else {
            item.doDrop(this);
        }
    }
}
