package com.nyrds.pixeldungeon.game;

import android.view.KeyEvent;
import com.nyrds.LuaInterface;
import com.nyrds.lua.LuaEngine;
import com.nyrds.platform.ConcurrencyProvider;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.PlatformAtomicInteger;
import com.nyrds.platform.audio.MusicManager;
import com.nyrds.platform.audio.Sample;
import com.nyrds.platform.game.Game;
import com.nyrds.platform.gfx.SystemText;
import com.nyrds.platform.gl.DrawStats;
import com.nyrds.platform.gl.Gl;
import com.nyrds.platform.gl.NoosaScript;
import com.nyrds.platform.input.Keys;
import com.nyrds.platform.input.PointerEvent;
import com.nyrds.platform.input.Touchscreen;
import com.nyrds.platform.util.TrackedRuntimeException;
import com.nyrds.util.ModdingMode;
import com.nyrds.util.ReportingExecutor;
import com.watabou.gltextures.TextureCache;
import com.watabou.noosa.Camera;
import com.watabou.noosa.Gizmo;
import com.watabou.noosa.Scene;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.scenes.InterlevelScene;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.utils.Random;
import com.watabou.utils.SystemTime;
import java.util.Collections;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import lombok.Getter;
import lombok.SneakyThrows;
import lombok.val;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;

public class GameLoop {

    private static final ConcurrencyProvider provider = new ConcurrencyProvider();
    public static PlatformAtomicInteger loadingOrSaving;
    public static final Object stepLock = provider.createLock();

    public static final double[] MOVE_TIMEOUTS = new double[]{250, 500, 1000, 2000, 5000, 10000, 30000, 60000, Double.POSITIVE_INFINITY};

    public static String version = Utils.EMPTY_STRING;
    public static int versionCode = 0;

    public static int width;
    public static int height;

    @SuppressWarnings("unused")
    public static volatile boolean softPaused = false;

    private final ReportingExecutor stepExecutor;
    private final ReportingExecutor executor;
    public ReportingExecutor soundExecutor;

    private final Queue<Runnable> uiTasks;

    private Class<? extends Scene> sceneClass;
    protected static int difficulty = Integer.MAX_VALUE;

    private static float timeScale = 1f;
    public static float elapsed = 0f;

    public int framesSinceInit;

    private static GameLoop instance;

    public Scene scene;
    protected boolean requestedReset = true;

    @Getter
    private static long monotoneMillis = 0;

    private long now;
    private long step;

    public Runnable doOnResume;

    public static boolean headless = false;

    public final Queue<PointerEvent> motionEvents;
    public final Queue<KeyEvent> keysEvents;


    public GameLoop(Class<? extends Scene> c) {
        super();
        instance = this;
        sceneClass = c;

        loadingOrSaving = provider.createAtomicInteger(0);
        stepExecutor = provider.createReportingExecutor();
        executor = provider.createReportingExecutor();
        soundExecutor = provider.createReportingExecutor();
        uiTasks = provider.createConcurrentLinkedQueue();
        motionEvents = provider.createConcurrentLinkedQueue();
        keysEvents = provider.createConcurrentLinkedQueue();
    }

    static public GameLoop instance() {
        return instance;
    }

    static public void pushUiTask(Runnable task) {
        if(instance()!= null) { // for headless mode
            instance().uiTasks.add(task);
        }
    }

    /**
     * Push a UI task and wait for it to complete (up to 5 seconds)
     * This is useful for debug endpoints that need to wait for game state changes
     *
     * @return true if the task ran, false if the 5s wait expired - a false means
     * the game loop is not draining uiTasks (dead render thread or a wedged
     * frame), callers must not treat their task as executed
     */
    static public boolean pushUiTaskAndWait(Runnable task) {
        if(instance() == null) { // for headless mode
            task.run();
            return true;
        }

        CountDownLatch latch = new CountDownLatch(1);

        // Wrap the task to count down the latch when done
        Runnable wrappedTask = () -> {
            try {
                task.run();
            } finally {
                latch.countDown();
            }
        };

        instance().uiTasks.add(wrappedTask);

        // Wait for the task to complete (up to 5 seconds)
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        return latch.getCount() == 0;
    }

