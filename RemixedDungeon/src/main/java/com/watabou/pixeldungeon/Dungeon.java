package com.watabou.pixeldungeon;

import com.google.common.base.Optional;
import com.nyrds.LuaInterface;
import com.nyrds.lua.LuaEngine;
import com.nyrds.pixeldungeon.ai.MobAi;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.game.ModQuirks;
import com.nyrds.pixeldungeon.items.Treasury;
import com.nyrds.pixeldungeon.items.common.ItemFactory;
import com.nyrds.pixeldungeon.items.common.Library;
import com.nyrds.pixeldungeon.levels.objects.LevelObjectsFactory;
import com.nyrds.pixeldungeon.mechanics.buffs.BuffFactory;
import com.nyrds.pixeldungeon.mechanics.spells.SpellFactory;
import com.nyrds.pixeldungeon.ml.BuildConfig;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.mobs.common.MobFactory;
import com.nyrds.pixeldungeon.utils.CharsList;
import com.nyrds.pixeldungeon.utils.DungeonGenerator;
import com.nyrds.pixeldungeon.utils.EntityIdSource;
import com.nyrds.pixeldungeon.utils.ItemsList;
import com.nyrds.pixeldungeon.utils.Position;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.game.Game;
import com.nyrds.platform.storage.CommonPrefs;
import com.nyrds.platform.storage.FileSystem;
import com.nyrds.platform.storage.Preferences;
import com.nyrds.platform.storage.SaveIO;
import com.nyrds.platform.storage.SaveUtils;
import com.nyrds.platform.util.Os;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.platform.util.TrackedRuntimeException;
import com.nyrds.util.ModdingBase;
import com.nyrds.util.ModdingMode;
import com.watabou.noosa.Scene;
import com.watabou.pixeldungeon.Rankings.gameOver;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.actors.hero.HeroClass;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.items.EquipableItem;
import com.watabou.pixeldungeon.items.Heap;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.items.armor.Glyph;
import com.watabou.pixeldungeon.items.weapon.Enchantment;
import com.watabou.pixeldungeon.levels.DeadEndLevel;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.levels.Room;
import com.watabou.pixeldungeon.levels.Terrain;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.ui.QuickSlot;
import com.watabou.pixeldungeon.utils.BArray;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.pixeldungeon.windows.ResurrectHelper;
import com.watabou.utils.Bundle;
import com.watabou.utils.PathFinder;
import com.watabou.utils.Random;
import com.watabou.utils.SystemTime;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import lombok.Getter;
import lombok.SneakyThrows;
import lombok.val;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;

public class Dungeon {

    public static int potionOfStrength;
    public static int scrollsOfUpgrade;
    public static int arcaneStyli;
    public static boolean dewVial; // true if the dew vial can be spawned
    public static int transmutation; // depth number for a well of transmutation

    @Getter
    private static int challenges;
    @Getter
    private static int facilitations;

    /**
     * Deprecated mutable field - kept ONLY so lua mods keep working: they read
     * the hero via luajava reflection (RPD.Dungeon.hero) which resolves real
     * static fields. In-tree code must use {@link #hero()} and assign through
     * {@link #setHero(Hero)} so the backing store can become a registry later
     * without touching call sites.
     */
    @Deprecated
    @NotNull
    public static Hero hero = CharsList.DUMMY_HERO;

    /**
     * Canonical hero access. Never null: the empty state is the DummyHero
     * sentinel (valid() == false).
     */
    @NotNull
    public static Hero hero() {
        return hero;
    }

    /**
     * The only sanctioned way to (re)point the hero - new game, load, reset,
     * rankings preview swap all funnel through here.
     */
    public static void setHero(@NotNull Hero newHero) {
        hero = newHero;
        if (!newHero.valid()) {
            // DummyHero sentinel is a real Hero instance - never a party member
            return;
        }
        party.remove(newHero);
        party.add(0, newHero);
    }

    // Player heroes, index 0 = active (the one `hero` points to). Single-hero
    // games hold exactly one entry, which is why every `hero()` read stays
    // correct. Rulings (Mike 2026-12-06): switch on demand, inactive hero is
    // fully passive, separate backpacks, the run ends with the LAST hero.
    @NotNull
    private static final List<Hero> party = new ArrayList<>();

    @LuaInterface
    @NotNull
    public static List<Hero> heroes() {
        return party;
    }

    /**
     * Night mode doubles the respawn pace and changes mob loot, so it is part
     * of the simulation: a device clock here made one seed play out differently
     * per time zone (and after a reload past 07:00). Derived from the run seed
     * and the depth instead - same 7-in-24 odds per floor, same result always.
     */
    static boolean isNight(long seed, int depth) {
        long z = seed ^ (depth * 0x9E3779B97F4A7C15L);
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        z = z ^ (z >>> 31);
        return Long.remainderUnsigned(z, 24) < 7;
    }

    public static boolean hasHeroParty() {
        return party.size() > 1;
    }

    // MP step 3b (bd 5mmz): does anyone in the session play against the rest?
    // Per-hero game state (Hero.isHostile). Today's session is one player's
    // party, so only this list can flip the narrowing; foreign players' heroes
    // fold in here with the transport (vlzi step 8).
    public static boolean anyHostile() {
        for (Hero h : party) {
            if (h.isHostile()) {
                return true;
            }
        }
        return false;
    }

    // MP step 3b (bd 5mmz): the heroes whose eyes this client may look
    // through. Ruled 2026-12-07: party union while everyone is friendly, the
    // local player's own heroes only once anyone is hostile (allies' sight
    // would be free scouting). Gates presentation only - rendering, minimap,
    // GLog, cell selection - never the simulation. Alive/valid filtering is
    // the caller's job (use sites differ).
    @NotNull
    public static List<Hero> viewerSet() {
        // party IS this player's own heroes, and every hero in today's session
        // is ours - both ruled branches yield the same list. observeImpl()'s
        // hostile branch already unions per-viewer, so when foreign heroes
        // arrive with the transport (vlzi step 8) only this list changes.
        return party;
    }

    public static boolean isPlayerHero(@NotNull Char ch) {
        return ch instanceof Hero && party.contains(ch);
    }

    public static boolean isActiveHero(@NotNull Hero h) {
        return hero == h;
    }

    /**
     * Puts a second (third...) hero into the game next to the active one.
     * Returns false when the party is full or no free cell exists.
     */
    @LuaInterface
    public static boolean addHero(@NotNull Hero newHero, int cell) {
        if (party.size() >= MAX_PARTY_SIZE || level == null || party.contains(newHero)) {
            return false;
        }

        if (!level.cellValid(cell)) {
            cell = level.getEmptyCellNextTo(hero.getPos());
        }
        if (!level.cellValid(cell)) {
            return false;
        }

        party.add(newHero);

        // MP step 3 (bd 5mmz): collision tie-break offset - same draw as
        // init() does for the first hero; lua-added heroes otherwise keep
        // offset 0 and win/lose every hero tie by seqKey
        newHero.initTurnOffset();

        newHero.levelId = level.levelId;
        newHero.setViewDistance(level.getViewDistance());
        newHero.setPos(cell);

        if (Actor.inQueue(newHero)) {
            Actor.remove(newHero);
        }
        Actor.add(newHero);
        newHero.regenSprite();
        return true;
    }

