package com.nyrds.platform.storage;

import com.nyrds.pixeldungeon.ml.BuildConfig;
import com.nyrds.platform.EventCollector;
import com.watabou.pixeldungeon.utils.GLog;
import java.util.concurrent.ArrayBlockingQueue;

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
 * (android Game.pause()). Reads of save files (loads, deleteGame, slot copies
 * on the UI path) flush first too, so deletes and loads always observe
 * completed writes.
 *
 * DESKTOP/HEADLESS EXIT: flushes happen explicitly in the platform dispose
 * paths (Game.dispose and the headless harness exits). There is deliberately
 * no shutdown hook here - Runtime.addShutdownHook has no TeaVM classlib
 * equivalent, and a hook never ran on crashes anyway.
 *
 * BUILT FROM CLASSLIB-SAFE PRIMITIVES ONLY (bd umdx follow-up): a raw daemon
 * Thread over an ArrayBlockingQueue instead of Executors/ExecutorService, and
 * a wait/notify sentinel drain instead of Future.get. The TeaVM classlib has
 * neither ExecutorService nor LinkedBlockingQueue; ArrayBlockingQueue it does
 * implement as a real blocking queue, and the same code compiles and behaves
 * identically on the JVM.
 *
 * HTML: no worker thread (TeaVM) - everything runs inline, byte-identical
 * behavior to the pre-T1 synchronous save.
 */
public class SaveIO {

	private static final ArrayBlockingQueue<Runnable> queue =
			isHtml() ? null : new ArrayBlockingQueue<>(256);

	// worker-side completed-task counter + the monitor flush() parks on
	private static long completedTasks;
	private static final Object flushMonitor = new Object();

	static {
		if (queue != null) {
			Thread worker = new Thread(() -> {
				while (true) {
					Runnable task;
					try {
						task = queue.take();
					} catch (InterruptedException e) {
						return;
					}
					try {
						task.run();
					} catch (Throwable t) {
						// the worker thread must survive any task
						EventCollector.logException(t, "save worker task");
					}
					synchronized (flushMonitor) {
						completedTasks++;
						flushMonitor.notifyAll();
					}
				}
			}, "save-io");
			worker.setDaemon(true);
			worker.start();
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
		if (queue == null) {
			writeInline(fileName, data);
			return;
		}
		queue.add(() -> writeInline(fileName, data));
	}

	/**
	 * Ordered save-file task (slot-copy sweeps). Runs after every writeSave
	 * enqueued before it. Async everywhere except html.
	 */
	public static void enqueueTask(Runnable task) {
		if (queue == null) {
			task.run();
			return;
		}
		queue.add(task);
	}

	/**
	 * Bounded drain of the pending save queue. Call before handing control back
	 * to the OS (android pause, platform exit paths) or before anything
	 * reads/deletes save files (loads, deleteGame, slot copies). No-op when the
	 * queue is empty.
	 *
	 * @return true when the queue drained within the timeout
	 */
	public static boolean flush(long timeoutMs) {
		if (queue == null) {
			return true;
		}
		long flushStart = System.nanoTime();
		long target;
		synchronized (flushMonitor) {
			target = completedTasks + 1;
		}
		queue.add(() -> { }); // sentinel
		synchronized (flushMonitor) {
			long deadline = System.currentTimeMillis() + timeoutMs;
			while (completedTasks < target) {
				long remain = deadline - System.currentTimeMillis();
				if (remain <= 0) {
					EventCollector.logException(
							new Exception("save flush timeout after " + timeoutMs + "ms"), "save flush");
					return false;
				}
				try {
					flushMonitor.wait(remain);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					return false;
				}
			}
		}
		long waitedMs = (System.nanoTime() - flushStart) / 1000000;
		if (waitedMs > 1) { // a real queue drain, not an empty-queue pass-through
			GLog.toFile("save-perf: flush wait=%dms", waitedMs);
		}
		return true;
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