    /**
     * Run every pending ui task WITHOUT the surrounding frame (update/draw
     * stay frozen). The platform loops skip onFrame while paused, and a
     * paused desktop window (focus loss - a QA harness resize steals focus
     * mid-sweep) used to wedge every debug endpoint for the 5s wait per
     * call, mass-failing whole audit passes (bd hpa1): the paused early
     * return in the platform Game.render calls this, so endpoints stay
     * answerable while the game itself is paused.
     */
    public void drainUiTasksOnly() {
        Runnable task;
        // uiTasks are UI-originated game mutations (window buttons, debug
        // endpoints) - part of the causal chain, so they draw from the
        // seeded stream like the logic step itself. stepLock serializes
        // against the in-flight logic step: the paused callers have no
        // lock held yet, the onFrame caller re-enters its own monitor.
        synchronized (stepLock) {
            Random.enterDeterministicScope();
            try {
                while ((task = uiTasks.poll()) != null) {
                    try {
                        task.run();
                    } catch (Throwable t) {
                        // a bad UI task must not kill the render thread:
                        // nothing catches above the loop, a thrown task
                        // wedged the whole game silently (a black screen
                        // with the web server still answering) - log and
                        // keep draining
                        EventCollector.logException(t);
                        GLog.w("UI task failed: %s", t.toString());
                    }
                }
            } finally {
                Random.exitDeterministicScope();
            }
        }
    }

    static public Future<?> stepExecute(Runnable task) {
        return instance().stepExecutor.submit(task);
    }

    static public void execute(Runnable task) {
        instance().executor.execute(task);
    }

    public static void setNeedSceneRestart() {
        if (!(instance().scene instanceof InterlevelScene)) {
            instance().requestedReset = true;
        }
    }

    public static float getDifficultyFactor() {
        switch (getDifficulty()) {
            case 0:
                return 1f;
            case 1:
            case 2:
                return 1.5f;
            case 3:
                return 2;
            default:
                return 1;
        }
    }

    @LuaInterface
    public static int getDifficulty() {
        return difficulty;
    }

    public static void addToScene(Gizmo gizmo) {
        GameLoop.pushUiTask(() -> {
            Scene scene = scene();
            if (scene != null) {
                scene.add(gizmo);
            }
        });
    }

    @LuaInterface
    public static Scene scene() {
        return instance().scene;
    }

    public static void switchScene(Class<? extends Scene> c) {
        instance().sceneClass = c;
        instance().requestedReset = true;
    }

    @LuaInterface
    public static void resetScene() {
        switchScene(instance().sceneClass);
    }

    static public void runOnMainThread(Runnable runnable) {
        pushUiTask(() -> {
            Game.instance().runOnUiThread(runnable);
        });
    }

    public void onResume() {
        now = 0;
        monotoneMillis = 0;

        SystemTime.tick();
        SystemTime.updateLastActionTime();

        SystemText.invalidate();
        // caveman: no TextureCache.clear() here. clear() is destructive since the
        // leak rounds (delete + releaseBitmapData per entry) - running it mid-scene
        // makes every stale SmartTexture holder re-bind a regenerated EMPTY texture,
        // which renders black (incomplete texture). The UI thread racing the GL
        // thread's onSurfaceCreated clear + scene restart on android resume left
        // fresh scene textures deleted with no further restart -> "black screen
        // patches, only restart helps" (bd 3tf). GL context loss is healed by the
        // scene restart that follows onSurfaceCreated/onSurfaceChanged, not by this.


        MusicManager.INSTANCE.enable(GamePreferences.music() && !GamePreferences.noSound);
        MusicManager.INSTANCE.resume();

        Sample.INSTANCE.enable(GamePreferences.soundFx() && !GamePreferences.noSound);
        Sample.INSTANCE.resume();

        if (doOnResume != null) {
            GameLoop.pushUiTask(() -> {
                doOnResume.run();
                doOnResume = null;
            });
        }
    }