    /**
     * Hands control to another party hero. Valid only while the active hero
     * is waiting for input - switching mid-action would strand its curAction.
     * The caller refreshes the scene UI (it is bound to the active hero).
     */
    @LuaInterface
    public static boolean switchToHero(@NotNull Hero newHero) {
        if (newHero == hero || !newHero.isAlive() || !party.contains(newHero)) {
            return false;
        }
        // MP step 3b (bd 5mmz): control moves only within the viewer set -
        // looking through a hero outside it would be free scouting. No-op
        // today (viewerSet() == party, checked above); binds the rule before
        // foreign heroes exist.
        if (!viewerSet().contains(newHero)) {
            return false;
        }
        // isReady() is also true with an action already queued (the hero is on
        // stage and about to run it) - that action must not be stranded
        if (hero.valid() && hero.isAlive()
                && (!hero.isReady() || hero.getCurAction() != null || hero.restoreHealth)) {
            return false;
        }

        hero.interrupt();
        hero.clearActions();

        Actor.fixTime();
        setHero(newHero);
        Actor.fixTime();
        observe();

        // scene UI (toolbar, status pane, indicators) is bound to the hero it
        // was built around - rebuild it around the new one
        if (GameLoop.scene() instanceof GameScene) {
            GameLoop.resetScene();
        }
        return true;
    }

    public static final int MAX_PARTY_SIZE = 4;

    /**
     * Inactive party heroes follow the active one between levels: dropped on
     * a free cell next to it. Call after the active hero has its new pos.
     */
    private static void placeCompanions(@NotNull Level level) {
        for (Hero companion : party) {
            if (companion == hero || !companion.valid()) {
                continue;
            }
            companion.levelId = level.levelId;
            companion.setViewDistance(level.getViewDistance());
            int cell = level.getEmptyCellNextTo(hero.getPos());
            if (!level.cellValid(cell)) {
                cell = level.getEmptyNonStairsCellNextTo(hero.getPos());
            }
            if (!level.cellValid(cell)) {
                EventCollector.logException(new Exception("party: no free cell for " + companion.getEntityKind()));
                cell = hero.getPos();
            }
            companion.setPos(cell);
            if (Actor.inQueue(companion)) {
                Actor.freeCell(companion);
                Actor.occupyCell(companion);
            }
        }
    }

    public static Level level;
    public static String levelId;
    public static String previousLevelId;

    public static int depth;
    private static long lastSaveTimestamp;

    public static String gameId;

    // seed the run started from (kept for debug/display); the authoritative
    // stream position is Random.getState(), persisted below
    private static long rngSeed;

    // one-shot seed override consumed by the next init() - deterministic tests
    // force it before startNewGame so even the first level gen is reproducible
    private static long forcedNextSeed;
    private static boolean forcedNextSeedSet = false;

    public static void forceNextGameSeed(long seed) {
        forcedNextSeed = seed;
        forcedNextSeedSet = true;
    }

    public static long getRngSeed() {
        return rngSeed;
    }

    // re-point the live stream (debug/test seeding); persisted on next save
    public static void setRngSeed(long seed) {
        rngSeed = seed;
        Random.seedNewGame(seed);
    }

    public static long getRngState() {
        return Random.getState();
    }

    private static boolean realtime;

    private static int moveTimeoutIndex;

    public static HashSet<Integer> chapters;

    // items tossed into a chasm/pit - they fall to the next depth and are
    // handed back when the hero gets there
    public static final List<Item>   chasmItems = new ArrayList<>();
    public static final List<Integer> chasmItemDepths = new ArrayList<>();

    // Local viewer set's field of view (MP step 3, bd 5mmz): presentation
    // cache - the union of what the heroes this client may look through see.
    // Simulation vision (what mobs notice) is Level.fieldOfView, a different
    // array on purpose: presentation never feeds back into the simulation.
    public static boolean[] visible;

    // scratch for per-viewer FoV while unioning the viewer set
    private static boolean[] viewerFovScratch;

    public static boolean nightMode;

    // Current char passability map
    private static boolean[] passable;

    public static HeroClass heroClass;

    @Getter
    private static boolean isometricMode = false;
    public static boolean isometricModeAllowed = false;

    // register kind-based save resolvers before any bundle IO can happen
    static {
        Bundle.registerEntityResolver("mob", MobFactory::tryByName);
        Bundle.registerEntityResolver("item", ItemFactory::tryByName);
        Bundle.registerEntityResolver("buff", BuffFactory::tryByName);
        Bundle.registerEntityResolver("levelObject", LevelObjectsFactory::tryByName);
        Bundle.registerEntityResolver("blob", com.watabou.pixeldungeon.actors.blobs.BlobFactory::byKind);
        // armor glyphs + weapon enchantments (kind sets are disjoint - one
        // system serves both; kinds live in scripts/glyphs + scripts/enchants)
        Bundle.registerEntityResolver("glyph", kind -> {
            if (Glyph.hasKind(kind)) {
                return new Glyph(kind);
            }
            if (Enchantment.hasKind(kind)) {
                return new Enchantment(kind);
            }
            return null;
        });

        // level classes folded onto the kind-script anchors (bd 0p9e slices
        // 1+3): old level saves carry the folded class name - alias them onto
        // the shared body; the level re-tags its kind from the legacy name at
        // restore and loads scripts/levels/<Kind>.lua. Boss levels whose
        // bespoke build stays java keep their class names (no alias needed).
        String[] foldedRegular = {"SewerLevel", "PrisonLevel", "CavesLevel", "CityLevel",
                "HallsLevel", "GutsLevel", "NecroLevel", "IceCavesLevel",
                "LastLevel", "FakeLastLevel"};
        for (String kind : foldedRegular) {
            Bundle.addAlias(com.nyrds.pixeldungeon.levels.ScriptedLevel.class,
                    "com.watabou.pixeldungeon.levels." + kind);
        }
    }


    public static void initSizeDependentStuff(int w, int h) {

        if(BuildConfig.DEBUG) {
            GLog.debug("dungeon size: " + w + "x" + h);
            //Utils.printStackTrace();
        }

        int size = w * h;

        visible = new boolean[size];
        viewerFovScratch = new boolean[size];
        passable = new boolean[size];

        Arrays.fill(visible, false);

        PathFinder.setMapSize(w, h);
    }

    public static void reset() {
        if (!ModdingBase.activeModSupported()) {
            throw ModdingMode.modException(new Exception(
                Utils.format("Mod %s is too old for this version of Remixed Pixel Dungeon. Update the mod.",
                    ModdingBase.activeMod())));
        }
        ModQuirks.reset();
        if (!Scene.sceneMode.equals(Scene.LEVELS_TEST)) {
            LuaEngine.reset();
            loadModData();
        } else {
            LuaEngine.runScriptFile("scripts/startup/quirks.lua");
        }

        DungeonGenerator.reset();
        SpellFactory.reset();

        Treasury.reset();
        Statistics.reset();
        Journal.reset();

        // ALL quests (sadGhost/wandmaker/imp/blacksmith/scarecrow/cagedKobold/
        // azuterron) live in scripts/lib/quest.lua now - state clears with LuaEngine.reset()

        Badges.reset();
        ItemsList.reset();
        CharsList.reset();
        QuickSlot.reset();

        chasmItems.clear();
        chasmItemDepths.clear();

        party.clear();
        setHero(CharsList.DUMMY_HERO);
        Actor.resetSeq();
    }

