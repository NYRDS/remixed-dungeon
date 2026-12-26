package com.nyrds.platform.app;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.PixmapIO;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.windows.UiAudit;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.game.FrameRecorder;
import com.nyrds.platform.input.PointerEvent;
import com.nyrds.platform.storage.FileSystem;
import com.nyrds.util.ModdingMode;
import com.watabou.noosa.Camera;
import com.watabou.pixeldungeon.ui.Window;
import com.watabou.pixeldungeon.utils.GLog;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.util.concurrent.TimeUnit;

import android.view.KeyEvent;

/**
 * WebServer implementation for desktop platforms.
 * Routing, page generation and the save/texture handlers live in
 * BaseWebServer - only platform storage access, platform Base64 and the
 * GL screenshot hook remain here.
 */
public class WebServer extends BaseWebServer {
    public WebServer(int port) {
        super(port);
    }

    @Override
    public boolean isReady() {
        // Check if libGDX files is available (indicates libGDX is initialized)
        try {
            return Gdx.files != null && GameLoop.instance() != null;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    protected void onServerStarted() {
        // Desktop server started without special handling needed
    }

    // desktop runs off the repo assets (rundir/mods/Remixed symlink) -
    // editing the main mod sprites is the sprite editor's whole point here
    @Override
    protected boolean canWriteMainMod() {
        return true;
    }

    @Override
    protected byte[] base64Decode(String data) {
        return Base64.getDecoder().decode(data);
    }

    @Override
    protected String base64Encode(byte[] data) {
        return Base64.getEncoder().encodeToString(data);
    }

    // glReadPixels rows run bottom-up; PNG wants top-down
    private static Pixmap flipVertically(Pixmap pixmap) {
        int w = pixmap.getWidth();
        int h = pixmap.getHeight();
        Pixmap flipped = new Pixmap(w, h, pixmap.getFormat());
        for (int y = 0; y < h; y++) {
            flipped.drawPixmap(pixmap, 0, y, w, 1, 0, h - 1 - y, w, 1);
        }
        pixmap.dispose();
        return flipped;
    }

    @Override
    public Response serve(IHTTPSession session) {
        String uri = session.getUri();
        if ("/debug/screenshot".equals(uri)) {
            return handleDebugScreenshot(session);
        }
        if ("/debug/inject".equals(uri)) {
            return handleDebugInject(session);
        }
        if ("/debug/screenshot_window".equals(uri)) {
            return handleDebugScreenshotWindow(session);
        }
        if ("/debug/record".equals(uri)) {
            return handleDebugRecord(session);
        }
        if ("/debug/window_size".equals(uri)) {
            return handleDebugWindowSize(session);
        }
        return super.serve(session);
    }

    // /debug/window_size?w=&h= - resize the desktop window, i.e. switch the
    // game orientation on desktop (landscape() = width > height since
    // eb539e12). The all-langs window audit drives it for its portrait pass;
    // the resize restarts the scene like any window resize.
    private Response handleDebugWindowSize(IHTTPSession session) {
        try {
            int w = 800;
            int h = 480;
            String query = session.getQueryParameterString();
            if (query != null) {
                for (String param : query.split("&")) {
                    if (param.startsWith("w=")) {
                        w = Integer.parseInt(param.substring(2));
                    } else if (param.startsWith("h=")) {
                        h = Integer.parseInt(param.substring(2));
                    }
                }
            }
            w = Math.max(320, Math.min(w, 4096));
            h = Math.max(240, Math.min(h, 4096));
            final int fw = w;
            final int fh = h;
            GameLoop.pushUiTaskAndWait(() -> Gdx.graphics.setWindowedMode(fw, fh));
            return newFixedLengthResponse(Response.Status.OK, "application/json",
                "{\"success\":true,\"w\":" + Gdx.graphics.getWidth()
                    + ",\"h\":" + Gdx.graphics.getHeight() + "}");
        } catch (Exception e) {
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json",
                "{\"error\":\"" + e.getMessage() + "\"}");
        }
    }

    // /debug/record?action=start&file=<mp4>&fps=30 | action=stop - real-time
    // capture: the GL thread streams every rendered frame into an ffmpeg
    // child process (FrameRecorder). The response carries t_start_ms, the
    // wall-clock time of video 0:00, for overlaying timed commentary.
    private Response handleDebugRecord(IHTTPSession session) {
        String action = "status";
        String file = "";
        int fps = 30;
        String query = session.getQueryParameterString();
        if (query != null) {
            for (String param : query.split("&")) {
                if (param.startsWith("action=")) {
                    action = param.substring(7);
                } else if (param.startsWith("file=")) {
                    try {
                        file = URLDecoder.decode(param.substring(5), "UTF-8");
                    } catch (UnsupportedEncodingException e) {
                        file = param.substring(5);
                    }
                } else if (param.startsWith("fps=")) {
                    fps = Integer.parseInt(param.substring(4));
                }
            }
        }
        String json;
        if ("start".equals(action)) {
            json = FrameRecorder.start(fps, file);
        } else {
            json = FrameRecorder.stop();
        }
        return newFixedLengthResponse(Response.Status.OK, "application/json", json);
    }

    // /debug/screenshot_window[?pad=N] - the live ScriptedWindow cropped out
    // of a fresh frame (tests save window images per language with this).
    // Each window owns its own camera: camera.x/y are the pixel viewport
    // offset (Window ctor centers it), camera.width/height are UI units.
    private Response handleDebugScreenshotWindow(IHTTPSession session) {
        try {
            int padParam = 2;
            String query = session.getQueryParameterString();
            if (query != null) {
                for (String param : query.split("&")) {
                    if (param.startsWith("pad=")) {
                        padParam = Integer.parseInt(param.substring(4));
                    }
                }
            }
            final int pad = padParam;

            CountDownLatch latch = new CountDownLatch(1);
            final byte[][] pngData = new byte[1][];
            final String[] error = new String[1];

            GameLoop.pushUiTask(() -> {
                try {
                    // the topmost live window - java or ScriptedWindow, opened
                    // by the endpoints or by the game itself
                    Window wnd = UiAudit.topWindow();
                    if (wnd == null) {
                        error[0] = "no live window";
                        return;
                    }
                    Camera cam = wnd.camera;
                    if (cam == null) {
                        error[0] = "window camera is null";
                        return;
                    }
                    int width = Gdx.graphics.getWidth();
                    int height = Gdx.graphics.getHeight();

                    // glReadPixels rows run bottom-up, camera.y too - after the
                    // flip the window's top edge sits at height - y - h*zoom
                    final int wx = Math.max(0, cam.x - pad);
                    final int wy = Math.max(0, Math.round(height - cam.y - cam.height * cam.zoom) - pad);
                    final int ww = Math.min(Math.round(cam.width * cam.zoom) + pad * 2, width - wx);
                    final int wh = Math.min(Math.round(cam.height * cam.zoom) + pad * 2, height - wy);

                    Pixmap full = Pixmap.createFromFrameBuffer(0, 0, width, height);
                    if (full == null) {
                        error[0] = "Failed to capture screenshot";
                        return;
                    }
                    Pixmap frame = flipVertically(full);

                    Pixmap crop = new Pixmap(ww, wh, frame.getFormat());
                    crop.drawPixmap(frame, wx, wy, ww, wh, 0, 0, ww, wh);
                    frame.dispose();

                    FileHandle fileHandle = Gdx.files.local("screenshot_window_tmp.png");
                    PixmapIO.writePNG(fileHandle, crop);
                    pngData[0] = fileHandle.readBytes();
                    fileHandle.delete();
                    crop.dispose();
                } catch (Exception e) {
                    error[0] = "Error capturing window screenshot: " + e.getMessage();
                } finally {
                    latch.countDown();
                }
            });

            if (!latch.await(5, TimeUnit.SECONDS)) {
                return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"Timeout waiting for window screenshot\"}");
            }

            if (error[0] != null) {
                return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"" + error[0] + "\"}");
            }

            if (pngData[0] == null) {
                return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"Window screenshot data is null\"}");
            }