    public void onFrame() {
        DrawStats.beginFrame();
        SystemTime.tick();
        long rightNow = SystemTime.now();
        step = Math.min((now == 0 ? 0 : rightNow - now), 250);
        now = rightNow;

        monotoneMillis += step;

        framesSinceInit++;

        synchronized (stepLock) {
            if (framesSinceInit > 2) {
                drainUiTasksOnly();

                if (!Game.softPaused && loadingOrSaving.get() == 0) {
                    try {
                        if (requestedReset) {
                            requestedReset = false;
                            switchScene(sceneClass.newInstance());
                            return;
                        }
                    } catch (LuaError e) {
                        EventCollector.logException(e, "GameLoop scene switch lua error: " + e.getMessage());
                        throw ModdingMode.modException(e);
                    } catch (Exception e) {
                        throw new TrackedRuntimeException(e);
                    }
                }
            }
        }

        if (framesSinceInit > 2 && !Game.softPaused && loadingOrSaving.get() == 0) {
            stepExecutor.execute(this::update);
        }

        if (headless) {
            return;
        }

        NoosaScript.get().resetCamera();
        Gl.clear();
        Gl.flush();

        synchronized (stepLock) {
            if (scene != null) {
                long d0 = System.nanoTime();
                scene.draw();
                DrawStats.noteSceneDrawNanos(System.nanoTime() - d0);
            }
        }
    }

    // caveman: snap-brm family - wedged update steps (deep lua/fiber work, scene
    // races) used to be invisible: no logs, UI frozen. the watchdog dumps all
    // thread stacks + memory when one update step runs too long.
    private static volatile long updateStartAt = 0L;
    private static volatile boolean watchdogStarted = false;

    // The mid-run "half the controls are dead" reports (bd xi8): the hero looks
    // busy forever while the world stands still. Nothing hangs, so the step
    // watchdog above never fires - this records WHICH gate holds the hero
    // (a forced cell selector, the hero out of the actor queue, an action that
    // never completes), once per episode. Diagnosis only: it changes nothing.
    private float stuckHeroTime = -1f;
    private int stuckHeroTicks = 0;
    private boolean stuckHeroReported = false;

    private void watchHeroStuck() {
        try {
            Scene scene = this.scene;
            boolean inRun = scene instanceof GameScene
                    && !Game.isPaused() && Dungeon.level != null && !Dungeon.isLoading();
            if (!inRun || Dungeon.realtime()) {
                stuckHeroTicks = 0;
                stuckHeroReported = false;
                return;
            }

            Hero hero = Dungeon.hero();
            String gate = heroStuckGate(hero);
            if (gate == null) {
                stuckHeroTicks = 0;
                stuckHeroReported = false;
                return;
            }

            float time = hero.actorTime();
            if (time != stuckHeroTime) {
                stuckHeroTime = time;
                stuckHeroTicks = 0;
                stuckHeroReported = false;
                return;
            }
            if (++stuckHeroTicks < 4 || stuckHeroReported) {   // 4 ticks = 20 s of no world time
                return;
            }
            stuckHeroReported = true;

            String state = "hero held by " + gate
                    + " for 20 s without world time: action=" + hero.getCurAction()
                    + " heroTime=" + hero.actorTime()
                    + " spriteMoving=" + (hero.hasSprite() && hero.getSprite().isMoving)
                    + " selector=" + GameScene.selectorListener()
                    + " depth=" + Dungeon.depth + " pos=" + hero.getPos()
                    + " actorQueue=" + Actor.queueState();
            GLog.toFile("WATCHDOG: %s", state);
            EventCollector.logException(new IllegalStateException(state));
        } catch (Throwable t) {
            GLog.toFile("WATCHDOG: hero stuck check failed: %s", t);
        }
    }

    // why the hero is not free to act, or null when nothing holds it
    private static String heroStuckGate(Hero hero) {
        if (hero == null || !hero.valid() || !hero.isAlive()) {
            return null;
        }
        if (GameScene.busy()) {
            return "a forced cell selector";
        }
        if (!Actor.inQueue(hero)) {
            return "the hero missing from the actor queue";
        }
        if (hero.getCurAction() != null) {
            return "an action that never completes";
        }
        return hero.isReady() ? null : "a not-ready hero";
    }