    public static void init() {
        synchronized (GameLoop.stepLock) {
            GameLoop.loadingOrSaving.incrementAndGet();
            try {
                SaveUtils.deleteLevels(heroClass);

                gameId = String.valueOf(SystemTime.now());

                if (forcedNextSeedSet) {
                    rngSeed = forcedNextSeed;
                    forcedNextSeedSet = false;
                } else {
                    // unguessable-enough per-run seed without a second Random class
                    rngSeed = System.nanoTime() ^ (SystemTime.now() << 32);
                }
                Random.seedNewGame(rngSeed);

                reset();

                EquipableItem.initWandWoods();
                EquipableItem.initRingGems();
                Item.initScrollLabels();
                Item.initPotionColors();

                depth = 0;

                potionOfStrength = 0;
                scrollsOfUpgrade = 0;
                arcaneStyli = 0;
                dewVial = true;
                transmutation = Random.IntRange(6, 14);

                chapters = new HashSet<>();

                Room.shuffleTypes();
                Treasury.reset();

                setHero(new Hero(GameLoop.getDifficulty()));

                // MP step 3 (bd 5mmz): the run's collision tie-break offset,
                // drawn here while the seeded stream is the run's own
                hero.initTurnOffset();

                heroClass.initHero(hero);

                hero.levelId = DungeonGenerator.getEntryLevel();

                realtime = GamePreferences.realtime();
                moveTimeoutIndex = GamePreferences.limitTimeoutIndex(GamePreferences.moveTimeout());
            } finally {
                // caveman: failed init must not leak the counter - game wedges forever
                GameLoop.loadingOrSaving.decrementAndGet();
            }
        }
    }

    @Contract(pure = true)
    public static boolean isChallenged(int mask) {
        return (getChallenges() & mask) != 0;
    }

    @Contract(pure = true)
    public static boolean isFacilitated(int mask) {
        return (facilitations & mask) != 0;
    }

    private static void updateStatistics() {
        if (depth > Statistics.deepestFloor) {
            Statistics.deepestFloor = depth;

            Statistics.completedWithNoKilling = Statistics.qualifiedForNoKilling;
        }
    }

    @NotNull
    public static Level newLevel(@NotNull Position pos) {
        synchronized (GameLoop.stepLock) {
            GameLoop.loadingOrSaving.incrementAndGet();

            Level level = null;
            try {
                updateStatistics();

                if (!DungeonGenerator.isLevelExist(pos.levelId)) {
                    pos.levelId = DungeonGenerator.getEntryLevel();
                    pos.cellId = -1;
                    pos = DungeonGenerator.descend(pos);
                }

                level = DungeonGenerator.createLevel(pos);

                Dungeon.hero().setPos(level.entrance);

                Statistics.qualifiedForNoKilling = !DungeonGenerator.getLevelProperty(level.levelId, "isSafe", false);
            } finally {
                // caveman: failed level creation must not leak the counter
                GameLoop.loadingOrSaving.decrementAndGet();
            }
            return level;
        }
    }

    public static void resetLevel() {

        initSizeDependentStuff(level.getWidth(), level.getHeight());

        level.reset();
        switchLevel(level, level.entrance, CharsList.emptyMobList);
    }

    public static String tip(Level _level) {
        if (_level instanceof DeadEndLevel) {

            return StringsManager.getVar(R.string.Dungeon_DeadEnd);

        } else {
            String[] tips = StringsManager.getVars(R.array.Dungeon_Tips);
            int index = depth - 1;

            if (index == -1) {
                return "Welcome to test level";
            }

            if (index < tips.length) {
                return tips[index];
            } else {
                return StringsManager.getVar(R.string.Dungeon_NoTips);
            }
        }
    }

    public static boolean shopOnLevel(Level level) {
        // necropolis/ice-caves depths never carry shops (was instanceof
        // NecroLevel/IceCavesLevel - both kinds now ride the ScriptedLevel
        // anchor, so the kind tag answers)
        String kind = level.levelKind();
        if (kind.equals("NecroLevel") || kind.equals("IceCavesLevel")) {
            return false;
        }
        return depth == 6 || depth == 11 || depth == 16 || depth == 27;
    }

    @LuaInterface
    public static boolean bossLevel() {
        final Level level = Dungeon.level;

        return level != null && level.isBossLevel();
    }

    // hero-owned pets persisted in the game bundle and waiting to be spawned
    // by the next switchLevel (CONTINUE, resurrect); live instances, not copies
    private static final List<Mob> restoredFollowers = new ArrayList<>();

    @NotNull
    public static List<Mob> takeRestoredFollowers() {
        List<Mob> followers = new ArrayList<>(restoredFollowers);
        restoredFollowers.clear();
        return followers;
    }

    public static void switchLevel(@NotNull final Level level, int pos, Collection<Mob> followers) {
        EventCollector.setSessionData("level", level.levelId);

        isometricModeAllowed = level.isPlainTile(1); //TODO check entire level

        if(ModQuirks.only2dTiles) {
            isometricModeAllowed = false;
        }
        
        if (isometricModeAllowed) {
            setIsometricMode(Preferences.INSTANCE.getBoolean(CommonPrefs.KEY_USE_ISOMETRIC_TILES, false));
        } else {
            setIsometricMode(false);
        }

        nightMode = isNight(rngSeed, depth);

        Actor.init(level);

        Actor respawner = level.respawner();
        if (respawner != null) {
            Actor.add(respawner);
        }

        hero.levelId = level.levelId;
        hero.setViewDistance(level.getViewDistance());

        if (level.cellValid(pos)) {
            hero.setPos(pos);
        } else if (level.cellValid(level.entrance)) {
            hero.setPos(level.entrance);
        } else {
            hero.setPos(level.getRandomTerrainCell(Terrain.EMPTY));
        }

        placeCompanions(level);

        // Every hero-owned pet follows its owner on any level change (Mob.followOnLevelChanged),
        // and followers are removed from the level they leave, so a pet restored together with
        // the destination level is always a stale copy of a follower. Same goes for any mob
        // whose id collides with a follower's. Drop them before spawning followers,
        // otherwise the pet ends up duplicated.
        if (!followers.isEmpty()) {
            Set<Integer> followerIds = new HashSet<>();
            for (Mob mob : followers) {
                followerIds.add(mob.getId());
            }

            Iterator<Mob> stalePets = level.mobs.iterator();
            while (stalePets.hasNext()) {
                Mob stalePet = stalePets.next();
                if (stalePet.getOwner() instanceof Hero || followerIds.contains(stalePet.getId())) {
                    GLog.debug("Removing stale pet copy: %s, %d", stalePet.getEntityKind(), stalePet.getId());
                    Actor.remove(stalePet);
                    Actor.freeCell(stalePet);
                    CharsList.remove(stalePet.getId());
                    stalePets.remove();
                }
            }
        }

        GLog.debug("switchLevel %s: %d followers", level.levelId, followers.size());

        for (Mob mob : followers) {
            if (CharsList.getById(mob.getId()) != mob && !CharsList.add(mob, mob.getId())) {
                mob.assignNextId(); // follower's id is taken by someone else
            }

            GLog.toFile("follower spawn: %s id=%d at %s",
                    mob.getEntityKind(), mob.getId(), level.levelId);
            spawnPet(level, mob);
        }

        // caveman: same dup guard as followers - initialAlies had none (#3)
        for (Mob mob : hero.initialAlies) {
            if (CharsList.getById(mob.getId()) != mob && !CharsList.add(mob, mob.getId())) {
                mob.assignNextId(); // ally's id is taken by someone else
            }

            GLog.toFile("follower spawn: %s id=%d at %s",
                    mob.getEntityKind(), mob.getId(), level.levelId);
            spawnPet(level, mob);
        }
        hero.initialAlies.clear();

        previousLevelId = levelId;
        levelId = level.levelId;
        Dungeon.level = level;

        drainChasmItems();
    }

