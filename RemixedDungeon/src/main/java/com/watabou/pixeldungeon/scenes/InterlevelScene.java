
package com.watabou.pixeldungeon.scenes;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.utils.CharsList;
import com.nyrds.pixeldungeon.utils.DungeonGenerator;
import com.nyrds.pixeldungeon.utils.Position;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.audio.MusicManager;
import com.nyrds.platform.storage.SaveUtils;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.GuiProperties;
import com.watabou.noosa.Camera;
import com.watabou.noosa.Text;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.pixeldungeon.windows.WndError;
import com.watabou.utils.Random;
import java.util.Collection;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import lombok.SneakyThrows;
import org.jetbrains.annotations.Nullable;

@LuaInterface
public class InterlevelScene extends PixelScene {

    private static final float TIME_TO_FADE = 0.3f;
    private static boolean rescueMode = false;

    public enum Mode {
        DESCEND, ASCEND, CONTINUE, RESURRECT, RETURN, FALL
    }

    public static Mode mode;

    public static Position returnTo;

    // a caller-supplied DESCEND destination (debug descend_to): descend() otherwise
    // resolves the next level from the tile under the hero and never looked at it
    private static Position descendTarget;

    public static boolean fallIntoPit;

    private enum Phase {
        FADE_IN, STATIC, FADE_OUT, ERROR
    }

    private Phase phase;
    private float timeLeft;

    private Text message;

    private Future<?> levelChanger;

    volatile private String error = null;

    /** Latch that signals when the current InterlevelScene's LevelChanger has finished loading the level. */
    private static volatile CountDownLatch levelLoadedLatch = null;

    class LevelChanger implements Runnable {

        @SneakyThrows
        @Override
        public void run() {
            CountDownLatch latchRef = levelLoadedLatch;
            // level gen/load/switch consume the seeded stream even though this
            // runs off the logic step thread - keep it deterministic
            Random.enterDeterministicScope();
            try {
                switch (mode) {
                    case DESCEND:
                        descend();
                        break;
                    case ASCEND:
                        ascend();
                        break;
                    case CONTINUE:
                        restoreAtPosition(null);
                        break;
                    case RESURRECT:
                        resurrect();
                        break;
                    case RETURN:
                        returnTo();
                        break;
                    case FALL:
                        fall();
                        break;
                }
            } catch (Throwable e) {
                GLog.w("LevelChanger error: %s", e.toString());
                EventCollector.logException(e, "LevelChanger/" + mode);
                // a failed load leaves Dungeon.level null - without a fallback the scene
                // wedges into "GameScene when level is nil" on every frame
                if (Dungeon.level == null) {
                    rescue(new Exception(e));
                }
            } finally {
                Random.exitDeterministicScope();
                descendTarget = null;
                if (latchRef != null) {
                    latchRef.countDown();
                }
            }
       }
    }

    static public void Do(InterlevelScene.Mode mode) {

        Level level = Dungeon.level;
        Hero hero = Dungeon.hero();

        if(GameLoop.scene() instanceof GameScene && level !=null && hero.valid()) { // not game start
            hero.getSprite().completeForce();
            for(Mob mob: level.getCopyOfMobsArray()) {
                mob.getSprite().completeForce();
            }
        }

        InterlevelScene.mode = mode;
        // Only create a new latch if one wasn't already armed by a caller
        if (levelLoadedLatch == null) {
            levelLoadedLatch = new CountDownLatch(1);
        }
        GameLoop.switchScene(InterlevelScene.class);
    }

    /**
     * Arms a latch that will be counted down once the LevelChanger finishes loading the new level.
     * Call this BEFORE scheduling InterlevelScene.Do() via pushUiTask, then await() on the returned latch.
     */
    static public java.util.concurrent.CountDownLatch armLevelLoadedLatch() {
        levelLoadedLatch = new java.util.concurrent.CountDownLatch(1);
        return levelLoadedLatch;
    }

