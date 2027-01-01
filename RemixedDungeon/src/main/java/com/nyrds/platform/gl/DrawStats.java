package com.nyrds.platform.gl;

/**
 * Per-frame GL workload counters: texture bind() calls vs actual glBindTexture
 * round trips, and draw calls. Answers "is the frame texture-switch bound"
 * before anyone builds an atlas - android bind() rebinds unconditionally,
 * desktop/html skip an already-bound id. Counted on the GL thread, read from
 * the debug web server (DebugEndpoints textureHealth) or via glStats().
 */
public class DrawStats {

    // GL thread only
    private static int bindCalls;
    private static int redundantBinds;
    private static int draws;
    private static long bindNanos;
    private static long sceneDrawNanos;

    // id recorded by the last noteBind, unit-agnostic - the android bind()
    // path has no bound[] bookkeeping of its own, so redundancy is judged
    // against this. A bind on another unit (masked tilemap mask) makes the
    // next unit-0 bind of an unchanged id count as real: off by one per
    // masked tilemap draw on desktop/html
    private static int boundId = -1;

    // published at beginFrame(), readable off the GL thread
    private static volatile int lastBindCalls;
    private static volatile int lastRedundantBinds;
    private static volatile int lastDraws;
    private static volatile int maxBindCalls;
    private static volatile int maxDraws;
    private static volatile long frames;
    private static volatile double lastBindMs;
    private static volatile double lastSceneDrawMs;
    private static volatile double maxBindMs;

    /**
     * @param redundant true when this bind() found the id already bound and
     *                  skipped the glBindTexture + parameter round trip
     */
    public static void noteBind(int id, boolean redundant) {
        bindCalls++;
        if (redundant) {
            redundantBinds++;
        }
        boundId = id;
    }

    // wall time spent inside Texture.bind() - the android bind() path is timed
    public static void noteBindNanos(long nanos) {
        bindNanos += nanos;
    }

    // wall time of scene.draw() on the GL thread
    public static void noteSceneDrawNanos(long nanos) {
        sceneDrawNanos += nanos;
    }

    public static void noteDraw() {
        draws++;
    }

    // the recorded id is no longer bound: delete(), cache clear, an explicit
    // unbind() - the next bind() of it is a real round trip
    public static void invalidate() {
        boundId = -1;
    }

    public static void invalidate(int id) {
        if (boundId == id) {
            boundId = -1;
        }
    }

    public static boolean isBound(int id) {
        return boundId == id;
    }

    // frame boundary: publish what the finished frame cost, start a new one
    public static void beginFrame() {
        lastBindCalls = bindCalls;
        lastRedundantBinds = redundantBinds;
        lastDraws = draws;
        if (bindCalls > maxBindCalls) {
            maxBindCalls = bindCalls;
        }
        if (draws > maxDraws) {
            maxDraws = draws;
        }
        lastBindMs = bindNanos / 1e6;
        if (lastBindMs > maxBindMs) {
            maxBindMs = lastBindMs;
        }
        lastSceneDrawMs = sceneDrawNanos / 1e6;
        frames++;
        bindNanos = 0;
        sceneDrawNanos = 0;
        bindCalls = 0;
        redundantBinds = 0;
        draws = 0;
    }

    public static String frameStats() {
        return "frame binds=" + lastBindCalls + " (redundant " + lastRedundantBinds + ")"
                + " draws=" + lastDraws
                + String.format(java.util.Locale.ROOT, " bindTime=%.3fms sceneDrawTime=%.3fms", lastBindMs, lastSceneDrawMs)
                + " | max binds=" + maxBindCalls + " draws=" + maxDraws
                + String.format(java.util.Locale.ROOT, " bindTime=%.3fms", maxBindMs)
                + " frames=" + frames;
    }
}