    // caveman: items that fell into a chasm land on the floor the hero just
    // entered (fell or walked) - scatter them next to the hero
    private static void drainChasmItems() {
        if (chasmItems.isEmpty() || level == null) {
            return;
        }

        for (int i = chasmItems.size() - 1; i >= 0; --i) {
            if (chasmItemDepths.get(i) != depth) {
                continue;
            }

            Item item = chasmItems.remove(i);
            chasmItemDepths.remove(i);

            int cell = level.getEmptyCellNextTo(hero.getPos());
            if (!level.cellValid(cell)) {
                cell = level.randomRespawnCell();
            }
            if (level.cellValid(cell)) {
                GLog.debug("chasm item %s lands on %s", item.getEntityKind(), level.levelId);
                level.drop(item, cell);
            }
        }
    }

    // caveman: a heap landing on a chasm/pit cell is visually discarded, but
    // its items keep falling - the hero can recover them one depth lower
    public static void addToChasmTransit(Heap heap) {
        for (Item item : heap.items) {
            chasmItems.add(item);
            chasmItemDepths.add(depth + 1);
        }
    }

    private static void spawnPet(Level level, Mob mob) {
        int pos = level.getNearestTerrain(hero.getPos(), mob::canSpawnAt);

        // a pet keeps its spot when the game reloads on the level it was left on
        if (level.levelId.equals(mob.levelId) && level.cellValid(mob.getPos()) && mob.canSpawnAt(level, mob.getPos())) {
            pos = mob.getPos();
        }

        GLog.debug("spawnPet: %s id=%d -> cell %d", mob.getEntityKind(), mob.getId(), pos);

        if (level.cellValid(pos)) {
            mob.setPos(pos);
        } else {
            mob.setPos(hero.getPos());
        }
        mob.levelId = level.levelId;

        mob.setEnemy(CharsList.DUMMY);

        // caveman: self-heal fraction-stripped pets from saves made before the
        // CityBossLevel servant-call fix - owner is still the hero, so re-pet it
        if (mob.getOwner() instanceof Hero && !mob.isPet()) {
            GLog.debug("spawnPet: restoring stripped pet %s id=%d", mob.getEntityKind(), mob.getId());
            mob.makePet(mob, hero.getId());
        }

        // caveman: remote-controlled followers keep their injected state -
        // the driver owns them, Wandering would silently free them
        if (!mob.isRemoteControlled()) {
            mob.setState(MobAi.getStateByTag("Wandering"));
        }
        level.spawnMob(mob);
    }

    public static boolean posNeeded() {
        int[] quota = {4, 2, 9, 4, 14, 6, 19, 8, 24, 9};
        return chance(quota, potionOfStrength);
    }

    public static boolean soeNeeded() {
        int[] quota = {5, 3, 10, 6, 15, 9, 20, 12, 25, 13};
        return chance(quota, scrollsOfUpgrade);
    }

    private static boolean chance(int[] quota, int number) {

        for (int i = 0; i < quota.length; i += 2) {
            int qDepth = quota[i];
            if (depth <= qDepth) {
                int qNumber = quota[i + 1];
                return Random.Float() < (float) (qNumber - number) / (qDepth - depth + 1);
            }
        }

        return false;
    }

    public static boolean asNeeded() {
        return Random.Int(12 * (1 + arcaneStyli)) < depth;
    }

    private static final String VERSION = "version";
    public static final String HERO = "hero";
    private static final String HEROES = "heroes";
    public static final String DEPTH = "depth";
    private static final String LEVEL = "level";
    private static final String POS = "potionsOfStrength";
    private static final String SOU = "scrollsOfEnhancement";
    private static final String AS = "arcaneStyli";
    private static final String DV = "dewVial";
    private static final String WT = "transmutation";
    private static final String CHAPTERS = "chapters";
    private static final String BADGES = "badges";
    private static final String SCRIPTS_DATA = "scripts_data";
    private static final String PETS = "pets";
    private static final String CHASM_ITEMS = "chasmItems";
    private static final String CHASM_ITEMS_DEPTHS = "chasmItemsDepths";
    private static final String GAME_ID = "game_id";
    // bundle has no long support - the run seed travels as a hi/lo int pair
    private static final String RNG_SEED_HI = "rngSeedHi";
    private static final String RNG_SEED_LO = "rngSeedLo";
    // exact stream position at save time - a load resumes here instead of
    // replaying the run from its first roll
    private static final String RNG_STATE_HI = "rngStateHi";
    private static final String RNG_STATE_LO = "rngStateLo";
    private static final String ACTOR_SEQ = "actor_seq";
    private static final String MOVE_TIMEOUT = "move_timeout";
    private static final String LAST_USED_ID = "lastUsedId";
    private static final String MOD = "mod";
    private static final String TREASURY_DECAY = "decayedProbs";
    private static final String REALTIME = "realtime";
    private static final String CHALLENGES = "challenges";
    private static final String FACILITATIONS = "facilations";


    public static void gameOver() {
        SaveUtils.deleteSaveFromSlot(SaveUtils.getPrevSave(), heroClass);
        SaveUtils.deleteSaveFromSlot(SaveUtils.getAutoSave(), heroClass);
        // the preLoad stash goes too - otherwise dying then loading it would
        // resurrect the dead run (permadeath stays absolute, bd 4g9v)
        SaveUtils.deleteSaveFromSlot(SaveUtils.getPreLoad(), heroClass);
        Dungeon.deleteGame(true);
        heroClass = HeroClass.NONE;
    }

