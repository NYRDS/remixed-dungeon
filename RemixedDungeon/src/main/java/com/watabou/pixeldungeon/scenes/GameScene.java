
package com.watabou.pixeldungeon.scenes;

import android.view.KeyEvent;
import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.effects.CustomClipEffect;
import com.nyrds.pixeldungeon.effects.EffectsFactory;
import com.nyrds.pixeldungeon.effects.ParticleEffect;
import com.nyrds.pixeldungeon.effects.ZapEffect;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.game.KeyBindings;
import com.nyrds.pixeldungeon.levels.LevelTools;
import com.nyrds.pixeldungeon.levels.TestLevel;
import com.nyrds.pixeldungeon.levels.objects.LevelObject;
import com.nyrds.pixeldungeon.levels.objects.sprites.LevelObjectSprite;
import com.nyrds.pixeldungeon.mechanics.spells.SpellHelper;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.utils.DungeonGenerator;
import com.nyrds.pixeldungeon.windows.ScriptedWindow;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.audio.MusicManager;
import com.nyrds.platform.audio.Sample;
import com.nyrds.platform.game.Game;
import com.nyrds.platform.input.Keys;
import com.nyrds.platform.util.PUtil;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.platform.util.TrackedRuntimeException;
import com.nyrds.util.ModError;
import com.nyrds.util.ModdingBase;
import com.nyrds.util.Util;
import com.nyrds.util.WeakOptional;
import com.watabou.noosa.Camera;
import com.watabou.noosa.ColorBlock;
import com.watabou.noosa.Gizmo;
import com.watabou.noosa.Group;
import com.watabou.noosa.Image;
import com.watabou.noosa.SkinnedBlock;
import com.watabou.noosa.Text;
import com.watabou.noosa.Visual;
import com.watabou.noosa.particles.DummyEmitter;
import com.watabou.noosa.particles.Emitter;
import com.watabou.pixeldungeon.Assets;
import com.watabou.pixeldungeon.Badges;
import com.watabou.pixeldungeon.ClassicDungeonTilemap;
import com.watabou.pixeldungeon.CustomLayerTilemap;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.DungeonTilemap;
import com.watabou.pixeldungeon.FogOfWar;
import com.watabou.pixeldungeon.Statistics;
import com.watabou.pixeldungeon.XyzDungeonTilemap;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.CharUtils;
import com.watabou.pixeldungeon.actors.blobs.Blob;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.actors.hero.HeroClass;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.actors.mobs.WalkingType;
import com.watabou.pixeldungeon.effects.BannerSprites;
import com.watabou.pixeldungeon.effects.BlobEmitter;
import com.watabou.pixeldungeon.effects.EmoIcon;
import com.watabou.pixeldungeon.effects.Flare;
import com.watabou.pixeldungeon.effects.Ripple;
import com.watabou.pixeldungeon.effects.SpellSprite;
import com.watabou.pixeldungeon.effects.SystemFloatingText;
import com.watabou.pixeldungeon.items.Heap;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.items.bags.Bag;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.levels.RegularLevel;
import com.watabou.pixeldungeon.levels.TerrainFlags;
import com.watabou.pixeldungeon.levels.features.Chasm;
import com.watabou.pixeldungeon.sprites.CharSprite;
import com.watabou.pixeldungeon.sprites.DiscardedItemSprite;
import com.watabou.pixeldungeon.sprites.ItemSprite;
import com.watabou.pixeldungeon.ui.AttackIndicator;
import com.watabou.pixeldungeon.ui.Banner;
import com.watabou.pixeldungeon.ui.BusyIndicator;
import com.watabou.pixeldungeon.ui.GameLog;
import com.watabou.pixeldungeon.ui.HealthIndicator;
import com.watabou.pixeldungeon.ui.Icons;
import com.watabou.pixeldungeon.ui.InformerCellListener;
import com.watabou.pixeldungeon.ui.QuickSlot;
import com.watabou.pixeldungeon.ui.ResumeIndicator;
import com.watabou.pixeldungeon.ui.StatusPane;
import com.watabou.pixeldungeon.ui.Toast;
import com.watabou.pixeldungeon.ui.Toolbar;
import com.watabou.pixeldungeon.ui.Window;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.pixeldungeon.windows.WndBag;
import com.watabou.pixeldungeon.windows.WndKeys;
import com.watabou.pixeldungeon.windows.WndTitledMessage;
import com.watabou.utils.PointF;
import com.watabou.utils.Random;
import java.util.HashSet;
import java.util.LinkedHashSet;
import lombok.Setter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;


public class GameScene extends PixelScene {

    private static final float MAX_BRIGHTNESS = 1.22f;
    public static final CellSelector.Listener informer = new InformerCellListener();

    private static volatile GameScene scene;

    // Flag to hide UI for clean screenshots
    public static boolean hideUI = false;

    private SkinnedBlock water;

    private DungeonTilemap logicTiles;

    private DungeonTilemap baseTiles;

    @Nullable
    private DungeonTilemap doorTiles;

    @Nullable
    private DungeonTilemap roofTiles;

    private FogOfWar fog;

    private static CellSelector cellSelector;

    private Group terrain;
    private Group ripples;
    private Group bottomEffects;
    private Group objects;
    private Group objectEffects;
    private Group heaps;
    private Group mobs;
    private Group emitters;
    private Group effects;
    private Group gases;
    private Group spells;
    private Group topMobs;
    private Group statuses;
    private Group emoicons;


    //ui elements
    private Toolbar toolbar;
    private StatusPane statusPane;
    private Toast prompt;
    private AttackIndicator attack;
    private ResumeIndicator resume;
    private GameLog log;
    private BusyIndicator busy;

    private volatile boolean sceneCreated = false;
    private float waterSx = 0, waterSy = -5;
    private boolean mapBuildingComplete = false;


