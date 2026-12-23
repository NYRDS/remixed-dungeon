package com.nyrds.platform.game;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.PackageManager.NameNotFoundException;
import android.media.AudioManager;
import android.net.Uri;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.os.Vibrator;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;
import android.widget.LinearLayout;
import android.widget.Toast;
import androidx.core.app.ActivityCompat;
import androidx.core.content.PermissionChecker;
import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.support.PlayGamesAdapter;
import com.nyrds.pixeldungeon.support.SupporterEntitlements;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.app.RemixedDungeonApp;
import com.nyrds.platform.audio.MusicManager;
import com.nyrds.platform.audio.Sample;
import com.nyrds.platform.gfx.SystemText;
import com.nyrds.platform.input.Keys;
import com.nyrds.platform.input.PointerEvent;
import com.nyrds.platform.storage.SaveIO;
import com.nyrds.platform.support.Ads;
import com.nyrds.platform.support.Iap;
import com.nyrds.util.ReportingExecutor;
import com.watabou.glscripts.Script;
import com.watabou.gltextures.TextureCache;
import com.watabou.noosa.InterstitialPoint;
import com.watabou.noosa.Scene;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.utils.Random;
import java.util.concurrent.Executor;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;


@SuppressLint("Registered")
@LuaInterface
public class Game extends Activity implements GLSurfaceView.Renderer, View.OnTouchListener, ActivityCompat.OnRequestPermissionsResultCallback {

    public static final int REQUEST_CODE_OPEN_DOCUMENT_TREE_MOD_DIR_INSTALL = 37372;
    public static final int REQUEST_CODE_OPEN_DOCUMENT_TREE_MOD_DIR_EXPORT = 37373;

    public static boolean softPaused;
    @SuppressLint("StaticFieldLeak")
    private static Game instance;

    public PlayGamesAdapter playGamesAdapter;
    public Iap iap;
    public Executor serviceExecutor = new ReportingExecutor();


    private GameSurface view;
    @Getter
    private LinearLayout layout;

    @Getter
    private static volatile boolean paused = false;

    protected GameLoop gameLoop;

    public Game(Class<? extends Scene> c) {
        super();
        instance = this;
        gameLoop = new GameLoop(c);
    }

    static public void runOnMainThread(Runnable runnable) {
        GameLoop.pushUiTask( () -> instance().runOnUiThread(runnable));
    }

    static public void requestInternetPermission(InterstitialPoint returnTo) {
        String[] requiredPermissions = {Manifest.permission.INTERNET};
        instance().doPermissionsRequest(returnTo, requiredPermissions);
    }

    public static boolean smallResScreen() {
        return false;
    }

    public void doRestart() {
        Intent i = getBaseContext()
                .getPackageManager()
                .getLaunchIntentForPackage(getBaseContext().getPackageName())
                .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);

        int piId = Random.Int(Integer.MAX_VALUE);

        PendingIntent pi = PendingIntent.getActivity(getBaseContext(), piId, i, PendingIntent.FLAG_CANCEL_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        AlarmManager mgr = (AlarmManager) getBaseContext().getSystemService(ContextWrapper.ALARM_SERVICE);
        mgr.set(AlarmManager.RTC, System.currentTimeMillis() + 100, pi);
        shutdown();
    }

    //TODO investigate how it behaves
    public static void shutdown() {
        GameLoop.pushUiTask(() -> {
            instance.pause();
            instance().finish();
            System.exit(0);
        });
    }

    public static void toast(final String text, final Object... args) {
        String toastText = text;

        if (args.length > 0) {
            toastText = Utils.format(text, args);
        }

        GLog.toFile("%s ",toastText);

        String finalToastText = toastText;

        runOnMainThread(() -> {

            Toast toast = Toast.makeText(RemixedDungeonApp.getContext(), finalToastText,
                    Toast.LENGTH_SHORT);
            toast.show();
        });

    }