    public static void saveGame(String fileName) throws IOException {
        Random.enterDeterministicScope();
        try {
            long walkStart = System.nanoTime();
            Bundle bundle = new Bundle();

            bundle.put(GAME_ID, gameId);
            bundle.put(VERSION, GameLoop.version);
            bundle.put(HERO, hero);
            // inactive party heroes ride along; the active one stays under HERO
            // so old loaders and the rankings preview keep working
            List<Hero> companions = new ArrayList<>(party);
            companions.remove(hero);
            bundle.put(HEROES, companions);
            bundle.put(DEPTH, depth);

            bundle.put(RNG_SEED_HI, (int) (rngSeed >> 32));
            bundle.put(RNG_SEED_LO, (int) rngSeed);

            // hero-owned pets live in level.mobs in memory but are persisted here,
            // never inside level save files
            List<Mob> heroPets = new ArrayList<>();
            if (level != null) {
                for (Mob mob : level.mobs) {
                    if (mob.getOwner() instanceof Hero) {
                        mob.levelId = level.levelId; // stamp the level the pet's pos belongs to
                        heroPets.add(mob);
                    }
                }
            }
            for (Mob mob : restoredFollowers) {
                if (!heroPets.contains(mob)) {
                    heroPets.add(mob);
                }
            }
            bundle.put(PETS, heroPets);

            bundle.put(CHASM_ITEMS, chasmItems);
            int[] chasmDepths = new int[chasmItemDepths.size()];
            for (int i = 0; i < chasmDepths.length; i++) {
                chasmDepths[i] = chasmItemDepths.get(i);
            }
            bundle.put(CHASM_ITEMS_DEPTHS, chasmDepths);

            bundle.put(POS, potionOfStrength);
            bundle.put(SOU, scrollsOfUpgrade);
            bundle.put(AS, arcaneStyli);
            bundle.put(DV, dewVial);
            bundle.put(WT, transmutation);

            bundle.put(REALTIME, realtime);
            bundle.put(CHALLENGES, getChallenges());
            bundle.put(FACILITATIONS, facilitations);

            int count = 0;
            int[] ids = new int[chapters.size()];
            for (Integer id : chapters) {
                ids[count++] = id;
            }
            bundle.put(CHAPTERS, ids);

            // quest statics bundle node (QUESTS) is gone - all quest state lives
            // in scripts/lib/quest.lua storage (SCRIPTS_DATA bundle node)

            Room.storeRoomsInBundle(bundle);

            Statistics.storeInBundle(bundle);
            Journal.storeInBundle(bundle);
            Logbook.storeInBundle(bundle);

            Item.saveScrollStatus(bundle);
            Item.savePotionStatus(bundle);
            EquipableItem.saveWandStatus(bundle);
            EquipableItem.saveRingStatus(bundle);
            QuickSlot.save(bundle);

            Bundle badges = new Bundle();
            Badges.saveLocal(badges);
            bundle.put(BADGES, badges);

            bundle.put(MOVE_TIMEOUT, moveTimeoutIndex);

            bundle.put(LAST_USED_ID, EntityIdSource.getNextId());

            long luaStart = System.nanoTime();
            String gameScripts = LuaEngine.require(LuaEngine.SCRIPTS_LIB_STORAGE).get("serializeGameData").call().checkjstring();
            long luaMs = (System.nanoTime() - luaStart) / 1000000;
            bundle.put(SCRIPTS_DATA, gameScripts);
            CharsList.storeInBundle(bundle);
            bundle.put(MOD, ModdingBase.activeMod());

            byte[] modBytes = modDataBytes();
            Treasury.storeDecayedProbs(bundle);

            // last: every serialization hook above may still draw from the
            // game stream - the saved position must be the one the walk ended at
            long rngState = Random.getState();
            bundle.put(RNG_STATE_HI, (int) (rngState >> 32));
            bundle.put(RNG_STATE_LO, (int) rngState);
            bundle.put(ACTOR_SEQ, Actor.nextSeq());

            // T1: the graph walk above reads live state and the lua calls run only
            // on the game thread, so the bytes are produced here under stepLock;
            // the durable write itself leaves the critical path via SaveIO
            long encodeStart = System.nanoTime();
            byte[] gameBytes = Bundle.writeBytes(bundle);
            SaveIO.writeSave(fileName, gameBytes);
            SaveIO.writeSave(SaveUtils.modDataFile(), modBytes);
            GLog.toFile("save-perf: game walk=%dms (lua=%dms java=%dms luaBytes=%d) encode=%dms bytes=%d file=%s",
                    (encodeStart - walkStart) / 1000000, luaMs,
                    (encodeStart - walkStart) / 1000000 - luaMs, gameScripts.length(),
                    (System.nanoTime() - encodeStart) / 1000000,
                    gameBytes.length, fileName);
        } finally {
            Random.exitDeterministicScope();
        }
    }

    private static byte[] modDataBytes() {
        Bundle modBundle = new Bundle();
        modBundle.put(SCRIPTS_DATA,
                LuaEngine.require(LuaEngine.SCRIPTS_LIB_STORAGE).get("serializeModData").call().checkjstring());
        return Bundle.writeBytes(modBundle);
    }

    @SneakyThrows
    private static void saveLevel(String saveTo, Level level) {
        long walkStart = System.nanoTime();
        Bundle bundle = new Bundle();
        bundle.put(LEVEL, level);

        long luaStart = System.nanoTime();
        String levelScripts = LuaEngine.require(LuaEngine.SCRIPTS_LIB_STORAGE).get("serializeLevelData").call().checkjstring();
        long luaMs = (System.nanoTime() - luaStart) / 1000000;
        bundle.put(SCRIPTS_DATA, levelScripts);

        long encodeStart = System.nanoTime();
        byte[] levelBytes = Bundle.writeBytes(bundle);
        SaveIO.writeSave(saveTo, levelBytes);
        GLog.toFile("save-perf: level walk=%dms (lua=%dms java=%dms luaBytes=%d) encode=%dms bytes=%d file=%s",
                (encodeStart - walkStart) / 1000000, luaMs,
                (encodeStart - walkStart) / 1000000 - luaMs, levelScripts.length(),
                (System.nanoTime() - encodeStart) / 1000000,
                levelBytes.length, saveTo);
    }