    public void updateUiCamera() {
        statusPane.setSize(uiCamera.width, 0);
        toolbar.setRect(0, uiCamera.height - toolbar.height(), uiCamera.width, toolbar.height());
        attack.setPos(uiCamera.width - attack.width(), toolbar.top() - attack.height());
        resume.setPos(uiCamera.width - resume.width(), attack.top() - resume.height());
        log.setRect(0, toolbar.contentTop(), attack.left(), 0);
        busy.setX(1);
        busy.setY(statusPane.bottom() + 2);
    }


    static public void playLevelMusic() {
        if (Dungeon.level == null) {
            EventCollector.logException("attempt to play music on null level");
            return;
        }
        MusicManager.INSTANCE.play(Dungeon.level.music(), true);
    }

    @Override
    public void create() {
        Level level = Dungeon.level;

        if (level == null) {
            throw new TrackedRuntimeException("Trying to create GameScene when level is nil!");
        }

        Hero hero = Dungeon.hero();

        if (hero.invalid()) {
            // caveman: Crashlytics c212c8b3, chronic since 31.1 - restore sometimes leaves
            // hero DummyChar/INVALID_ID; crashing here kills the app on every launch, title
            // screen keeps the save reachable and the run restartable
            EventCollector.logException(new TrackedRuntimeException("Trying to create GameScene when hero is invalid!"));
            GameLoop.switchScene(TitleScene.class);
            return;
        }

        createGameScene(level, hero);
    }

    public void createGameScene(@NotNull Level level, @NotNull Hero hero) {
        mapBuildingComplete = false;
        playLevelMusic();

        LevelTools.upgradeMap(level);
        GamePreferences.lastClass(hero.getHeroClass().classIndex());

        super.create();

        Camera.main.zoom((float) (defaultZoom + GamePreferences.zoom()));

        scene = this;

        createTerrain(level);

        bottomEffects = new Group();
        add(bottomEffects);

        objects = new Group();
        objects.sort = true;
        add(objects);

        objectEffects = new Group();
        add(objectEffects);

        heaps = new Group();
        add(heaps);

        if (doorTiles != null) {
            add(doorTiles);
        }

        emitters = new Group();
        effects = new Group();
        emoicons = new Group();

        mobs = new Group();
        mobs.sort = true;
        topMobs = new Group();  // mobs that are drawn on top of walls
        topMobs.sort = true;

        for (Heap heap : level.allHeaps()) { //so carcases cloud ne loaded
            addHeapSprite(heap);
            heap.addActors();
        }

        add(mobs);

        // hack to save bugged saves...
        // MUST stay insertion-ordered (LinkedHashSet like Level.restoreFromBundle
        // builds): a plain HashSet iterates in identity-hash order, so every
        // consumer of level.mobs from here on - the onSpawn buff-attach pass
        // right below, save bundling, AI scans - saw a run-dependent mob order,
        // which scrambled buff seqKey allocation and split det_soak twins
        // (bd vfs4)
        LinkedHashSet<Mob> filteredMobs = new LinkedHashSet<>();
        boolean buggedSave = false;
        for (Mob mob : level.mobs) {
            if (level.cellValid(mob.getPos())) {
                filteredMobs.add(mob);
            } else {
                buggedSave = true;
            }
        }

        if (buggedSave) {
            EventCollector.logException("bugged save mob.pos==-1");
        }

        level.mobs = filteredMobs;

        for (Mob mob : level.mobs) {
            if (Statistics.amuletObtained) {
                if (!mob.friendly(hero)) {
                    mob.beckon(hero.getPos());
                }
            }
            mob.regenSprite();
        }

        add(emitters);
        add(effects);

        gases = new Group();
        add(gases);

        for (Blob blob : level.blobs.values()) {
            blob.emitter = null;
            addBlobSprite(blob);
        }

        fog = new FogOfWar(level.getWidth(), level.getHeight());

        if (level.noFogOfWar()) {
            level.reveal();
        }

        spells = new Group();
        add(spells);

        if (roofTiles != null) {
            add(roofTiles);
        }

        add(topMobs);

        fog.updateVisibility(Dungeon.visible, level.visited, level.mapped);
        add(fog);

        statuses = new Group();
        add(statuses);

        add(emoicons);

        brightness(GamePreferences.brightness());

        add(new HealthIndicator());


        statusPane = new StatusPane(hero, level);
        statusPane.camera = uiCamera;
        statusPane.setSize(uiCamera.width, 0);
        if (!hideUI) add(statusPane);

        toolbar = new Toolbar(hero);
        toolbar.camera = uiCamera;
        toolbar.setRect(0, uiCamera.height - toolbar.height(), uiCamera.width, toolbar.height());
        if (!hideUI) add(toolbar);

        attack = new AttackIndicator(hero);
        attack.camera = uiCamera;
        attack.setPos(uiCamera.width - attack.width(), toolbar.top() - attack.height());
        if (!hideUI) add(attack);

        resume = new ResumeIndicator(hero);
        resume.camera = uiCamera;
        resume.setPos(uiCamera.width - resume.width(), attack.top() - resume.height());
        if (!hideUI) add(resume);

        log = new GameLog();
        log.camera = uiCamera;
        // above the small action buttons, not just the quickslot strip (bd ini0)
        log.setRect(0, toolbar.contentTop(), attack.left(), 0);
        if (!hideUI) add(log);

        if (Dungeon.depth < Statistics.deepestFloor) {
            GLog.i(StringsManager.getVar(R.string.GameScene_WelcomeBack), Dungeon.depth);
        } else {
            GLog.i(StringsManager.getVar(R.string.GameScene_Welcome), Dungeon.depth);
            Sample.INSTANCE.play(Assets.SND_DESCEND);
        }
        switch (level.getFeeling()) {
            case CHASM:
                GLog.w(StringsManager.getVar(R.string.GameScene_Chasm));
                break;
            case WATER:
                GLog.w(StringsManager.getVar(R.string.GameScene_Water));
                break;
            case GRASS:
                GLog.w(StringsManager.getVar(R.string.GameScene_Grass));
                break;
            default:
        }

        if (level instanceof RegularLevel
                && ((RegularLevel) level).secretHint) {
            GLog.w(StringsManager.getVar(R.string.GameScene_Secrets));
        }
        if (Dungeon.nightMode && !Dungeon.bossLevel()) {
            GLog.w(StringsManager.getVar(R.string.GameScene_NightMode));
        }

        busy = new BusyIndicator();
        busy.camera = uiCamera;
        busy.setX(1);
        busy.setY(statusPane.bottom() + 18);
        if (!hideUI) add(busy);

        sceneCreated = true;

        InterlevelScene.Mode appearMode = InterlevelScene.mode;
        InterlevelScene.mode = InterlevelScene.Mode.CONTINUE;

        Actor.add(hero);
        hero.regenSprite();
        // inactive party members are ordinary chars standing on the level:
        // their sprites are rebuilt with the scene like everyone else's
        for (Hero companion : Dungeon.heroes()) {
            if (companion != hero) {
                companion.regenSprite();
            }
        }
        //it is a chance for another level change right here if level entrance is at CHASM for example
        switch (appearMode) {
            case RESURRECT:
                CharUtils.appear(hero, level.entrance);
                new Flare(8, 32).color(0xFFFF66, true).show(hero.getHeroSprite(), 2f);
                break;
            case RETURN:
                CharUtils.appear(hero, hero.getPos());
                break;
            case FALL:
                Chasm.heroLand(hero);
                break;
            case DESCEND:

                DungeonGenerator.showStory(level);

                if (hero.isAlive() && !level.isSafe() && Dungeon.depth != 22 && Dungeon.depth != 1) {
                    Badges.validateNoKilling();
                }
                break;
            default:
        }

        Camera.main.setTarget(hero.getHeroSprite());

        level.activateScripts();

        LevelTools.upgradeMap(level);

        level.addVisuals(this);

        for (var lo : level.getAllLevelObjects()) {
            lo.lo_sprite.clear();
            addLevelObjectSprite(lo);
            lo.addedToScene();
        }

        for (var mob : level.getCopyOfMobsArray()) {
            mob.onSpawn(level);
        }

        mapBuildingComplete = true; // Epic level gen compatibility speedup
        updateMap();


        fadeIn();
        Actor.fixTime();

        Dungeon.observe();
        hero.updateSprite();
        hero.readyAndIdle();
        QuickSlot.refresh(hero);

        for (Hero companion : Dungeon.heroes()) {
            if (companion != hero) {
                companion.updateSprite();
            }
        }

        //doSelfTest();

        final double moveTimeout = Dungeon.moveTimeout();
        final boolean realtime = Dungeon.realtime();

        if (realtime || moveTimeout < Double.POSITIVE_INFINITY) {

            String msg = "";
            if (realtime) {
                msg += StringsManager.getVar(R.string.WrnExperimental_realtime);
            } else {
                msg += Utils.format(R.string.WrnExperimental_moveTimeout, (int) moveTimeout);
            }

            msg += "\n\n";
            msg += StringsManager.getVar(R.string.WrnExperimental_hint);

            add(new WndTitledMessage(Icons.get(Icons.ALERT),
                    StringsManager.getVar(R.string.WrnExperimental_title),
                    msg
            ));
        }

        // level build leaves a big allocation burst behind; let the runtime
        // collect it here (loading screen still up) instead of mid-combat on
        // the player's first attack
        PUtil.gcHint();
    }

