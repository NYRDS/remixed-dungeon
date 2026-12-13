package com.nyrds.platform.storage;

import com.nyrds.pixeldungeon.ml.BuildConfig;
import com.nyrds.platform.EventCollector;
import com.watabou.pixeldungeon.utils.GLog;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Save-file IO off the game thread (T1, bd jkup).
 *
 * Dungeon.save produces save bytes under stepLock (phase A/B: live graph walk
 * + lua serialization + gzip), then hands the durable IO (phase C: file writes
 * and slot-copy sweeps) to a single ordered worker here. One FIFO preserves
 * the exact sequential semantics the synchronous save had (prev-slot sweep
 * before writes, autosave sweep after).
 *
 * ANDROID LIFECYCLE: Android may freeze or kill the process right after
 * onPause returns - an in-flight write would be lost or half-written. Callers
 * that hand the process back to the OS must {@link #flush} before returning
 * (android Game.pause(), shutdown hook here for desktop/headless). Reads of
 * save files (loads, deleteGame, slot copies on the UI path) flush first too,
 * so deletes and loads always observe completed writes.
 *
 * HTML: no worker thread (TeaVM) - everything runs inline, byte-identical
 * behavior to the pre-T1 synchronous save.
 */
public class SaveIO {

	private static final ExecutorService worker;

	static {
		if (isHtml()) {
			worker = null;
		} else {
			worker = Executors.newSingleThreadExecutor(r -> {
				Thread t = new Thread(r, "save-io");
				t.setDaemon(true);
				return t;
			});
			// normal exit paths on desktop/headless; on android the pause flush is
			// the guarantee (a shutdown hook does not run when the process is killed)
			try {
				Runtime.getRuntime().addShutdownHook(new Thread(SaveIO::flushNow, "save-io-flush"));
			} catch (Exception e) {
				EventCollector.logException(e, "save flush hook");
			}
		}
	}

	private static boolean isHtml() {
		return BuildConfig.FLAVOR_platform.equals("html");
	}

	/**
	 * Durable write of save bytes: temp file + atomic rename inside the saves dir,
	 * so a crash mid-write can never replace a good save with a truncated one.
	 * Async everywhere except html.
	 */
	public static void writeSave(String fileName, byte[] data) {
		if (worker == null) {
			writeInline(fileName, data);
			return;
		}
		worker.execute(() -> writeInline(fileName, data));
	}

	/**
	 * Ordered save-file task (slot-copy sweeps). Runs after every writeSave
	 * enqueued before it. Async everywhere except html.
	 */
	public static void enqueueTask(Runnable task) {
		if (worker == null) {
			task.run();
			return;
		}
		worker.execute(task);
	}

	/**
	 * Bounded drain of the pending save queue. Call before handing control back
	 * to the OS (android pause) or before anything reads/deletes save files
	 * (loads, deleteGame, slot copies). No-op when the queue is empty.
	 *
	 * @return true when the queue drained within the timeout
	 */
	public static boolean flush(long timeoutMs) {
		if (worker == null) {
			return true;
		}
		return flushNow(timeoutMs);
	}

	private static boolean flushNow() {
		return flushNow(3000);
	}

	/**
	 * Safe from the game thread under stepLock: worker tasks only touch files,
	 * they never take game locks - no lock cycle.
	 */
	private static boolean flushNow(long timeoutMs) {
		long flushStart = System.nanoTime();
		Future<?> sentinel = worker.submit(() -> {
		});
		try {
			sentinel.get(timeoutMs, TimeUnit.MILLISECONDS);
			long waitedMs = (System.nanoTime() - flushStart) / 1000000;
			if (waitedMs > 1) { // a real queue drain, not an empty-queue pass-through
				GLog.toFile("save-perf: flush wait=%dms", waitedMs);
			}
			return true;
		} catch (Exception e) {
			EventCollector.logException(e, "save flush timeout");
			return false;
		}
	}

	private static void writeInline(String fileName, byte[] data) {
		try {
			long writeStart = System.nanoTime();
			FileSystem.writeSaveFileAtomic(fileName, data);
			GLog.toFile("save-perf: io write=%dms bytes=%d file=%s",
					(System.nanoTime() - writeStart) / 1000000, data.length, fileName);
		} catch (Exception e) {
			// worker-thread failures cannot toast - log only; byte production
			// failures (the ones users can act on) still throw under the lock
			EventCollector.logException(e, "save write failed: " + fileName);
		}
	}
}