    //@AddTrace(name = "Dungeon.saveAllImpl")
    private static void saveAllImpl() {
        long saveAllStart = System.nanoTime();
        float MBytesAvailable = Os.getAvailableInternalMemorySize() / 1024f / 1024f;

        if (MBytesAvailable < 2) {
            EventCollector.logEvent("saveGame", "lowMemory");
            Game.toast("Low memory condition");
        }

        if (level != null && hero.valid() && hero.isAlive()) {
            Level thisLevel = Dungeon.level;

            Actor.fixTime();
            try {
                // sweep order matters: snapshot the PRE-save state into the prev
                // slot first, then the writes, then the autosave sweep. One FIFO
                // on SaveIO preserves exactly the old synchronous sequence.
                // slots + class captured at enqueue time - the tasks must save
                // THIS run even if the hero class or difficulty changes later
                final HeroClass savingClass = heroClass;
                final String prevSlot = SaveUtils.getPrevSave();
                final String autoSlot = SaveUtils.getAutoSave();
                SaveIO.enqueueTask(() -> SaveUtils.copySaveToSlot(prevSlot, savingClass));

                Position current = currentPosition();

                String saveToLevel = getLevelSaveFile(current);
                String saveToGame = SaveUtils.gameFile(hero.getHeroClass());

                saveGame(saveToGame);
                saveLevel(saveToLevel, thisLevel);

                byte[] libraryData = Library.saveLibraryBytes();
                if (libraryData != null) {
                    SaveIO.writeSave(Library.getLibraryFile(), libraryData);
                }

                SaveIO.enqueueTask(() -> SaveUtils.copySaveToSlot(autoSlot, savingClass));

                GamesInProgress.set(hero, depth);
                GLog.toFile("save-perf: saveAll total=%dms", (System.nanoTime() - saveAllStart) / 1000000);
            } catch (IOException e) {
                Game.toast(StringsManager.getVar(R.string.Dungeon_saveIoError) + "\n" + e.getLocalizedMessage());
                EventCollector.logException(new Exception("cannot write save", e));
            }
        } else if (ResurrectHelper.isOpen()) {

            // the pending resurrect question (scripts/windows/resurrect.lua, r4)
            ResurrectHelper.abort();
        } else {
            EventCollector.logException(new Exception(Utils.format("spurious save: %s %s", String.valueOf(level), String.valueOf(hero))));
        }
    }

    @NotNull
    private static String getLevelSaveFile(Position current) {
        return SaveUtils.depthFileForSave(hero.getHeroClass(),
                DungeonGenerator.getLevelDepth(current.levelId),
                DungeonGenerator.getLevelKind(current.levelId),
                current.levelId);
    }

    public static void save(boolean force) {

        if (!force && SystemTime.now() - lastSaveTimestamp < 1000) {
            return;
        }

        if(! Dungeon.hero().isAlive()) {
            return;
        }

        GameLoop.loadingOrSaving.incrementAndGet();
        try {
            synchronized (GameLoop.stepLock) {
                saveAllImpl();
            }
        } finally {
            // caveman: failed save must not leak the counter - game wedges forever
            GameLoop.loadingOrSaving.decrementAndGet();
        }

        lastSaveTimestamp = SystemTime.now();
    }

    //@AddTrace(name = "Dungeon.loadGame")
    public static void loadGame() throws IOException {
        loadGame(SaveUtils.gameFile(heroClass), true);
    }

    public static void loadGameForRankings(String fileName) throws IOException {
        loadGame(fileName, false);
    }

    private static void loadGameFromBundle(Bundle bundle, boolean fullLoad) {
        Random.enterDeterministicScope();
        try {

            String saveMod = bundle.optString(MOD, ModdingBase.REMIXED);
            String activeMod = ModdingBase.activeMod();

            if (fullLoad && !saveMod.equals(activeMod)) {
                EventCollector.logException(new Exception(
                        Utils.format("loading save from another mod (save: %s, active: %s)", saveMod, activeMod)));
            }

            if(fullLoad) {
                reset();
            }

            if (fullLoad && bundle.contains(TREASURY_DECAY)) {
                Treasury.restoreDecayedProbs(bundle);
            }

            Dungeon.gameId = bundle.optString(GAME_ID, Utils.UNKNOWN);

            // seed the stream from the saved seed (saves older than the seed feature
            // derive a stable per-save seed from the gameId), then jump to the exact
            // position saved with it. Saves that carry a seed but no position rewind
            // to the run's first roll - the only such builds never shipped.
            if (bundle.contains(RNG_SEED_HI) || bundle.contains(RNG_SEED_LO)) {
                rngSeed = ((long) bundle.optInt(RNG_SEED_HI, 0) << 32)
                        | (bundle.optInt(RNG_SEED_LO, 0) & 0xFFFFFFFFL);
            } else {
                rngSeed = Dungeon.gameId.hashCode();
            }
            Random.seedNewGame(rngSeed);
            if (bundle.contains(RNG_STATE_HI) || bundle.contains(RNG_STATE_LO)) {
                Random.setState(((long) bundle.optInt(RNG_STATE_HI, 0) << 32)
                        | (bundle.optInt(RNG_STATE_LO, 0) & 0xFFFFFFFFL));
            }

            EntityIdSource.setLastUsedId(bundle.optInt(LAST_USED_ID, 1));
            CharsList.restoreFromBundle(bundle);
            // a rankings preview must not move the live run's counter - new actors
            // would get keys above what a peer that never opened rankings hands out
            if (fullLoad) {
                Actor.reserveSeq(bundle.optInt(ACTOR_SEQ, 0));
            }

            // item status handlers must exist before pets are constructed:
            // mob loot defs (json or ctor) may build potions/wands/scrolls/rings
            Item.restoreScrollStatus(bundle);
            Item.restorePotionStatus(bundle);
            EquipableItem.restoreWandStatus(bundle);
            EquipableItem.restoreRingStatus(bundle);
            QuickSlot.restore(bundle);

            restoredFollowers.clear();
            for (Mob mob : bundle.getCollection(PETS, Mob.class)) {
                if (mob != null && mob.valid() && !CharsList.isDestroyed(mob.getId())) {
                    restoredFollowers.add(mob);
                }
            }

            chasmItems.clear();
            chasmItems.addAll(bundle.getCollection(CHASM_ITEMS, Item.class));
            chasmItemDepths.clear();
            for (int d : bundle.getIntArray(CHASM_ITEMS_DEPTHS)) {
                chasmItemDepths.add(d);
            }

            potionOfStrength = bundle.getInt(POS);
            scrollsOfUpgrade = bundle.getInt(SOU);
            arcaneStyli = bundle.getInt(AS);
            dewVial = bundle.getBoolean(DV);
            transmutation = bundle.getInt(WT);

            realtime = bundle.getBoolean(REALTIME);
            setChallenges(bundle.optInt(CHALLENGES, 0));
            setFacilitations(bundle.optInt(FACILITATIONS, 0));

            if (fullLoad) {
                chapters = new HashSet<>();
                int[] ids = bundle.getIntArray(CHAPTERS);
                for (int id : ids) {
                    chapters.add(id);
                }

                // old saves carry a QUESTS node with the java quest statics - it
                // is simply not read anymore; lua quest state resets silently
                // (accepted 16c ruling)

                Room.restoreRoomsFromBundle(bundle);
            }

            Bundle badges = bundle.getBundle(BADGES);
            if (!badges.isNull()) {
                Badges.loadLocal(badges);
            } else {
                Badges.reset();
            }

            String version = bundle.getString(VERSION);

            setHero((Hero) bundle.get(HERO));
            if (hero() == null) {
                setHero(CharsList.DUMMY_HERO);
                throw new TrackedRuntimeException("no hero in bundle");
            }

            party.clear();
            party.add(hero());
            for (Hero companion : bundle.getCollection(HEROES, Hero.class)) {
                if (companion != null && companion != hero()) {
                    party.add(companion);
                }
            }

            depth = bundle.getInt(DEPTH);

            Statistics.restoreFromBundle(bundle);
            Journal.restoreFromBundle(bundle);
            Logbook.restoreFromBundle(bundle);
            try {
                LuaEngine.require(LuaEngine.SCRIPTS_LIB_STORAGE).get("deserializeGameData").call(bundle.getString(SCRIPTS_DATA));
            } catch (Exception e) {
                // web luaj throws on serpent's intentionally-failing first compile
                // attempt instead of returning nil - degrade to default storage
                // state like the lua-side "or {}" fallback would
                EventCollector.logEvent("lua_deserializeGameData_failed");
            }

            moveTimeoutIndex = GamePreferences.limitTimeoutIndex(bundle.optInt(MOVE_TIMEOUT, Integer.MAX_VALUE));
        } finally {
            Random.exitDeterministicScope();
        }
    }