    @Override
    protected void onSaveInstanceState(@NotNull Bundle outState) {
        super.onSaveInstanceState(outState);
    }


    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        iap.onNewIntent(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        instance = this;

        iap = new Iap();
        if (savedInstanceState == null) {
            iap.onNewIntent(getIntent());
        }

        // one call for both entitlements: a Player ID lapse and a VK Play
        // refund both return the ads here (no-op when nothing is active)
        SupporterEntitlements.revalidate();

        try {
            GameLoop.version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            GameLoop.versionCode = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
        } catch (NameNotFoundException ignored) {
        }

        setVolumeControlStream(AudioManager.STREAM_MUSIC);

        view = new GameSurface(this);
        view.setEGLContextClientVersion(2);

        // Hope this allow game work on broader devices list
        // view.setEGLConfigChooser( false );
        view.setRenderer(this);
        view.setOnTouchListener(this);
    }

    public static void syncAdsState() {

        if(GamePreferences.donated() > 0 || GamePreferences.vkPlayNoAds() || GamePreferences.playerIdNoAds()) {
            Ads.removeEasyModeBanner();
            return;
        }

        if (GameLoop.getDifficulty() == 0) {
            Ads.displayEasyModeBanner();
        }

        if (GameLoop.getDifficulty() >= 2) {
            Ads.removeEasyModeBanner();
        }

    }

    @Override
    public void onResume() {
        super.onResume();

        ViewParent parent = view.getParent();
        if (parent != null) {
            layout.removeView(view);
        }

        layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.addView(view);
        setContentView(layout);

        instance = this;

        view.onResume();

        gameLoop.onResume();
    }

    public void pause() {
        paused = true;

        synchronized (GameLoop.stepLock) {
            if (gameLoop.scene != null) { // view.onPause will wait for gl thread, so it safe to access scene here
                gameLoop.scene.pause();
            }
        }

        // pending save writes must land before onPause returns: Android may
        // freeze (cached-app cgroup freeze) or kill the process right after,
        // which would lose an in-flight write. The save's bundle bytes are
        // already built (scene.pause above); only the ms-scale disk tail waits here.
        SaveIO.flush(3000);

        MusicManager.INSTANCE.pause();
        Sample.INSTANCE.pause();

        Script.reset();
    }