    private void createTerrain(Level level) {
        if (terrain != null) {
            remove(terrain);
            remove(roofTiles);
            remove(doorTiles);
        }


        terrain = new Group();
        add(terrain);
        sendToBack(terrain);

        water = new SkinnedBlock(level.getWidth() * DungeonTilemap.SIZE,
                level.getHeight() * DungeonTilemap.SIZE, level.getWaterTex());

        waterSx = DungeonGenerator.getLevelProperty(level.levelId, "waterSx", waterSx);
        waterSy = DungeonGenerator.getLevelProperty(level.levelId, "waterSy", waterSy);

        terrain.add(water);

        ripples = new Group();
        terrain.add(ripples);

        String logicTilesAtlas = level.getProperty("tiles_logic", "");

        if (!logicTilesAtlas.isEmpty()) {
            logicTiles = new ClassicDungeonTilemap(level, logicTilesAtlas);
            terrain.add(logicTiles);
        }

        if (!level.customTiles()) {
            baseTiles = DungeonTilemap.factory(level);

            if (baseTiles instanceof XyzDungeonTilemap) {
                doorTiles = ((XyzDungeonTilemap) baseTiles).doorTilemap();
                roofTiles = ((XyzDungeonTilemap) baseTiles).roofTilemap();
            }

        } else {
            CustomLayerTilemap tiles = new CustomLayerTilemap(level, Level.LayerId.Base);
            tiles.addLayer(Level.LayerId.Deco);
            tiles.addLayer(Level.LayerId.Deco2);
            baseTiles = tiles;

            tiles = new CustomLayerTilemap(level, Level.LayerId.Roof_Base);
            tiles.addLayer(Level.LayerId.Roof_Deco);
            tiles.setTransparent(true);
            roofTiles = tiles;
        }
        terrain.add(baseTiles);

        if (cellSelector != null) {
            remove(cellSelector);
        }

        if (spells != null) {
            if (roofTiles != null) {
                addAfter(roofTiles, spells);
            }
            if (doorTiles != null) {
                addAfter(doorTiles, heaps);
            }
        }
        add(cellSelector = new CellSelector(baseTiles));
    }

    private void doSelfTest() {
        final Level level = Dungeon.level;
        if (Util.isDebug()) {
            for (int i = 0; i < level.map.length; ++i) {
                level.tileDescByCell(i);
                level.tileNameByCell(i);
            }

            GLog.debug(Dungeon.hero().immunities().toString());
            //GLog.toFile(StringsManager.missingStrings.toString());

            if (!(level instanceof TestLevel) && !ModdingBase.inMod()) {
                for (var lo : level.getAllLevelObjects()) {
                    int pos = lo.getPos();
                    if (!TerrainFlags.is(level.map[pos], TerrainFlags.PASSABLE)) {
                        throw new ModError(Utils.format("%s on a non-passable cell %d (%d) . level %s", lo.getEntityKind(), pos, level.map[pos], level.levelId));
                    }

                    if (level.pit[pos]) {
                        throw new ModError(Utils.format("%s on a pit cell %d. level %s", lo.getEntityKind(), pos, level.levelId));
                    }
                }
            }
        }

        if (level instanceof TestLevel) {
            TestLevel testLevel = (TestLevel) level;
            testLevel.runEquipTest();
            testLevel.runMobsTest();
            testLevel.reset();
        }
    }