    private static void loadGame(String fileName, boolean fullLoad) throws IOException {
        // pending async save writes must land before anything reads saves -
        // outside the lock: holding stepLock across the drain freezes render
        // for no reason (T2 prework)
        SaveIO.flush(3000);
        synchronized (GameLoop.stepLock) {
            try {
                GameLoop.loadingOrSaving.incrementAndGet();

                val bundle = gameBundle(fileName);
                if (bundle.isPresent()) {
                    loadGameFromBundle(bundle.get(), fullLoad);
                }

                loadModData();

            } finally {
                GameLoop.loadingOrSaving.decrementAndGet();
            }
        }
    }

    @SneakyThrows
    private static void loadModData() {
        val modBundle = gameBundle(SaveUtils.modDataFile());
        if (modBundle.isPresent()) {
            try {
                LuaEngine.require(LuaEngine.SCRIPTS_LIB_STORAGE).get("deserializeModData").call(modBundle.get().getString(SCRIPTS_DATA));
            } catch (Exception e) {
                // see loadGameFromBundle - web luaj throws where serpent expects nil
                EventCollector.logEvent("lua_deserializeModData_failed");
            }
        }
    }

    @NotNull
    @SneakyThrows
    public static Level loadLevel(Position next) {
        // pending async save writes must land before anything reads saves -
        // outside the lock: holding stepLock across the drain freezes render
        // for no reason (T2 prework)
        SaveIO.flush(3000);
        synchronized (GameLoop.stepLock) {
            try {
                GameLoop.loadingOrSaving.incrementAndGet();

                String levelId = next.levelId;

                if (Dungeon.level != null) {
                    CharsList.remove(Dungeon.hero().getId());
                    for (var mob : Dungeon.level.mobs) {
                        CharsList.remove(mob.getId());
                    }
                    Dungeon.level = null;
                }

                DungeonGenerator.loadingLevel(next);

                String loadFrom = SaveUtils.depthFileForSave(heroClass,
                        DungeonGenerator.getLevelDepth(levelId),
                        DungeonGenerator.getLevelKind(levelId),
                        levelId);

                GLog.toFile("loading level: %s", loadFrom);


                if (DungeonGenerator.isStatic(levelId)) {
                    return newLevel(next);
                }

                try (InputStream input = FileSystem.getInputStream(loadFrom)) {
                    Bundle bundle = Bundle.read(input);

                    Level level = (Level) bundle.get("level");
                    try {
                        LuaEngine.require(LuaEngine.SCRIPTS_LIB_STORAGE).get("deserializeLevelData").call(bundle.getString(SCRIPTS_DATA));
                    } catch (Exception e) {
                        // see loadGameFromBundle - web luaj throws where
                        // serpent expects nil
                        EventCollector.logEvent("lua_deserializeLevelData_failed");
                    }

                    if (level == null) {
                        level = newLevel(next);
                    }

                    // old-format level saves keep hero pets inside the level file;
                    // move them to the game bundle store, dropping copies of pets
                    // that already exist - either pending in the game bundle or
                    // live on the current level (about to follow the hero)
                    for (Mob pet : Level.recoveredFollowers) {
                        boolean known = false;
                        for (Mob restored : restoredFollowers) {
                            if (restored.getEntityKind().equals(pet.getEntityKind())) {
                                known = true;
                                break;
                            }
                        }
                        if (!known && Dungeon.level != null) {
                            for (Mob live : Dungeon.level.mobs) {
                                if (live.isPet() && live.getEntityKind().equals(pet.getEntityKind())) {
                                    known = true;
                                    break;
                                }
                            }
                        }
                        if (!known) {
                            restoredFollowers.add(pet);
                        }
                    }
                    Level.recoveredFollowers.clear();

                    level.levelId = next.levelId;
                    initSizeDependentStuff(level.getWidth(), level.getHeight());
                    return level;
                } catch (FileNotFoundException ignore) {
                    return newLevel(next);
                }
            } finally {
                GameLoop.loadingOrSaving.decrementAndGet();
            }
        }
    }

    public static void deleteGame(boolean deleteLevels) {
        GLog.toFile("deleteGame");
        // pending writes must land BEFORE deletion, else a queued write would
        // resurrect the just-deleted save
        SaveIO.flush(3000);
        SaveUtils.deleteGameFile(heroClass);

        if (deleteLevels) {
            SaveUtils.deleteLevels(heroClass);
        }

        GamesInProgress.delete(heroClass);
    }

    public static Optional<Bundle> gameBundle(String fileName) throws IOException {
            try (InputStream input = FileSystem.getInputStream(fileName)) {
                return Optional.of(Bundle.read(input));
            } catch (FileNotFoundException ignore) {
            }

            return Optional.absent();
    }

    @LuaInterface
    public static void fail(String desc) {
        if (hero.getBelongings().getItem("Ankh") == null) {
            Rankings.INSTANCE.submit(Rankings.gameOver.LOSE, desc);
        }
    }

    public static void win(String desc, gameOver kind) {
        if (getChallenges() != 0) {
            Badges.validateChampion();
        }
        Rankings.INSTANCE.submit(kind, desc);
    }


    @LuaInterface
    public static void observe() {
        GameScene.observeRequest();
    }

    public static void observeImpl() {
        // simulation vision: what mobs can notice - union over the living
        // heroes plus the active eyes, untouched by hostility (a hostile hero
        // is still noticed by mobs). Per-viewer inside Level.updateFieldOfView
        // (MP step 3a).
        level.updateFieldOfView(hero.getControlTarget());

        if (level.noFogOfWar() || level.fovRevealAll()) {
            Arrays.fill(visible, true);
        } else if (anyHostile()) {
            // versus vision (MP step 3b): union over this player's viewer set
            // only, computed per viewer - allies' sight must not leak in once
            // someone plays against the rest
            Arrays.fill(visible, false);
            for (Hero viewer : viewerSet()) {
                if (!viewer.isAlive() || !level.cellValid(viewer.getPos())) {
                    continue;
                }
                level.computeViewerFov(viewer, viewerFovScratch);
                BArray.or(visible, viewerFovScratch, visible);
            }
        } else {
            // friendly co-op: the sim union already is the viewer union
            System.arraycopy(level.fieldOfView, 0, visible, 0, visible.length);
        }

        // exploration memory accumulates from the viewer set's vision; keeping
        // per-viewer-set mapped once hostile (hiding ally-explored cells) needs
        // saved per-set state - deferred to the order-log step (bd 062h)
        BArray.or(level.mapped, visible, level.mapped);

        GameScene.afterObserve();
    }

