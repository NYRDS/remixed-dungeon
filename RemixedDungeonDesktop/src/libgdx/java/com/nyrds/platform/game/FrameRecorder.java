package com.nyrds.platform.game;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.GL20;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.TimeUnit;

/**
 * Streams every rendered frame of the GL thread into an ffmpeg child process
 * (raw RGBA pipe) - real-time capture for the QA harness' "streamer" videos,
 * no HTTP polling per frame ({@code /debug/screenshot} costs a PNG encode +
 * HTTP round trip; this is one glReadPixels + pipe write).
 * Pacing: a frame is written when its slot in the nominal fps grid falls due
 * and duplicates catch up after a stall, so the video clock follows
 * wall-clock time. Controlled by the desktop {@code /debug/record} endpoint.
 */
public class FrameRecorder {

    private static final int MAX_CATCH_UP = 90; // frames per render call after a stall

    private static FrameRecorder instance;

    private final Object lock = new Object();
    private Process ffmpeg;
    private OutputStream stdin;
    private ByteBuffer pixels;
    private byte[] copy;
    private final int width;
    private final int height;
    private final int fps;
    private final long periodNanos;
    private final long startNanos;
    private final long startEpochMs;
    private long framesWritten;
    private String failure;

    private FrameRecorder(int fps, int width, int height, String file) throws IOException {
        this.fps = fps;
        this.width = width;
        this.height = height;
        this.periodNanos = 1_000_000_000L / fps;
        this.startNanos = System.nanoTime();
        this.startEpochMs = System.currentTimeMillis();
        ffmpeg = new ProcessBuilder(
                "ffmpeg", "-y", "-loglevel", "error",
                "-f", "rawvideo", "-pix_fmt", "rgba", "-s", width + "x" + height, "-r", String.valueOf(fps),
                "-i", "pipe:0",
                // fragmented mp4: the file stays playable if the game process
                // dies mid-recording. glReadPixels rows run bottom-up
                "-vf", "vflip",
                "-c:v", "libx264", "-preset", "ultrafast", "-crf", "18",
                "-pix_fmt", "yuv420p", "-movflags", "+faststart+frag_keyframe+empty_moov",
                new File(file).getAbsolutePath())
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start();
        stdin = ffmpeg.getOutputStream();
    }

    public static synchronized String start(int fps, String file) {
        int width = Gdx.graphics.getWidth();
        int height = Gdx.graphics.getHeight();
        if (fps < 5 || fps > 120) {
            return error("fps must be 5..120");
        }
        if (file == null || file.isEmpty()) {
            return error("file missing");
        }
        if (width == 0 || height == 0 || (width % 2 != 0) || (height % 2 != 0)) {
            return error("unsupported window size " + width + "x" + height);
        }
        stop();
        try {
            FrameRecorder rec = new FrameRecorder(fps, width, height, file);
            instance = rec;
            return new JSONObject().put("success", true)
                    .put("pid", rec.ffmpeg.pid())
                    .put("t_start_ms", rec.startEpochMs)
                    .put("fps", fps).put("w", width).put("h", height).toString();
        } catch (Exception e) {
            return error(e.getMessage());
        }
    }

    public static synchronized String stop() {
        FrameRecorder rec = instance;
        if (rec == null) {
            return error("not recording");
        }
        instance = null;
        long frames;
        synchronized (rec.lock) {
            frames = rec.framesWritten;
            try {
                rec.stdin.close(); // EOF -> ffmpeg finalizes the container
            } catch (IOException ignored) {
            }
            try {
                if (!rec.ffmpeg.waitFor(15, TimeUnit.SECONDS)) {
                    rec.ffmpeg.destroyForcibly();
                    return error("ffmpeg did not finish");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return error("interrupted");
            }
        }
        JSONObject json = new JSONObject();
        try {
            json.put("success", true)
                    .put("frames", frames)
                    .put("seconds", frames / (double) rec.fps)
                    .put("t_start_ms", rec.startEpochMs)
                    .put("fps", rec.fps).put("w", rec.width).put("h", rec.height);
            if (rec.failure != null) {
                json.put("warning", rec.failure);
            }
        } catch (JSONException ignored) {
        }
        return json.toString();
    }

    // GL thread, once per rendered frame
    public static void capture() {
        FrameRecorder rec = instance;
        if (rec != null) {
            rec.grab();
        }
    }

    private void grab() {
        long due = (System.nanoTime() - startNanos) / periodNanos + 1;
        long n = Math.min(due - framesWritten, MAX_CATCH_UP);
        if (n <= 0) {
            return;
        }
        if (Gdx.graphics.getWidth() != width || Gdx.graphics.getHeight() != height) {
            failure = "window resized - recording stopped";
            instance = null;
            synchronized (lock) {
                closeQuietly();
            }
            return;
        }
        synchronized (lock) {
            if (stdin == null) {
                return;
            }
            try {
                if (pixels == null) {
                    pixels = ByteBuffer.allocateDirect(width * height * 4);
                    copy = new byte[width * height * 4];
                }
                pixels.clear();
                Gdx.gl20.glReadPixels(0, 0, width, height, GL20.GL_RGBA, GL20.GL_UNSIGNED_BYTE, pixels);
                pixels.get(copy);
                for (long i = 0; i < n; i++) {
                    stdin.write(copy);
                }
                framesWritten += n;
            } catch (Exception e) {
                failure = e.getMessage();
                instance = null;
                closeQuietly();
            }
        }
    }

    // inside lock
    private void closeQuietly() {
        try {
            stdin.close();
        } catch (IOException ignored) {
        }
        stdin = null;
    }

    private static String error(String message) {
        try {
            return new JSONObject().put("success", false)
                    .put("error", String.valueOf(message)).toString();
        } catch (JSONException ignored) {
            return "{\"success\":false}";
        }
    }
}