            return newFixedLengthResponse(Response.Status.OK, "image/png",
                new ByteArrayInputStream(pngData[0]), pngData[0].length);
        } catch (Exception e) {
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json",
                "{\"error\":\"" + e.getMessage() + "\"}");
        }
    }

    private Response handleDebugScreenshot(IHTTPSession session) {
        try {
            int width = Gdx.graphics.getWidth();
            int height = Gdx.graphics.getHeight();

            CountDownLatch latch = new CountDownLatch(1);
            final byte[][] pngData = new byte[1][];
            final String[] error = new String[1];

            GameLoop.pushUiTask(() -> {
                try {
                    Pixmap pixmap = Pixmap.createFromFrameBuffer(0, 0, width, height);
                    if (pixmap == null) {
                        error[0] = "Failed to capture screenshot";
                        latch.countDown();
                        return;
                    }
                    // glReadPixels gives bottom-up rows - single flip, or the png is upside down
                    pixmap = flipVertically(pixmap);

                    FileHandle fileHandle = Gdx.files.local("screenshot_tmp.png");
                    PixmapIO.writePNG(fileHandle, pixmap);
                    pngData[0] = fileHandle.readBytes();
                    fileHandle.delete();
                    pixmap.dispose();
                } catch (Exception e) {
                    error[0] = "Error capturing screenshot: " + e.getMessage();
                } finally {
                    latch.countDown();
                }
            });

            if (!latch.await(5, TimeUnit.SECONDS)) {
                return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"Timeout waiting for screenshot\"}");
            }

            if (error[0] != null) {
                return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"" + error[0] + "\"}");
            }

            if (pngData[0] == null) {
                return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"Screenshot data is null\"}");
            }

            return newFixedLengthResponse(Response.Status.OK, "image/png",
                new ByteArrayInputStream(pngData[0]), pngData[0].length);
        } catch (Exception e) {
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json",
                "{\"error\":\"" + e.getMessage() + "\"}");
        }
    }

    // /debug/inject - synthetic input routed through the SAME queues real OS
    // input arrives at (Game.touchDown/keyDown -> GameLoop.motionEvents /
    // keysEvents -> Touchscreen/Keys.processEvent on the game thread), so
    // CellSelector taps AND window buttons/menus are exercised exactly like
    // player input - everything from the input handler down is real (bd l2ap).
    // Coordinates = raw Gdx game-screen pixels, NOT cells (windows aren't
    // cells). The down->up gap is wall-clock time spanning multiple frames so
    // TapHandler sees a proper tap, not a same-frame click bypass. Params:
    // action=tap|longTap|drag|key, x/y pixels (tap/longTap/drag start),
    // x2/y2 = drag end (drag), key=<Input.Keys keycode> (key), hold_ms
    // overrides the default hold (80 tap / 600 longTap / 300 drag / 60 key).
    // Accepts query string or urlencoded POST body.
    private Response handleDebugInject(IHTTPSession session) {
        try {
            Map<String, String> bodyFiles = new HashMap<>();
            try {
                // urlencoded POST bodies land in getParameters() here; GET
                // requests arrive with query params already parsed
                session.parseBody(bodyFiles);
            } catch (Exception ignored) {
                // no body / raw body: query params are what we have
            }

            String action = queryParam(session, "action");
            int x = injectIntParam(session, "x", -1);
            int y = injectIntParam(session, "y", -1);
            int x2 = injectIntParam(session, "x2", -1);
            int y2 = injectIntParam(session, "y2", -1);
            int key = injectIntParam(session, "key", -1);
            int holdMs = injectIntParam(session, "hold_ms", -1);

            if (action.isEmpty()) {
                return injectError("missing action=tap|longTap|drag|key");
            }

            switch (action) {
                case "tap":
                case "longTap":
                    if (x < 0 || y < 0) {
                        return injectError(action + " needs x,y (game-screen pixels)");
                    }
                    injectTap(x, y, holdMs >= 0 ? holdMs : (action.equals("tap") ? 80 : 600));
                    return injectOk();
                case "drag":
                    if (x < 0 || y < 0 || x2 < 0 || y2 < 0) {
                        return injectError("drag needs x,y (start) and x2,y2 (end), game-screen pixels");
                    }
                    injectDrag(x, y, x2, y2, holdMs >= 0 ? holdMs : 300);
                    return injectOk();
                case "key":
                    if (key < 0) {
                        return injectError("key needs key=<Input.Keys keycode>");
                    }
                    injectKey(key, holdMs >= 0 ? holdMs : 60);
                    return injectOk();
                default:
                    return injectError("unknown action: " + action);
            }
        } catch (Exception e) {
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json",
                "{\"error\":\"" + e.getMessage() + "\"}");
        }
    }

    // synthetic events join the same concurrent queues the OS input handlers
    // feed; the game thread drains them every frame (GameLoop.runUpdateStep).
    // The sleep runs on the NanoHTTPD worker thread - never on the game thread.
    private static void injectTap(int x, int y, int holdMs) throws InterruptedException {
        GameLoop.instance().motionEvents.add(new PointerEvent(x, y, 0, 0, PointerEvent.Type.TOUCH_DOWN));
        Thread.sleep(Math.max(1, holdMs));
        GameLoop.instance().motionEvents.add(new PointerEvent(x, y, 0, 0, PointerEvent.Type.TOUCH_UP));
    }

    private static void injectKey(int keycode, int holdMs) throws InterruptedException {
        GameLoop.instance().keysEvents.add(new KeyEvent(keycode, KeyEvent.ACTION_DOWN));
        Thread.sleep(Math.max(1, holdMs));
        GameLoop.instance().keysEvents.add(new KeyEvent(keycode, KeyEvent.ACTION_UP));
    }

    // down -> a few dragged frames -> up, so scroll/drag gestures in windows
    // and the walk-drag path see a real gesture; interpolates in 5 steps
    private static void injectDrag(int x, int y, int x2, int y2, int holdMs) throws InterruptedException {
        GameLoop.instance().motionEvents.add(new PointerEvent(x, y, 0, 0, PointerEvent.Type.TOUCH_DOWN));
        Thread.sleep(Math.max(1, holdMs / 3));
        for (int i = 1; i <= 5; i++) {
            int dx = x + (x2 - x) * i / 5;
            int dy = y + (y2 - y) * i / 5;
            GameLoop.instance().motionEvents.add(new PointerEvent(dx, dy, 0, 0, PointerEvent.Type.TOUCH_DRAGGED));
            Thread.sleep(Math.max(1, holdMs / 6));
        }
        Thread.sleep(Math.max(1, holdMs / 3));
        GameLoop.instance().motionEvents.add(new PointerEvent(x2, y2, 0, 0, PointerEvent.Type.TOUCH_UP));
    }

    private static int injectIntParam(IHTTPSession session, String name, int def) {
        String v = queryParam(session, name);
        if (v.isEmpty()) {
            return def;
        }
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static Response injectOk() {
        return newFixedLengthResponse(Response.Status.OK, "application/json", "{\"success\":true}");
    }

    private static Response injectError(String message) {
        return newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json",
            "{\"error\":\"" + message + "\"}");
    }

    @Override
    protected String[] listDirectoryContents(String path) {
        GLog.debug("Listing contents of directory: '" + path + "'");

        try {
            // Use ModdingMode to get a combined list of both assets and external files
            List<String> resourceList = ModdingMode.listResources(path, (dir, name) -> true);

            // Filter the resources to only include direct children, not nested items
            List<String> filteredList = new ArrayList<>();
            for (String resource : resourceList) {
                if (!resource.contains("/")) {
                    filteredList.add(resource);
                }
            }

            GLog.debug("Found " + filteredList.size() + " items in directory: '" + path + "'");

            return filteredList.toArray(new String[0]);
        } catch (Exception e) {
            GLog.debug("Error listing directory contents: " + e.getMessage());
            // Fallback to file system method
            File modFile = FileSystem.getExternalStorageFile(ModdingMode.activeMod() + "/" + path);
            if (modFile.exists()) {
                return modFile.list();
            }
            GLog.debug("Filesystem directory does not exist: " + modFile.getAbsolutePath());
            return null;
        }
    }

    @Override
    protected boolean isDirectoryItem(String parentPath, String itemName) {
        // For Remixed mod, check both assets and external files
        if (ModdingMode.activeMod().equals(ModdingMode.REMIXED)) {
            // First check if the item exists as a directory in the mod-specific external storage
            if (isExternalDir(ModdingMode.activeMod(), parentPath, itemName)) {
                return true;
            }

            // Then check if it's a directory in assets
            String assetPath = (parentPath.isEmpty() ? "" : parentPath + "/") + itemName;
            try {
                String[] assetList = FileSystem.listResources(assetPath);
                if (assetList != null && assetList.length > 0) {
                    return true;
                }
            } catch (Exception e) {
                GLog.debug("Item '" + itemName + "' not found as directory in assets: " + e.getMessage());
            }
            return false;
        }
        // For other mods, check both external storage and potentially other sources
        else {
            if (isExternalDir(ModdingMode.activeMod(), parentPath, itemName)) {
                return true;
            }

            String checkPath = (parentPath.isEmpty() ? "" : parentPath + "/") + itemName;
            try {
                String[] assetList = FileSystem.listResources(checkPath);
                if (assetList != null && assetList.length > 0) {
                    return true;
                }
            } catch (Exception e) {
                GLog.debug("Item '" + itemName + "' not found as directory via ModdingMode: " + e.getMessage());
            }
            return false;
        }
    }

    private static boolean isExternalDir(String mod, String parentPath, String itemName) {
        String fullPath = mod;
        if (!parentPath.isEmpty()) {
            fullPath += "/" + parentPath;
        }
        fullPath += "/" + itemName;

        File itemFile = FileSystem.getExternalStorageFile(fullPath);
        return itemFile.exists() && itemFile.isDirectory();
    }

    @Override
    protected boolean isDirectory(String path) {
        // Special case: empty path or "/" represents the root directory
        if (path.isEmpty() || path.equals("/")) {
            return true;
        }

        // Check both external storage and assets regardless of mod
        File modFile = FileSystem.getExternalStorageFile(ModdingMode.activeMod() + "/" + path);
        if (modFile.exists() && modFile.isDirectory()) {
            return true;
        }

        try {
            String[] assetList = FileSystem.listResources(path);
            if (assetList != null && assetList.length > 0) {
                return true;
            }
        } catch (Exception e) {
            GLog.debug("Path '" + path + "' not found as directory via ModdingMode: " + e.getMessage());
        }

        return false;
    }

    /**
     * Debug endpoint to test ModdingMode.listResources directly
     */
    @Override
    protected Response serveDebugList(String path) {
        try {
            List<String> resourceList = ModdingMode.listResources(path, (dir, name) -> true);

            StringBuilder response = new StringBuilder();
            response.append("<h1>Debug List Resources for Path: '").append(path).append("'</h1>");
            response.append("<p>Active mod: ").append(ModdingMode.activeMod()).append("</p>");

            response.append("<p>Total resources found: ").append(resourceList.size()).append("</p>");
            response.append("<ul>");
            for (String resource : resourceList) {
                response.append("<li>").append(resource).append("</li>");
            }
            response.append("</ul>");

            // Also show what the direct-children filtering would return
            response.append("<h2>Filtering Logic Results:</h2>");
            List<String> filteredList = new ArrayList<>();
            for (String resource : resourceList) {
                if (!resource.contains("/")) {
                    filteredList.add(resource);
                }
            }

            response.append("<p>After filtering for direct children: ").append(filteredList.size()).append("</p>");
            response.append("<ul>");
            for (String item : filteredList) {
                response.append("<li>").append(item).append("</li>");
            }
            response.append("</ul>");

            return newFixedLengthResponse(Response.Status.OK, "text/html", response.toString());
        } catch (Exception e) {
            GLog.debug("Error in serveDebugList: " + e.getMessage());
            EventCollector.logException(e);
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/html",
                "<h1>Error in serveDebugList</h1><p>" + e.getMessage() + "</p>");
        }
    }
}