    private static void markActorsAsUnpassableIgnoreFov() {
        for (Char actor : Actor.chars.values()) {
            int pos = actor.getPos();
            passable[pos] = false;
        }
    }

    private static void markObjects(Char ch) {

        boolean ignoreDanger = ignoreDanger(ch);

        for (val objectLayer : level.objects.values()) {
            for (val object : objectLayer.values()) {
                int pos = object.getPos();

                if (!level.cellValid(pos)) {
                    EventCollector.logException("Invalid object " + object.getEntityKind());
                    level.remove(object);
                    continue;
                }

                if (object.nonPassable(ch)) {
                    passable[pos] = false;
                }

                if (!ignoreDanger && object.avoid()) {
                    passable[pos] = false;
                }

            }
        }
    }

    private static void markActorsAsUnpassable(Char ch, boolean[] visible) {
        int chPos = ch.getPos();
        for (Char actor : Actor.chars.values()) {
            int pos = actor.getPos();

            if (!level.cellValid(pos)) {
                GLog.debug("WTF?");
                return;
            }

            if (visible[pos] || level.adjacent(pos, chPos)) {
                if (actor instanceof Mob) {
                    passable[pos] = passable[pos] && !level.avoid[pos] && actor.getOwnerId() == ch.getId();
                }
            }
        }
    }


    public static int findPath(@NotNull Hero ch, int to, boolean[] pass, boolean[] visible) {

        int from = ch.getPos();

        if (level.adjacent(from, to)) {
            if (!(pass[to] || level.avoid[to])) {
                return Level.INVALID_CELL;
            }

            Char chr = null;

            if (level.fieldOfView[to]) {
                chr = Actor.findChar(to);
            }


            if (chr instanceof Mob) {
                Mob mob = (Mob) chr;
                if (mob.isPet()) {
                    return to;
                }
            }
            return chr == null ? to : Level.INVALID_CELL;
        }

        if (ignoreDanger(ch)) {
            BArray.or(pass, level.avoid, passable);
        } else {
            BArray.and_not(pass, level.avoid, passable);
        }

        markActorsAsUnpassable(ch, visible);

        markObjects(ch);

        return PathFinder.getStep(from, to, passable);
    }

    public static boolean ignoreDanger(@NotNull Char ch) {
        return ch.isFlying() || ch.buffLevel(BuffFactory.AMOK) > 0;
    }


    public static int findPath(@NotNull Char ch, int to, boolean[] pass) {

        int from = ch.getPos();

        if (level.adjacent(from, to)) {

            if (!(pass[to] || level.avoid[to])) {
                return Level.INVALID_CELL;
            }

            return Actor.findChar(to) == null ? to : Level.INVALID_CELL;
        }

        if (ch.isFlying() || ch.buffLevel(BuffFactory.AMOK) > 0) {
            BArray.or(pass, level.avoid, passable);
        } else {
            BArray.and_not(pass, level.avoid, passable);
        }

        markActorsAsUnpassableIgnoreFov();

        markObjects(ch);

        return PathFinder.getStep(from, to, passable);

    }

    public static int flee(Char ch, int from, boolean[] pass) {

        int cur = ch.getPos();

        if (ch.isFlying()) {
            BArray.or(pass, level.avoid, passable);
        } else {
            System.arraycopy(pass, 0, passable, 0, level.getLength());
        }

        markActorsAsUnpassableIgnoreFov();
        markObjects(ch);

        passable[cur] = true;

        return PathFinder.getStepBack(cur, from, passable);
    }

    public static Position currentPosition() {
        return new Position(hero.levelId, hero.getPos());
    }


    public static boolean isLoading() {
        return hero.invalid() || level == null || GameLoop.loadingOrSaving.get() > 0;
    }

    public static boolean realtime() {
        return realtime;
    }

    public static double moveTimeout() {
        if (ModQuirks.moveTimeout>0) {
            return ModQuirks.moveTimeout;
        }

        return GameLoop.MOVE_TIMEOUTS[moveTimeoutIndex];
    }

    public static void saveCurrentLevel() {
        saveLevel(getLevelSaveFile(currentPosition()), Dungeon.level);
    }


    public static void setFacilitation(int mask) {
        facilitations = facilitations | mask;
        setFacilitations(facilitations);
    }

    public static void resetFacilitation(int mask) {
        facilitations = facilitations & ~mask;
        setFacilitations(facilitations);
    }

    public static boolean setChallenge(int mask) {
        if (ModdingBase.inMod()) {
            if (mask == Challenges.NO_TOWN) {
                return false;
            }
        }

        challenges = challenges | mask;
        setChallenges(challenges);
        return true;
    }

    public static void resetChallenge(int mask) {
        challenges = challenges & ~mask;
        setChallenges(challenges);
    }

    public static void setChallenges(int challenges) {
        EventCollector.setSessionData(CHALLENGES, String.valueOf(challenges));
        Dungeon.challenges = challenges;
    }

    public static void setFacilitations(int facilitations) {
        EventCollector.setSessionData(FACILITATIONS, String.valueOf(facilitations));
        Dungeon.facilitations = facilitations;
    }

    public static boolean isPathVisible(int from, int to) {
        return isCellVisible(from) || isCellVisible(to);
    }

    @LuaInterface
    public static boolean isCellVisible(int cell) {
        if (level == null) {
            return false;
        }

        if (!level.cellValid(cell)) {
            EventCollector.logException(Utils.format("visibility check on %d", cell));
            return false;
        }
        // caveman: validate against the array itself - mid-transition level()
        // and visible[] can disagree (stale level passed 766 on a 256-cell
        // level) and the AIOOBE here killed the render thread.
        return visible != null && cell >= 0 && cell < visible.length && visible[cell];
    }

    public static boolean isNorthWallVisible(int cell) {
        if (!Dungeon.isIsometricMode()) {
            return isCellVisible(cell);
        }

        if (!isCellVisible(cell)) {
            return false;
        }

        int next_cell = cell + level.getWidth();
        if (!level.cellValid(next_cell)) {
            return true;
        }
        return isCellVisible(next_cell);
    }


    public static void onHeroLeaveLevel() {
        if (level != null) {
            level.unseal();
        }
    }

    // the tiles-kind dialog (scripts/windows/tilesKind.lua): has the player
    // answered the "new look" question yet
    @LuaInterface
    public static boolean tilesQuestionAsked() {
        return Preferences.INSTANCE.getBoolean(CommonPrefs.KEY_TILES_QUESTION_ASKED, false);
    }

    @LuaInterface
    public static void applyTilesMode(boolean newTiles) {
        Preferences.INSTANCE.put(CommonPrefs.KEY_TILES_QUESTION_ASKED, true);
        Preferences.INSTANCE.put(CommonPrefs.KEY_USE_ISOMETRIC_TILES, newTiles);
        setIsometricMode(newTiles);
    }

    public static void setIsometricMode(boolean isometricMode) {
        EventCollector.setSessionData("isometricMode", String.valueOf(isometricMode));
        Dungeon.isometricMode = isometricMode;
    }

}