    public void destroy() {
        sceneCreated = false;
        scene = null;
        CharUtils.clearMarkers(); // markers pin destroyed-scene images if a scene swap interrupts targeting
        super.destroy();
    }

    @Override
    public void pause() {
        synchronized (GameLoop.stepLock) {
            if (!Game.softPaused) {
                Dungeon.save(false);
            }
        }
    }

    private static boolean observeRequested = false;

    private static int sizeMismatchFrames = 0;

    public static void observeRequest() {
        observeRequested = true;
    }

    @Override
    public void update() {
        if (!sceneCreated) {
            return;
        }

        final Hero hero = Dungeon.hero();

        if (hero.invalid()) {
            return;
        }

        if (Dungeon.isLoading()) {
            return;
        }

        if (!Dungeon.level.cellValid(hero.getPos())) {
            return;
        }

        // A level switch resizes the size-dependent arrays (Dungeon.
        // initSizeDependentStuff) and swaps Dungeon.level in separate steps on
        // the game thread - a frame landing in between sees a mismatch for a
        // few ms and must just be skipped, not reported (bd snap-brm). A
        // mismatch that persists for a second is a real bug and still is.
        int cellCount = Dungeon.level.map.length;
        if (Dungeon.visible.length != cellCount || fog.getLength() != cellCount) {
            if (++sizeMismatchFrames > 60) {
                EventCollector.logException(
                        new TrackedRuntimeException(Utils.format("Dungeon.visible %d / fog %d != level %d",
                                Dungeon.visible.length, fog.getLength(), cellCount)));
            }
            return;
        }
        sizeMismatchFrames = 0;

        super.update();

        // hideUI is read once, at scene creation (the members are only added
        // when it is off). /debug/toggle_ui flips the flag on a LIVE scene,
        // so it is re-applied here - after the children's update(), which is
        // where busy/attack/resume set their own visibility
        if (hideUI) {
            hideHud();
        }

        water.offset(waterSx * GameLoop.elapsed, waterSy * GameLoop.elapsed);

        Actor.process(GameLoop.elapsed);

        // caveman: per-frame tick for level scripts (real-time). safe no-op if a script has no onStep.
        if (Dungeon.level != null) {
            Dungeon.level.onStep();
        }

        processMovementCmds();

        if (hero.isReady() && !hero.paralysed) {
            log.newLine();
        }

        if (observeRequested) {
            Dungeon.observeImpl();
        }
    }

    @Override
    protected void onBackPressed() {
        // ESC while aiming cancels the targeting first (touch uses the same
        // intent - mayBeCanceled gates the forced selectors like confusions)
        if (cellSelector != null && cellSelector.listener != null
                && !cellSelector.defaultListener() && cellSelector.listener.mayBeCanceled()) {
            cellSelector.cancel();
            return;
        }
        ScriptedWindow.show("wndInGameMenu");
    }

    @Override
    protected void onMenuPressed() {
        if (Dungeon.hero().isReady()) {
            selectItem(Dungeon.hero(), null, WndBag.Mode.ALL, null);
        }
    }


    private static int tx, ty, ox, oy;

    // buffered walk command: the frame cursor stores a delta vs the hero pos,
    // processMovementCmds fires it only at the hero's own turn - a tap while
    // busy is not dropped, a held key walks one step per hero turn
    private int[] pendingMove;

    private long lastCrosshairMove;
    private static final long CROSSHAIR_REPEAT_MS = 150;
    // a normal keypress is held for 100-200ms: the held-repeat must not
    // turn every deliberate tap into a double step
    private static final long CROSSHAIR_REPEAT_DELAY_MS = 350;
    private long crosshairRepeatDelayUntil;

    // commands fire only at the hero's turn: buffered taps flush when the hero
    // goes ready; held movement keys auto-fire the next step the same way
    // (walk-with-keys-held adapts to hero state); the targeting crosshair
    // repeats on a fixed interval while a movement key is held
    // last issued walk command - the held-repeat stops when a command made
    // no progress (no step, no turn spent), e.g. pushing into a wall
    private int lastFlushPos = -1;
    private float lastFlushTime = -1;
    private long lastNoProgressAt = 0;
    private static final long NO_PROGRESS_RETRY_MS = 400;

    private void processMovementCmds() {
        Hero hero = Dungeon.hero();
        if (!isSceneReady() || Dungeon.level == null || !hero.isAlive()) {
            pendingMove = null;
            return;
        }

        if (Window.anyWindowOpen()) {
            return; // modal UI owns the keyboard; the buffer keeps waiting
        }

        if (targetingActive()) {
            pendingMove = null; // the selector belongs to the targeter now
            int[] held = heldMovementDelta();
            if (held != null && crosshairRepeatDue()) {
                moveCrosshair(held[0], held[1]);
            }
            return;
        }

        // hero mid-turn or mid-walk-animation: the next cmd waits. curAction
        // is the load-bearing check - isReady() alone is true while a walk
        // animation is still playing, and re-issuing then (nextAction drops
        // the turn mid-flight) wedges the hero out of the actor loop
        if (hero.paralysed || !hero.isReady() || hero.getCurAction() != null) {
            return;
        }

        boolean tap = pendingMove != null;
        int[] delta = tap ? pendingMove : heldMovementDelta();
        pendingMove = null;
        if (delta == null) {
            return;
        }

        Level level = Dungeon.level;
        int x = Util.clamp(level.cellX(hero.getPos()) + delta[0], 0, level.getWidth() - 1);
        int y = Util.clamp(level.cellY(hero.getPos()) + delta[1], 0, level.getHeight() - 1);
        int cell = level.cell(x, y);
        if (cell == hero.getPos()) {
            return;
        }

        int nowPos = hero.getPos();
        float nowTime = hero.actorTime();

        if (!tap && nowPos == lastFlushPos && nowTime == lastFlushTime) {
            // held-repeat: the previous command produced no step and no turn
            // (blocked by a wall or an occupied cell) - stop the walk instead
            // of re-issuing the same no-op every frame. Deliberate taps go.
            // Retry at a bump cadence so the walk resumes when the obstacle
            // (a wandering NPC, a closing door) clears.
            long wallClock = System.currentTimeMillis();
            if (wallClock - lastNoProgressAt < NO_PROGRESS_RETRY_MS) {
                return;
            }
            lastNoProgressAt = wallClock;
        } else {
            lastNoProgressAt = 0;
        }
        lastFlushPos = nowPos;
        lastFlushTime = nowTime;

        handleCell(cell);
    }