    /** Un-pause from the debug endpoints (the vision audit round pauses
     * through pause(); the GL lifecycle un-pauses through onSurfaceCreated).
     * The desktop Game.resume() is a libgdx lifecycle override - this is the
     * android counterpart without the lifecycle part. */
    public void resume() {
        paused = false;

        synchronized (GameLoop.stepLock) {
            if (gameLoop.scene != null) {
                gameLoop.scene.resume();
            }
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        view.onPause();
        pause();
    }

    /**
     * Desktop-style un-pause (/debug/resume_game). The android loop is owned
     * by the activity lifecycle, so this only drops the flag the draw loop
     * waits on; a backgrounded activity renders nothing either way.
     */
    public void resume() {
        paused = false;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();

        MusicManager.INSTANCE.mute();
        Sample.INSTANCE.reset();
    }

    @SuppressLint({"Recycle", "ClickableViewAccessibility"})
    @Override
    public boolean onTouch(View view, MotionEvent event) {
        gameLoop.motionEvents.add(new PointerEvent(MotionEvent.obtain(event)));
        return true;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {

        if (keyCode == Keys.VOLUME_DOWN || keyCode == Keys.VOLUME_UP) {
            return super.onKeyDown(keyCode, event);
        }

        gameLoop.keysEvents.add(event);
        return true;
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {

        if (keyCode == Keys.VOLUME_DOWN || keyCode == Keys.VOLUME_UP) {
            return super.onKeyUp(keyCode, event);
        }

        synchronized (gameLoop.keysEvents) {
            gameLoop.keysEvents.add(event);
        }
        return true;
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        if (instance() == null || GameLoop.width == 0 || GameLoop.height == 0) {
            gameLoop.framesSinceInit = 0;
            return;
        }

        if (paused) {
            gameLoop.framesSinceInit = 0;
            return;
        }

        if(!isFinishing()) {
            gameLoop.onFrame();
        }
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int width, int height) {
        GLES20.glViewport(0, 0, width, height);

        //GLog.i("viewport: %d %d",width, height );

        GameLoop.width = width;
        GameLoop.height = height;

        GameLoop.setNeedSceneRestart();
    }

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        GLES20.glEnable(GL10.GL_BLEND);
        GLES20.glBlendFunc(GL10.GL_SRC_ALPHA, GL10.GL_ONE_MINUS_SRC_ALPHA);

        GLES20.glEnable(GL10.GL_SCISSOR_TEST);


        SystemText.invalidate();
        TextureCache.clear();

        // caveman: a new EGL context means every GL id is dead - the scene must be
        // rebuilt before the next draw or stale holders re-bind deleted textures and
        // render black. Don't depend on onSurfaceChanged firing (bd 3tf); the flag is
        // idempotent and the restart's own clear is sequential on this GL thread.
        GameLoop.setNeedSceneRestart();

        paused = false;

        if (gameLoop.scene != null) {
            gameLoop.scene.resume();
        }
    }


    public static void vibrate(int milliseconds) {
        ((Vibrator) instance().getSystemService(VIBRATOR_SERVICE)).vibrate(milliseconds);
    }

    public synchronized static Game instance() {
        return instance;
    }

    private InterstitialPoint permissionsPoint = new Utils.SpuriousReturn();

    public void doPermissionsRequest(@NotNull InterstitialPoint returnTo, String[] permissions) {
        boolean havePermissions = true;
        for (String permission : permissions) {
            int checkResult = ActivityCompat.checkSelfPermission(this, permission);
            if (checkResult != PermissionChecker.PERMISSION_GRANTED) {
                havePermissions = false;
                break;
            }
        }
        if (!havePermissions) {
            int code = 0;
            permissionsPoint = returnTo;
            ActivityCompat.requestPermissions(this, permissions, code);
        } else {
            returnTo.returnToWork(true);
        }
    }

    public void onRequestPermissionsResult(int requestCode, @NotNull String @NotNull [] permissions, int @NotNull [] grantResults) {
        boolean res = permissions.length != 0;

        for (int grant : grantResults) {
            if (grant != PackageManager.PERMISSION_GRANTED) {
                res = false;
                break;
            }
        }

        final boolean result = res;
        gameLoop.doOnResume = () -> {
            if(permissionsPoint == null) {
                EventCollector.logException("permissionsPoint was not set");
                return;
            }
            permissionsPoint.returnToWork(result);
        };

    }

    static public void openUrl(String prompt, String address) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(address));
        Game.instance().startActivity(Intent.createChooser(intent, prompt));
    }

    static public void copyToClipboard(String label, String text) {
        // Post to the main thread to avoid RuntimeException
        Game.instance().runOnUiThread(() -> {
            ClipboardManager clipboard = (ClipboardManager) Game.instance().getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData clip = ClipData.newPlainText(label, text);
            clipboard.setPrimaryClip(clip);
            
            // Show a toast to inform the user
            Toast.makeText(Game.instance(), "Copied to clipboard", Toast.LENGTH_SHORT).show();
        });
    }

    static public void sendEmail(String emailUri, String subject) {
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("message/rfc822");
        intent.putExtra(Intent.EXTRA_EMAIL, new String[] { emailUri });
        intent.putExtra(Intent.EXTRA_SUBJECT, subject);

        Game.instance().startActivity(Intent.createChooser(intent, emailUri));
    }


    public static void openPlayStore() {
        final String appPackageName = instance().getPackageName();
        try {
            instance().startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + appPackageName)));
        } catch (android.content.ActivityNotFoundException anfe) {
            instance().startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=" + appPackageName)));
        }
    }

    public static void updateFpsLimit() {

    }

    // caveman: watchdog support - dump every live thread's stack to the game log
    public static void dumpThreadStacks() {
        Thread.getAllStackTraces().forEach((thread, st) -> {
            if (st.length == 0) {
                return;
            }
            GLog.toFile("WATCHDOG thread %s state=%s", thread.getName(), thread.getState());
            for (StackTraceElement el : st) {
                GLog.toFile("  at " + el);
            }
        });
    }

}