    private void startUpdateWatchdog() {
        if (watchdogStarted) {
            return;
        }
        watchdogStarted = true;
        Thread watchdog = new Thread(() -> {
            long lastDump = 0;
            int dumps = 0; // caveman: 3 dumps per stuck episode - a hung game must not grow logs forever
            while (true) {
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException e) {
                    return;
                }
                watchHeroStuck();

                long started = updateStartAt;
                if (started == 0) {
                    dumps = 0; // caveman: no step in flight - any stuck episode is over, budget resets
                    continue;
                }
                long stuckMs = System.currentTimeMillis() - started;
                if (stuckMs > 15000 && dumps < 3 && System.currentTimeMillis() - lastDump > 30000) {
                    dumps++;
                    lastDump = System.currentTimeMillis();
                    Runtime rt = Runtime.getRuntime();
                    GLog.toFile("WATCHDOG: update step stuck %d ms, mem used %dM/%dM - dumping all stacks",
                        stuckMs, (rt.totalMemory() - rt.freeMemory()) >> 20, rt.totalMemory() >> 20);
                    try {
                        Map<String, Integer> hist = Actor.classHistogram();
                        String top = hist.entrySet().stream()
                            .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                            .limit(8)
                            .map(e -> e.getKey() + " x" + e.getValue())
                            .collect(Collectors.joining(", "));
                        GLog.toFile("WATCHDOG: %d actors; top: %s", Actor.count(), top);
                        GLog.toFile("WATCHDOG: %s", Actor.queueState());
                    } catch (Throwable t) {
                        GLog.toFile("WATCHDOG: histogram failed: %s", t);
                    }
                    Game.dumpThreadStacks();
                }
            }
        }, "update-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    @SneakyThrows
    public void update() {
        startUpdateWatchdog();
        updateStartAt = System.currentTimeMillis();
        try {
            runUpdateStep();
        } finally {
            updateStartAt = 0;
        }
    }

    // codes currently held down - the scene reads this to auto-repeat
    // movement at hero turns. OS auto-repeat events (android key repeats)
    // never reach the dispatch: a press fires exactly once per physical
    // key press, "next event waits for the key up"
    public static final Set<Integer> heldKeys =
            Collections.newSetFromMap(new ConcurrentHashMap<Integer, Boolean>());

    // a release can be lost when the window loses focus mid-press: without
    // this that key stays "held" forever and its presses read as auto-repeat
    public static void forgetHeldKeys() {
        heldKeys.clear();
    }

    private static void trackHeldKey(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            heldKeys.add(event.getKeyCode());
        } else if (event.getAction() == KeyEvent.ACTION_UP) {
            heldKeys.remove(event.getKeyCode());
        }
    }

    private void runUpdateStep() {
        // input dispatch + scene update are THE game-logic scope: everything
        // inside consumes the seeded stream, visuals outside never do
        Random.enterDeterministicScope();
        try {
            synchronized (stepLock) {

                Keys.processEvent(new KeyEvent(Keys.Key.BEGIN_OF_FRAME, KeyEvent.ACTION_DOWN));

                while (!motionEvents.isEmpty()) {
                    val event = motionEvents.poll();
                    if (event != null) {
                        Touchscreen.processEvent(event);
                    }
                }

                while (!keysEvents.isEmpty()) {
                    val event = keysEvents.poll();
                    if (event != null) {
                        // desktop/libGDX delivers the OS auto-repeat as fresh
                        // ACTION_DOWN events without a repeat count: a down for a
                        // key that is already held is one, by definition
                        if (event.getRepeatCount() > 0
                                || (event.getAction() == KeyEvent.ACTION_DOWN && heldKeys.contains(event.getKeyCode()))) {
                            continue;
                        }
                        trackHeldKey(event);
                        Keys.processEvent(event);
                    }
                }

                Keys.processEvent(new KeyEvent(Keys.Key.END_OF_FRAME, KeyEvent.ACTION_DOWN));

                elapsed = timeScale * step * 0.001f;
                if (scene != null) {
                    scene.update();
                }
                Camera.updateAll();
            }
        } finally {
            Random.exitDeterministicScope();
        }
    }