    // sum of the currently held movement keys (W+D = diagonal), null if none
    private int[] heldMovementDelta() {
        int dx = 0, dy = 0;
        for (int code : GameLoop.heldKeys) {
            int[] move = movementDelta(code);
            if (move != null) {
                dx = Util.clamp(dx + move[0], -1, 1);
                dy = Util.clamp(dy + move[1], -1, 1);
            }
        }
        return (dx != 0 || dy != 0) ? new int[]{dx, dy} : null;
    }

    private boolean crosshairRepeatDue() {
        long now = System.currentTimeMillis();
        if (now < crosshairRepeatDelayUntil || now - lastCrosshairMove < CROSSHAIR_REPEAT_MS) {
            return false;
        }
        lastCrosshairMove = now;
        return true;
    }

    // keyboard targeting crosshair (desktop): translucent marker over the
    // aimed cell while a non-default selector listener is active
    private static final int CROSSHAIR_COLOR = 0x60FF4030;
    private ColorBlock crosshair;
    private int crosshairCell = -1;
    private Mob cycleAnchor;

    private boolean targetingActive() {
        return cellSelector != null && cellSelector.listener != null && !cellSelector.defaultListener();
    }

    private void enterCrosshair(int cell) {
        if (crosshair == null) {
            crosshair = new ColorBlock(DungeonTilemap.SIZE, DungeonTilemap.SIZE, CROSSHAIR_COLOR);
            crosshair.camera = cellSelector.camera;
            add(crosshair);
        }
        crosshairCell = cell;
        updateCrosshairPos();
    }

    private void exitCrosshair() {
        if (crosshair != null) {
            crosshair.killAndErase();
            crosshair = null;
        }
        crosshairCell = -1;
    }

    private void updateCrosshairPos() {
        if (crosshair != null && crosshairCell != -1) {
            PointF pos = DungeonTilemap.tileToWorld(crosshairCell);
            // setX/setY, not the raw fields - Visual caches its matrix and only
            // rebuilds it when dirtyMatrix flips, so raw writes freeze the
            // marker at its creation tile
            crosshair.setX(pos.x);
            crosshair.setY(pos.y);
        }
    }

    private void moveCrosshair(int dx, int dy) {
        if (crosshairCell == -1) {
            return;
        }
        Level level = Dungeon.level;
        int x = Util.clamp(level.cellX(crosshairCell) + dx, 0, level.getWidth() - 1);
        int y = Util.clamp(level.cellY(crosshairCell) + dy, 0, level.getHeight() - 1);
        crosshairCell = level.cell(x, y);
        updateCrosshairPos();
    }

    // Tab inside targeting: jump the crosshair to the next visible hostile
    private void cycleCrosshairTarget() {
        Mob current = (Mob) Actor.findChar(crosshairCell);
        Mob best = null;
        Mob first = null;
        boolean afterCurrent = false;
        for (Mob mob : Dungeon.level.mobs) {
            if (!Dungeon.visible[mob.getPos()] || mob.friendly(Dungeon.hero())) {
                continue;
            }
            if (first == null) {
                first = mob;
            }
            if (afterCurrent && best == null) {
                best = mob;
            }
            if (mob == current) {
                afterCurrent = true;
            }
        }
        Mob target = best != null ? best : first;
        if (target != null) {
            cycleAnchor = target;
            crosshairCell = target.getPos();
            updateCrosshairPos();
        }
    }

    private Mob nearestVisibleEnemy() {
        Mob best = null;
        int bestDist = Integer.MAX_VALUE;
        Hero hero = Dungeon.hero();
        Level level = Dungeon.level;
        for (Mob mob : Dungeon.level.mobs) {
            if (!Dungeon.visible[mob.getPos()] || mob.friendly(hero)) {
                continue;
            }
            int dx = level.cellX(hero.getPos()) - level.cellX(mob.getPos());
            int dy = level.cellY(hero.getPos()) - level.cellY(mob.getPos());
            int dist = Math.max(Math.abs(dx), Math.abs(dy));
            if (dist < bestDist) {
                bestDist = dist;
                best = mob;
            }
        }
        return best;
    }

    // any key that moves a cursor (rebindable WASD + fixed arrows/numpad) -
    // shared by the targeting crosshair, the walk cursor and the held-key
    // auto-repeat
    static int[] movementDelta(int keyCode) {
        return KeyBindings.anyMovementDelta(keyCode);
    }

    private void handleTargetingKey(int keyCode) {
        int[] move = movementDelta(keyCode);
        if (move != null) {
            moveCrosshair(move[0], move[1]);
            // the press counts as a move: the held-key repeat waits its
            // interval from here instead of stepping again on the next frame
            lastCrosshairMove = System.currentTimeMillis();
            crosshairRepeatDelayUntil = lastCrosshairMove + CROSSHAIR_REPEAT_DELAY_MS;
            return;
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_TAB:
                cycleCrosshairTarget();
                break;
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_DPAD_CENTER:
                if (crosshairCell != -1) {
                    cellSelector.select(crosshairCell);
                }
                break;
            default:
        }
    }

