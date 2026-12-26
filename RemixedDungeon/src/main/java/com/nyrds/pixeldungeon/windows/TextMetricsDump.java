package com.nyrds.pixeldungeon.windows;

import com.nyrds.platform.game.Game;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.platform.game.RemixedDungeon;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.nyrds.platform.gfx.SystemText;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.platform.util.TrackedRuntimeException;
import com.nyrds.util.GuiProperties;
import com.watabou.noosa.Camera;
import com.watabou.noosa.Text;
import com.watabou.pixeldungeon.ui.Window;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The text-metrics special mode (l10n site measured budgets): every string
 * key of the CURRENT locale measured through the platform SystemText - the
 * same code a label goes through - and returned as JSON.
 *
 * Per key: the unwrapped width at the title size (buttons, tabs, titles) and
 * at the regular size (body), plus the line count each size wraps to inside a
 * std window (Window.STD_WIDTH less margins) in portrait and in landscape.
 * Optionally per-codepoint widths (the font-metrics table of the site,
 * fallback fonts included). Orientation itself is whatever the game runs in
 * (desktop: /debug/window_size) and is only reported, so one dump per locale
 * serves both.
 *
 * /debug/text_metrics?start=1[&chars=1] starts the job, /debug/text_metrics
 * polls it; the sweep runs off the UI thread because it outlives the 5s wait
 * of pushUiTaskAndWait.
 */
public class TextMetricsDump {

    // {font size, wrap width} in UI units: the title size and the regular
    // size, each inside a portrait std window (Window.STD_WIDTH_P = 120) and a
    // landscape one (STD_WIDTH_L = 160), less two MARGINs
    private static final int[][] LINE_PROBES = {
            {GuiProperties.titleFontSize(), 120 - 2 * Window.MARGIN},
            {GuiProperties.titleFontSize(), 160 - 2 * Window.MARGIN},
            {GuiProperties.regularFontSize(), 120 - 2 * Window.MARGIN},
            {GuiProperties.regularFontSize(), 160 - 2 * Window.MARGIN},
    };

    // the work runs ON the UI thread in resumable chunks: gdx's GlyphLayout
    // shares a glyph pool with the draw path, so an off-thread measure kills
    // the render thread; and the whole sweep outlives the 5s wait of
    // pushUiTaskAndWait, so every poll advances it by one bounded chunk
    private static final long CHUNK_MS = 3000;

    private static final class Job {
        volatile boolean finished;
        volatile String error;
        volatile int done, total;
        boolean chars;
        List<String> keys;
        int next;
        int titleSize, regularSize;
        JSONObject strings = new JSONObject();
        TreeSet<Integer> codepoints = new TreeSet<>();
        boolean charsDone;
        int charsFrom;
        JSONObject charsWidths = new JSONObject();
    }

    private static volatile Job job;

    private TextMetricsDump() {
    }

    public static synchronized JSONObject start(boolean chars) {
        Job running = job;
        if (running != null && !running.finished) {
            return status();
        }
        Job j = new Job();
        j.chars = chars;
        j.keys = new ArrayList<>(new TreeSet<>(StringsManager.keys()));
        j.total = j.keys.size();
        j.titleSize = GuiProperties.titleFontSize();
        j.regularSize = GuiProperties.regularFontSize();
        job = j;
        return status();
    }

    // the job state; an unfinished job advances one chunk per call
    public static JSONObject status() {
        JSONObject resp = new JSONObject();
        Job j = job;
        try {
            if (j == null) {
                resp.put("running", false);
                resp.put("finished", false);
                return resp;
            }
            if (!j.finished) {
                step(j);
            }
            resp.put("running", !j.finished);
            resp.put("finished", j.finished);
            resp.put("done", j.done);
            resp.put("total", j.total);
            if (j.error != null) {
                resp.put("error", j.error);
            }
            if (j.finished && j.error == null) {
                resp.put("result", result(j));
            }
        } catch (JSONException e) {
            throw new TrackedRuntimeException(e);
        }
        return resp;
    }

    private static void step(Job j) {
        try {
            // the locale switch (/debug/set_lang) queues the font invalidation
            // on the UI thread - the task below runs behind it
            if (!GameLoop.pushUiTaskAndWait(() -> {
                try {
                    chunk(j);
                } catch (JSONException e) {
                    throw new TrackedRuntimeException(e);
                }
            })) {
                throw new IllegalStateException("ui thread is not answering");
            }
        } catch (Throwable e) {
            j.error = String.valueOf(e);
            j.finished = true;
        }
    }

    private static void chunk(Job j) throws JSONException {
        long deadline = System.currentTimeMillis() + CHUNK_MS;
        if (j.next < j.keys.size()) {
            while (j.next < j.keys.size() && System.currentTimeMillis() < deadline) {
                String key = j.keys.get(j.next++);
                j.done++;
                String value = StringsManager.getVar(key);
                if (value.isEmpty()) {
                    continue;
                }
                JSONArray rec = new JSONArray();
                rec.put(round1(width(value, j.titleSize)));
                rec.put(round1(width(value, j.regularSize)));
                for (int[] probe : LINE_PROBES) {
                    rec.put(lines(value, probe[0], probe[1]));
                }
                j.strings.put(key, rec);
                if (j.chars) {
                    value.codePoints().forEach(j.codepoints::add);
                }
            }
            return;
        }
        if (j.chars && !j.charsDone) {
            List<Integer> rest = new ArrayList<>(j.codepoints.tailSet(j.charsFrom, false));
            for (int cp : rest) {
                if (System.currentTimeMillis() >= deadline) {
                    return;
                }
                j.charsFrom = cp;
                if (!Character.isWhitespace(cp) && Character.getType(cp) != Character.CONTROL) {
                    j.charsWidths.put(Integer.toHexString(cp),
                            round1(width(new String(Character.toChars(cp)), j.titleSize)));
                }
            }
            j.charsDone = true;
        }
        j.finished = true;
    }

    private static JSONObject result(Job j) throws JSONException {
        JSONObject resp = new JSONObject();
        resp.put("lang", GamePreferences.uiLanguage());
        resp.put("classic_font", GamePreferences.classicFont());
        resp.put("font_scale", GamePreferences.fontScale());
        resp.put("landscape", RemixedDungeon.landscape());
        resp.put("small_res", Game.smallResScreen());
        resp.put("title_size", j.titleSize);
        resp.put("regular_size", j.regularSize);
        resp.put("game", GameLoop.width + "x" + GameLoop.height);
        Camera ui = PixelScene.uiCamera;
        resp.put("ui", ui == null ? "" : Math.round(ui.width) + "x" + Math.round(ui.height));
        resp.put("line_probes", new JSONArray(probesList()));
        resp.put("n_strings", j.strings.length());
        resp.put("strings", j.strings);
        resp.put("chars", j.charsWidths);
        return resp;
    }

    private static List<String> probesList() {
        List<String> probes = new ArrayList<>();
        for (int[] probe : LINE_PROBES) {
            probes.add(probe[0] + "@" + probe[1]);
        }
        return probes;
    }

    private static float width(String value, int size) {
        Text single = new SystemText(value, size, false);
        single.maxWidth(Integer.MAX_VALUE);
        return single.width();
    }

    private static int lines(String value, int size, int wrapWidth) {
        Text wrapped = new SystemText(value, size, true);
        wrapped.maxWidth(wrapWidth);
        wrapped.width(); // the wrap happens in measure()
        return wrapped.lines();
    }

    private static float round1(float v) {
        return (float) (Math.round(v * 10f) / 10.0);
    }

}