    private void switchScene(Scene requestedScene) {
        TextureCache.clear();
        Camera.reset();

        if (scene != null) {
            EventCollector.setSessionData("pre_scene", scene.getClass().getSimpleName());
            scene.destroy();
        }
        scene = requestedScene;
        scene.create();
        EventCollector.setSessionData("scene", scene.getClass().getSimpleName());

        elapsed = 0f;
        timeScale = 1f;

        Game.syncAdsState();
    }

    public static void setDifficulty(int difficulty) {
        GameLoop.difficulty = difficulty;
    }

    @LuaInterface
    public static void callByGlobalId(int callbackId, Object... params) {
        // Get the global callbacks table from Lua
        LuaValue callbacks = LuaEngine.getGlobals().get("ItemSelectionCallbacks");
        
        // If the callbacks table exists and has the callback ID
        if (callbacks != null && callbacks.istable()) {
            LuaValue callback = callbacks.get(callbackId);
            if (callback != null && callback.isfunction()) {
                // Convert Java objects to Lua values
                LuaValue[] luaParams = new LuaValue[params.length];
                for (int i = 0; i < params.length; i++) {
                    luaParams[i] = CoerceJavaToLua.coerce(params[i]);
                }
                
                // Call the Lua callback function
                callback.invoke(luaParams);
                
                // Remove the callback from the table to prevent memory leaks
                callbacks.set(callbackId, LuaValue.NIL);
            }
        }
    }

    // lua-side modal dialogs (scripts/lib/window.lua) keep their callbacks in
    // _G.WindowCallbacks under a counter id. One-shot: the consuming dispatch
    // serves only the widgets whose window dies with the interaction - the
    // hide-on-click button (the click hides first, the callback runs after)
    // and the onHide hook itself. window.lua frees the sticky widgets' ids on
    // their window's hide, so nothing leaks here either way.
    @LuaInterface
    public static void callWindowCallback(int callbackId, Object... params) {
        if (invokeWindowCallback(callbackId, params)) {
            LuaEngine.getGlobals().get("WindowCallbacks").set(callbackId, LuaValue.NIL);
        }
    }

    // the repeatable dispatch for the sticky widgets - grids, icontext rows,
    // image/icon buttons and sticky buttons live on windows that stay open
    // and must keep answering taps (the one-shot dispatch left every bag tap
    // after the first one dead - bd r2hp)
    public static void callWindowCallbackPersistent(int callbackId, Object... params) {
        invokeWindowCallback(callbackId, params);
    }

    private static boolean invokeWindowCallback(int callbackId, Object... params) {
        LuaValue callbacks = LuaEngine.getGlobals().get("WindowCallbacks");

        if (callbacks != null && callbacks.istable()) {
            LuaValue callback = callbacks.get(callbackId);
            if (callback != null && callback.isfunction()) {
                LuaValue[] luaParams = new LuaValue[params.length];
                for (int i = 0; i < params.length; i++) {
                    luaParams[i] = CoerceJavaToLua.coerce(params[i]);
                }

                callback.invoke(luaParams);
                return true;
            }
        }
        return false;
    }

    // the settings widgets (checkbox/selector/slider in ScriptedWindow) fire
    // REPEATEDLY and hand a new label back: the callback stays registered and
    // the first result returns to the java caller (a string applies as the
    // widget label)
    public static LuaValue callWindowCallbackRet(int callbackId, Object... params) {
        LuaValue callbacks = LuaEngine.getGlobals().get("WindowCallbacks");

        if (callbacks != null && callbacks.istable()) {
            LuaValue callback = callbacks.get(callbackId);
            if (callback != null && callback.isfunction()) {
                LuaValue[] luaParams = new LuaValue[params.length];
                for (int i = 0; i < params.length; i++) {
                    luaParams[i] = CoerceJavaToLua.coerce(params[i]);
                }

                return callback.invoke(luaParams).arg1();
            }
        }
        return LuaValue.NIL;
    }
}