    @Override
    protected void onKeyPressed(int keyCode) {
        if (!isSceneReady()) {
            return;
        }

        if (targetingActive()) {
            handleTargetingKey(keyCode);
            return;
        }

        Hero hero = Dungeon.hero();
        Level level = Dungeon.level;

        // the walk cursor accumulates regardless of the hero state - a tap
        // while busy is buffered (pendingMove) and fires at the hero's own
        // turn in processMovementCmds instead of being dropped
        switch (keyCode) {
            case Keys.Key.BEGIN_OF_FRAME:
                int pos = hero.getPos();
                tx = ox = level.cellX(pos);
                ty = oy = level.cellY(pos);
                return;

            case Keys.Key.END_OF_FRAME:
                tx = Util.clamp(tx, ox-1,ox+1);
                ty = Util.clamp(ty,oy-1, oy+1);
                if(tx != ox || ty != oy) {
                    pendingMove = new int[]{tx - ox, ty - oy};
                    tx = ox; //BEGIN_OF_FRAME could be consumed by active window.
                    ty = oy;
                }
                return;

            default:
                int[] move = movementDelta(keyCode);
                if (move != null) {
                    tx += move[0];
                    ty += move[1];
                    return;
                }
        }

        // the turn-consuming and UI commands run only at the hero's turn
        if (!hero.isReady()) {
            return;
        }

        // rebindable action keys (fixed DPAD/numpad movement and the digits
        // stay in the switch above)
        if (keyCode == KeyBindings.Action.INVENTORY.code()) {
            selectItem(hero, null, WndBag.Mode.ALL, null);
            return;
        }
        if (keyCode == KeyBindings.Action.SPELLS.code()) {
            GameScene.show(ScriptedWindow.show("wndHeroSpells", hero, null));
            return;
        }
        if (keyCode == KeyBindings.Action.EXAMINE.code()) {
            hero.selectCell(informer);
            return;
        }
        if (keyCode == KeyBindings.Action.SEARCH.code()) {
            hero.search(true);
            return;
        }
        if (keyCode == KeyBindings.Action.REST.code()) {
            hero.rest(false);
            return;
        }
        if (keyCode == KeyBindings.Action.HERO.code()) {
            GameScene.show(ScriptedWindow.show("charWnd", hero, hero));
            return;
        }
        if (keyCode == KeyBindings.Action.TAB_TARGET.code()) {
            // look at the nearest hostile: examine targeting with the
            // crosshair on it, Tab cycles inside the selector
            Mob enemy = nearestVisibleEnemy();
            if (enemy != null) {
                hero.selectCell(informer);
                enterCrosshair(enemy.getPos());
            }
            return;
        }
        if (keyCode == KeyBindings.Action.HELP.code()) {
            GameScene.show(new WndKeys());
            return;
        }
    }

    public void brightness(boolean value) {

        float levelLimit = Math.min(Dungeon.level.getProperty("maxBrightness", MAX_BRIGHTNESS),
                DungeonGenerator.getLevelProperty(Dungeon.level.levelId, "maxBrightness", MAX_BRIGHTNESS));


        float brightnessValue = value ? Math.min(MAX_BRIGHTNESS, levelLimit) : 1.0f;

        water.brightness(brightnessValue);
        baseTiles.brightness(brightnessValue);

        if (logicTiles != null) {
            logicTiles.brightness(brightnessValue);
        }

        if (roofTiles != null) {
            roofTiles.brightness(brightnessValue);
        }
    }

    private void addLevelObjectSprite(@NotNull LevelObject obj) {
        obj.lo_sprite = WeakOptional.of((LevelObjectSprite) objects.recycle(LevelObjectSprite.class));
        obj.lo_sprite.ifPresent(sprite -> sprite.reset(obj));
        obj.addedToScene();
    }

    private void addHeapSprite(@NotNull Heap heap) {
        ItemSprite sprite = heap.sprite = (ItemSprite) heaps.recycle(ItemSprite.class);
        sprite.revive();
        sprite.link(heap);
        sprite.setIsometricShift(true);
        heaps.add(sprite);
    }

    private void addDiscardedSprite(@NotNull Heap heap) {
        ItemSprite sprite = heap.sprite = (DiscardedItemSprite) heaps.recycle(DiscardedItemSprite.class);
        sprite.setIsometricShift(true);
        sprite.revive();
        sprite.link(heap);
        sprite.setIsometricShift(true);
        heaps.add(sprite);
    }

    private static void addBlobSprite(final Blob gas) {
        if (isSceneReady())
            if (gas.emitter == null) {
                scene.gases.add(new BlobEmitter(gas));
            }
    }

    public void prompt(String text, Image icon) {

        if (prompt != null) {
            prompt.killAndErase();
            prompt = null;
        }

        if (text != null) {
            prompt = new CellSelectorToast(text, icon);
            prompt.camera = uiCamera;
            prompt.setPos((uiCamera.width - prompt.width()) / 2, uiCamera.height - 60);
            add(prompt);
        }
    }

    @LuaInterface
    public static void showBanner(Banner banner) {
        if (isSceneReady()) {
            banner.camera = uiCamera;
            banner.setX(align(uiCamera, (uiCamera.width - banner.width) / 2));
            banner.setY(align(uiCamera, (uiCamera.height - banner.height) / 3));
            scene.add(banner);
        }
    }

    // -------------------------------------------------------

    public static void add(Blob gas) {
        if (isSceneReady()) {
            Actor.add(gas);
            addBlobSprite(gas);
        }
    }

    public static void add(LevelObject obj) {
        if (isSceneReady()) {
            scene.addLevelObjectSprite(obj);
        }
    }

    public static void add(Heap heap) {
        if (isSceneReady()) {
            scene.addHeapSprite(heap);
        }
    }

    public static void discard(Heap heap) {
        if (isSceneReady()) {
            scene.addDiscardedSprite(heap);
        }
    }