    /**
     * Schedule InterlevelScene transition on the GL thread and wait for level load completion.
     * This is the preferred method for debug endpoints to trigger level changes.
     */
    static public void scheduleAndWait(Mode mode, Position position, String logMessage) {
        java.util.concurrent.CountDownLatch latch = armLevelLoadedLatch();
        returnTo = position;
        descendTarget = mode == Mode.DESCEND ? position : null;
        GameLoop.pushUiTask(() -> {
            Do(mode);
            GLog.i(logMessage);
        });
        try {
            latch.await(10, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void create() {
        super.create();

        String text = Utils.EMPTY_STRING;
        switch (mode) {
            case DESCEND:
                text = StringsManager.getVar(R.string.InterLevelScene_Descending);
                break;
            case ASCEND:
                text = StringsManager.getVar(R.string.InterLevelScene_Ascending);
                break;
            case CONTINUE:
                text = StringsManager.getVar(R.string.InterLevelScene_Loading);
                break;
            case RESURRECT:
                text = StringsManager.getVar(R.string.InterLevelScene_Resurrecting);
                break;
            case RETURN:
                text = StringsManager.getVar(R.string.InterLevelScene_Returning);
                break;
            case FALL:
                text = StringsManager.getVar(R.string.InterLevelScene_Falling);
                break;
        }

        message = PixelScene.createText(text, GuiProperties.titleFontSize());
        message.setX((Camera.main.width - message.width()) / 2);
        message.setY((Camera.main.height - message.height()) / 2);
        add(message);

        phase = Phase.FADE_IN;
        timeLeft = TIME_TO_FADE;

        levelChanger = GameLoop.stepExecute(new LevelChanger());
    }

    @Override
    public void update() {
        super.update();

        if(phase == Phase.ERROR) {
            return;
        }

        float p = timeLeft / TIME_TO_FADE;

        if (error != null) {
            add(new WndError(error) {
                public void onBackPressed() {
                    super.onBackPressed();
                    GameLoop.switchScene(TitleScene.class);
                }
            });
            phase = Phase.ERROR;
            error = null;
        }

        switch (phase) {
            case FADE_IN:
                message.alpha(1 - p);
                if ((timeLeft -= GameLoop.elapsed) <= 0) {
                    if (error == null) {
                        phase = Phase.STATIC;
                        timeLeft = TIME_TO_FADE;
                    } else {
                        phase = Phase.STATIC;
                    }
                }
                break;

            case FADE_OUT:
                message.alpha(p);

                if (mode == Mode.CONTINUE
                        || (mode == Mode.DESCEND && Dungeon.depth == 1)) {
                    MusicManager.INSTANCE.volume(p);
                }
                if ((timeLeft -= GameLoop.elapsed) <= 0) {
                    GameLoop.switchScene(GameScene.class);
                }
                break;

            case STATIC:
                if (script.runOptional("interlevel", true, mode.name(), levelChanger.isDone()) && levelChanger.isDone()) {
                    phase = Phase.FADE_OUT;
                }
                break;
        }
    }

    private void descend() {
        Actor.fixTime();

        Collection<Mob> followers = CharsList.emptyMobList;

        if (Dungeon.hero().invalid()) {
            Dungeon.level = null;
            Dungeon.init();
        } else {
            Dungeon.onHeroLeaveLevel();
            Dungeon.save(false);
            followers = Level.mobsFollowLevelChange(Mode.DESCEND);
        }

        Position next;
        Position thisPosition = Dungeon.currentPosition();
        Level newLevel;

        next = descendTarget != null ? descendTarget : DungeonGenerator.descend(thisPosition);
        descendTarget = null;

        if(next == null) {
            restoreAtPosition(thisPosition);
            return;
        }

        Dungeon.depth = DungeonGenerator.getLevelDepth(next.levelId);
        newLevel = Dungeon.loadLevel(next);

        Dungeon.switchLevel(newLevel,
                newLevel.entrance,
                followers);
    }

    private void fall() {

        Actor.fixTime();

        Dungeon.hero()._stepBack();
        Dungeon.onHeroLeaveLevel();
        Dungeon.save(false); // for auto save

        Collection<Mob> followers = Level.mobsFollowLevelChange(Mode.FALL);

        Position next = DungeonGenerator.descend(Dungeon.currentPosition());
        Dungeon.depth = DungeonGenerator.getLevelDepth(next.levelId);

        Level level = Dungeon.loadLevel(next);

        Dungeon.switchLevel(level,
                fallIntoPit ? level.pitCell() : level.randomRespawnCell(),
                followers);
    }

    private void ascend() {
        Actor.fixTime();

        Dungeon.onHeroLeaveLevel();
        Dungeon.save(false);
        Collection<Mob> followers = Level.mobsFollowLevelChange(Mode.ASCEND);

        Position next = DungeonGenerator.ascend(Dungeon.currentPosition());

        Dungeon.depth = DungeonGenerator.getLevelDepth(next.levelId);

        Level level = Dungeon.loadLevel(next);

        int exitIndex = -(next.cellId + 1);

        Dungeon.switchLevel(level,
                level.getExit(exitIndex),
                followers);
    }

    private void returnTo() {

        Actor.fixTime();

        Dungeon.onHeroLeaveLevel();
        Dungeon.save(false);
        Collection<Mob> followers = Level.mobsFollowLevelChange(Mode.RETURN);


        Dungeon.depth = DungeonGenerator.getLevelDepth(returnTo.levelId);

        Level level = Dungeon.loadLevel(returnTo);

        returnTo.computeCell(level);

        Dungeon.switchLevel(level,
                returnTo.cellId,
                followers);
    }

    private void rescue(Exception cause) {
        if (!rescueMode) {
            rescueMode = true;

            EventCollector.logException(cause, "enter rescue mode");

            if (tryLoadFromSlot(SaveUtils.getAutoSave())) return;
            if (tryLoadFromSlot(SaveUtils.getPrevSave())) return;


            GameLoop.switchScene(TitleScene.class);

            return;
        }
        EventCollector.logException(cause,"rescue failed");
        // the localized class title: name() is the raw enum constant
        error = Utils.format(R.string.Interlevel_BackupSaveError, Dungeon.heroClass.title());
    }

    private boolean tryLoadFromSlot(String slot) {
        try {
            if (SaveUtils.slotUsed(slot,Dungeon.heroClass)) {
                SaveUtils.loadGame(slot,Dungeon.heroClass);
                return true;
            }
        } catch (Exception e) {
            EventCollector.logException(e, slot);
        }
        return false;
    }


    private void restoreAtPosition(@Nullable Position restorePos) {
        Actor.fixTime();
        Actor.clearActors();

        try {
            Dungeon.loadGame();

            if(restorePos == null) {
                restorePos = Dungeon.currentPosition();
            }

            Level level = Dungeon.loadLevel(restorePos);

            Dungeon.switchLevel(level, Dungeon.hero().getPos(), Dungeon.takeRestoredFollowers());

        } catch (Exception e) {
            rescue(e);
            return;
        }
        rescueMode = false;
    }

    private void resurrect() {

        Actor.fixTime();

        Hero hero = Dungeon.hero();

        if (Dungeon.bossLevel()) {
            hero.resurrect();
            Level level = Dungeon.newLevel(Dungeon.currentPosition());
            Dungeon.switchLevel(level, level.entrance, Dungeon.takeRestoredFollowers());
        } else {
            hero.resurrect();
            Dungeon.resetLevel();
        }
    }


    @Override
    protected void onBackPressed() {
    }
}