    @Setter
    private static boolean forceAllowSpriteCreation = false;

    public static boolean mayCreateSprites() {
        return scene != null || forceAllowSpriteCreation;
    }

    public static boolean isSceneReady() {
        return scene != null && !Game.isPaused() && !Dungeon.isLoading();
    }

    public static void add(EmoIcon icon) {
        if (isSceneReady()) {
            scene.emoicons.add(icon);
        }
    }

    public static void effect(Visual effect) {
        if (isSceneReady()) {
            scene.effects.add(effect);
        }
    }

    public static void zapEffect(int from, int to, String zapEffect) {
        if (isSceneReady()) {
            ZapEffect.zap(scene.effects, from, to, zapEffect);
        }
    }


    @LuaInterface
    public static Group particleEffect(String effectName, int cell) {
        if (isSceneReady()) {
            if (!Dungeon.level.cellValid(cell)) {
                throw new TrackedRuntimeException(Utils.format("Invalid cell %d for particle effect %s", cell, effectName));
            }

            Group effect = ParticleEffect.addToCell(effectName, cell);
            effect.setIsometricShift(Dungeon.isIsometricMode());
            scene.add(effect);
            return effect;
        }
        return new Group();
    }

    @LuaInterface
    public static CustomClipEffect clipEffect(int cell, int layer, String effectName) {

        CustomClipEffect effect = EffectsFactory.getEffectByName(effectName);
        effect.place(cell);
        if (isSceneReady()) {
            switch (layer) {
                case 0:
                    scene.bottomEffects.add(effect);
                    break;
                case 1:
                    scene.effects.add(effect);
                    break;
                case 2:
                    scene.objectEffects.add(effect);
                    break;
                default:
                    GLog.n("Bad layer %d for %s", layer, effectName);
            }
        }
        effect.setIsometricShift(true);
        effect.playAnimOnce();
        return effect;
    }

    public static Ripple ripple(int pos) {
        Ripple ripple = (Ripple) scene.ripples.recycle(Ripple.class);
        ripple.reset(pos);
        return ripple;
    }

    public static SpellSprite spellSprite() {
        return (SpellSprite) scene.spells.recycle(SpellSprite.class);
    }

    @NotNull
    public static Emitter emitter() {
        if (isSceneReady()) {
            Emitter emitter = (Emitter) scene.emitters.recycle(Emitter.class);
            emitter.revive();
            return emitter;
        } else {
            return new DummyEmitter();
        }
    }

    public static Text status() {
        return (SystemFloatingText) scene.statuses.recycle(SystemFloatingText.class);
    }

    public static void pickUp(Item item) {
        if (isSceneReady()) {
            scene.toolbar.pickup(item);
        }
    }

    public static void updateMap() {
        if (isSceneReady() && scene.mapBuildingComplete) {
            scene.baseTiles.updateAll();
        }
    }

    // cells of the base tile map that no longer match the level (benchmark check)
    public static int staleBaseTileCount() {
        if (isSceneReady() && scene.baseTiles instanceof XyzDungeonTilemap) {
            return ((XyzDungeonTilemap) scene.baseTiles).staleCells();
        }
        return 0;
    }

    public static void updateMap(int cell) {
        if (isSceneReady() && scene.mapBuildingComplete) {
            final Level level = Dungeon.level;
            if (level.cellValid(cell)) {
                scene.baseTiles.updateCell(cell, level);
            } else {
                EventCollector.logException(Utils.format("Attempt to update invalid %d on %s", cell, level.levelId));
            }
        }
    }

    public static void updateMapPair(int cell) {
        if (isSceneReady()) {
            final Level level = Dungeon.level;
            scene.baseTiles.updateCell(cell, level);
            final int cellN = cell - level.getWidth();
            if (level.cellValid(cellN)) {
                scene.baseTiles.updateCell(cellN, level);
            }
        }
    }

    @LuaInterface
    public static void discoverTile(int pos) {
        if (isSceneReady()) {
            scene.baseTiles.discover(pos);
        }
    }

    public static void showNow(Window wnd) {
        cancelCellSelector();
        if (isSceneReady() && scene.sceneCreated) {
            scene.add(wnd);
        }
    }

    public static void show(Window wnd) {
        cancelCellSelector();
        if (isSceneReady() && scene.sceneCreated) {
            GameLoop.pushUiTask(() -> scene.add(wnd));
        }
    }

    public static void afterObserve() {
        if (isSceneReady() && scene.sceneCreated) {
            final Level level = Dungeon.level;

            // an observe only moves the mapped flags: let the map refresh the
            // cells affected instead of rebuilding every cell on every step
            scene.baseTiles.updateChanged();
            scene.fog.updateVisibility(Dungeon.visible, level.visited, level.mapped);

            for (Mob mob : level.mobs) {
                mob.getSprite().setVisible(Dungeon.visible[mob.getPos()]);
            }

            observeRequested = false;
        }
    }

    public static void flash(int color) {
        if (isSceneReady()) {
            scene.fadeIn(0xFF000000 | color, true);
        }
    }

    public static void gameOver() {
        if (isSceneReady()) {

            Banner gameOver = new Banner(BannerSprites.get(BannerSprites.Type.GAME_OVER));
            gameOver.show(0x000000, 1f);
            showBanner(gameOver);

            Sample.INSTANCE.play(Assets.SND_DEATH);
        }
    }

    public static void bossSlain() {
        if (isSceneReady() && Dungeon.hero().isAlive()) {
            Banner bossSlain = new Banner(BannerSprites.get(BannerSprites.Type.BOSS_SLAIN));
            bossSlain.show(0xFFFFFF, 0.3f, 5f);
            showBanner(bossSlain);

            Sample.INSTANCE.play(Assets.SND_BOSS);
        }
    }

    @LuaInterface
    public static void handleCell(int cell) {
        if (isSceneReady()) {
            cellSelector.select(cell);
        }
    }

    public static void selectCell(CellSelector.Listener listener, Char selector) {

        if (listener == cellSelector.listener && selector == cellSelector.selector) {
            return;
        }

        if (isSceneReady()) {

            if (cellSelector != null && cellSelector.listener != null && cellSelector.listener != defaultCellListener) {
                cellSelector.listener.onSelect(null, cellSelector.selector);
            }

            cellSelector.listener = listener;
            cellSelector.selector = selector;

            if (listener == defaultCellListener || listener == null) {
                scene.exitCrosshair();
            } else {
                scene.enterCrosshair(Dungeon.hero().getPos());
            }

            scene.prompt(listener.prompt(), listener.icon());
            script.runOptional("selectCell");
        }
    }

    public static boolean busy(){
        if(cellSelector != null && cellSelector.listener != null) {
            return !cellSelector.listener.mayBeCanceled();
        }
        return false;
    }

    // the live cell selector's listener (diagnostics), "none" when the default one is up
    public static String selectorListener() {
        return cellSelector == null || cellSelector.listener == null || cellSelector.defaultListener()
                ? "none" : cellSelector.listener.getClass().getName();
    }

    public static boolean cancelCellSelector() {
        if (cellSelector != null) {
            cellSelector.cancel();
            return true;
        } else {
            return false;
        }
    }

    public static void selectItemFromBag(WndBag.Listener listener, Bag bag, WndBag.Mode mode, String title) {
        cancelCellSelector();
        WndBag.select(Dungeon.hero(), bag, listener, mode, title, null);
    }

    public static void selectItem(Char selector, WndBag.Listener listener, WndBag.Mode mode, String title) {
        selectItem(selector, listener, mode, title, null);
    }

    public static void selectItem(Char selector, WndBag.Listener listener, WndBag.Mode mode, String title, String[] entityNames) {
        cancelCellSelector();
        WndBag.selectLastBag(selector, listener, mode, title, entityNames);
    }

    public static void selectSpell(SpellHelper.SpellListener listener) {
        cancelCellSelector();
        ScriptedWindow.show("wndHeroSpells", Dungeon.hero(), listener);
    }

    static public boolean cancel() {
        Hero hero = Dungeon.hero();

        if (hero.valid()) {
            hero.next();
            if (hero.getCurAction() != null || hero.restoreHealth) {

                hero.setCurAction(null);
                hero.restoreHealth = false;
                return true;
            } else {
                return cancelCellSelector();
            }
        }
        return false;
    }

    public static void ready() {
        selectCell(defaultCellListener, Dungeon.hero());
        QuickSlot.cancel();
    }

    private static final CellSelector.Listener defaultCellListener = new DefaultCellListener();

    public void updateToolbar(boolean reset) {
        if (toolbar != null) {

            if (reset) {
                toolbar.destroy();

                toolbar = new Toolbar(Dungeon.hero());
                toolbar.camera = uiCamera;
            }

            toolbar.setRect(0, uiCamera.height - toolbar.height(), uiCamera.width, toolbar.height());
            add(toolbar);

            if (attack != null) {
                attack.camera = uiCamera;
                attack.setPos(uiCamera.width - attack.width(), toolbar.top() - attack.height());
                attack.update();
            }
            if (resume != null) {
                resume.camera = uiCamera;
                resume.setPos(uiCamera.width - resume.width(), attack.top() - resume.height());
                resume.update();
            }
        }
    }

    // live counterpart of the hideUI gate at scene creation. Hiding is
    // re-applied every update (see update()); showing restores only the
    // members that never touch their own visibility - attack/resume/busy
    // decide theirs in their update()
    public void applyHideUI() {
        if (hideUI) {
            hideHud();
            return;
        }
        if (statusPane != null) {
            statusPane.setVisible(true);
        }
        if (toolbar != null) {
            toolbar.setVisible(true);
        }
        if (log != null) {
            log.setVisible(true);
        }
    }

    private void hideHud() {
        if (statusPane != null) {
            statusPane.setVisible(false);
        }
        if (toolbar != null) {
            toolbar.setVisible(false);
        }
        if (attack != null) {
            attack.setVisible(false);
        }
        if (resume != null) {
            resume.setVisible(false);
        }
        if (log != null) {
            log.setVisible(false);
        }
        if (busy != null) {
            busy.setVisible(false);
        }
    }

    @Override
    public void resume() {
        super.resume();

        if (Dungeon.heroClass == HeroClass.NONE) { // no active game in progress
            GameLoop.switchScene(TitleScene.class);
            return;
        }

        InterlevelScene.Do(InterlevelScene.Mode.CONTINUE);
    }

    public static void addMobSpriteDirect(Char chr, CharSprite sprite) {
        if (isSceneReady()) {
            if (chr.getWalkingType() == WalkingType.WALL || chr.getWalkingType() == WalkingType.ABSOLUTE) {
                scene.topMobs.add(sprite);
            } else {
                scene.mobs.add(sprite);
            }
        }
    }

    @Nullable
    public static Group getMobsLayer() {
        if (isSceneReady()) {
            return scene.mobs;
        }
        return null;
    }

    public static void addToMobLayer(Gizmo gizmo) {
        if (isSceneReady()) {
            scene.mobs.add(gizmo);
        }
    }

    public static Image getTile(int cell) {
        Image ret;

        if (scene.roofTiles != null) {
            ret = scene.roofTiles.tile(cell);

            if (ret != null) {
                return ret;
            }
        }

        ret = scene.baseTiles.tile(cell);
        if (ret != null) {
            return ret;
        }

        return scene.logicTiles.tile(cell);
    }

    static public boolean defaultCellSelector() {
        if (isSceneReady()) {
            return cellSelector.defaultListener();
        }
        return true;
    }

    @LuaInterface
    static DungeonTilemap getBaseTiles() {
        if (isSceneReady()) {
            return scene.baseTiles;
        }
        throw new IllegalStateException("Scene not ready");
    }

    @LuaInterface
    public static void updateFog() {
        if (isSceneReady() && scene.fog != null && Dungeon.level != null) {
            scene.fog.updateVisibility(Dungeon.visible, Dungeon.level.visited, Dungeon.level.mapped);
        }
    }

}
