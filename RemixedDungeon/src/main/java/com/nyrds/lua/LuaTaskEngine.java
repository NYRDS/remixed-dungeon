package com.nyrds.lua;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.ml.BuildConfig;
import com.nyrds.util.ModdingMode;
import com.nyrds.util.ModError;
import com.watabou.pixeldungeon.utils.GLog;
import java.io.InputStream;
import java.util.IdentityHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.Synchronized;
import org.apache.commons.io.input.BOMInputStream;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.LoadState;
import org.luaj.vm2.compiler.LuaC;
import org.luaj.vm2.lib.Bit32Lib;
import org.luaj.vm2.lib.CoroutineLib;
import org.luaj.vm2.lib.DebugLib;
import org.luaj.vm2.lib.PackageLib;
import org.luaj.vm2.lib.ResourceFinder;
import org.luaj.vm2.lib.StringLib;
import org.luaj.vm2.lib.TableLib;
import org.luaj.vm2.lib.jse.JseBaseLib;
import org.luaj.vm2.lib.jse.JseMathLib;
import org.luaj.vm2.lib.jse.JseOsLib;

/**
 * Long-task lua engine off the game thread (bd 7i0q).
 *
 * A SECOND, bare lua engine on its own daemon thread, for long pure-compute
 * lua jobs (the chess sunfish search is the first user). This is the state-
 * isolated domain carve-out from the multi-engine rejection (bd gox0 audit):
 * valid ONLY for domains that share nothing with game lua - no RPD table, no
 * storage.lua, no java callbacks into LuaEngine statics. The game path itself
 * stays single-engine under the stepLock lua mutex.
 *
 * Boundary contract (enforced, fail-loud):
 * - code never crosses engines as a value: the task module is loaded BY the
 *   worker engine (require), never passed as a function from the game engine;
 * - args and results are plain data only (nil/boolean/number/string/table,
 *   no cycles, depth-capped). Tables are walked and rebuilt engine-side, so
 *   nothing engine-linked (closures, metatables, java refs) can leak through;
 * - the worker never touches game state: the callback lua value is only ever
 *   invoked on the game thread via GameLoop.pushUiTask (inside stepLock,
 *   where the game lua mutex protects it).
 *
 * The worker engine is sandboxed: base/package/bit32/table/string/math/os only.
 * No luajava (no java access), no io, no FiberLib, and plain JseMathLib - NOT
 * RpdMathLib, whose math.random routes through the seeded game stream (a
 * worker draw would silently break lockstep determinism).
 *
 * HTML: no threads (TeaVM) - the task runs inline on the calling thread and
 * the callback fires immediately (the pre-worker blocking behavior).
 */
public class LuaTaskEngine {

	private static final boolean HTML = BuildConfig.FLAVOR_platform.equals("html");

	// one FIFO of tasks; the single worker thread drains it in order.
	// ArrayBlockingQueue (not LinkedBlockingQueue): the TeaVM classlib has the
	// former as a real blocking queue and lacks the latter entirely.
	private static final ArrayBlockingQueue<Task> queue = new ArrayBlockingQueue<>(64);
	private static final AtomicInteger taskIds = new AtomicInteger();

	private static volatile Globals engine;
	private static Thread worker;

	private static final class Task {
		final Globals engine;
		final String module;
		final String fn;
		final LuaTable args;      // already rebuilt worker-side at submit time
		final LuaValue callback;  // game-engine closure, game thread only
		final int id;

		Task(Globals engine, String module, String fn, LuaTable args, LuaValue callback, int id) {
			this.engine = engine;
			this.module = module;
			this.fn = fn;
			this.args = args;
			this.callback = callback;
			this.id = id;
		}
	}

	private static final ResourceFinder finder = new ResourceFinder() {
		@Override
		public InputStream findResource(String filename) {
			InputStream stream = ModdingMode.getInputStream(filename);
			if (stream == null) {
				// null = "module not here" for luaj's searcher (see LuaEngine.findResource)
				return null;
			}
			return new BOMInputStream(stream);
		}
	};

	/**
	 * Run {@code fn} from lua module {@code module} on the worker engine,
	 * passing {@code args} (plain data) and delivering the plain-data result to
	 * {@code callback} on the game thread as {ok=true, result=...} (or
	 * {ok=false, error=...}). Fire-and-forget; returns a task id for logging.
	 */
	@LuaInterface
	public static int run(String module, String fn, LuaTable args, LuaValue callback) {
		int id = taskIds.incrementAndGet();

		if (args == null || args.isnil()) {
			args = new LuaTable();
		}

		if (HTML) {
			// no threads on TeaVM: inline, callback immediate (blocking call,
			// the pre-worker behavior)
			Globals inlineEngine = ensureEngine();
			executeTask(new Task(inlineEngine, module, fn, copyPlain(args, "args").checktable(), callback, id));
			return id;
		}

		Globals taskEngine = ensureEngine();
		// convert args on the submitting (game) thread: the source table is
		// game-engine state, only ever read here; the copy is plain data
		LuaTable workerArgs = copyPlain(args, "args").checktable();

		startWorker();
		queue.add(new Task(taskEngine, module, fn, workerArgs, callback, id));
		GLog.i("LuaTaskEngine: task %d queued (%s.%s)", id, module, fn);
		return id;
	}

	/**
	 * Drop the worker engine and any queued tasks (new game / LuaEngine.reset).
	 * Queued callbacks are dropped, not delivered - the dungeon that asked for
	 * them is gone; a task already running on the worker finishes and its
	 * delivery lands in a dead module env, which is harmless.
	 */
	@Synchronized
	public static void reset() {
		int dropped = queue.size();
		queue.clear();
		engine = null;
		if (dropped > 0) {
			GLog.i("LuaTaskEngine: reset, %d queued task(s) dropped", dropped);
		}
	}

	@Synchronized
	private static Globals ensureEngine() {
		if (engine == null) {
			engine = createWorkerEngine();
		}
		return engine;
	}

	private synchronized static void startWorker() {
		if (worker != null) {
			return;
		}
		worker = new Thread(() -> {
			while (true) {
				Task task;
				try {
					task = queue.take();
				} catch (InterruptedException e) {
					return;
				}
				try {
					executeTask(task);
				} catch (Throwable t) {
					// the worker thread must survive any task
					GLog.toFile("LuaTaskEngine: task %d crashed: %s", task.id, t);
				}
			}
		}, "lua-task-engine");
		worker.setDaemon(true);
		worker.start();
	}

	private static void executeTask(Task task) {
		LuaTable out = new LuaTable();
		try {
			if (task.engine != engine) {
				// the engine was reset after this task was queued (new game):
				// its module state is stale - refuse instead of burning a
				// search against a dead dungeon's position
				out.set("ok", LuaValue.FALSE);
				out.set("error", LuaValue.valueOf("task engine was reset before the task ran"));
				deliver(task, out);
				return;
			}

			LuaValue mod = task.engine.get("require").call(LuaValue.valueOf(task.module));
			if (!mod.istable()) {
				throw new LuaError("task module did not return a table: " + task.module);
			}
			LuaValue fn = mod.get(task.fn);
			if (!fn.isfunction()) {
				throw new LuaError("no function '" + task.fn + "' in task module " + task.module);
			}

			LuaValue result = fn.call(task.args);
			// convert while the result is still exclusively ours (the worker
			// may already be running the next task against the same engine)
			out.set("ok", LuaValue.TRUE);
			out.set("result", copyPlain(result, "result"));
		} catch (Throwable e) {
			// not just LuaError: a missing task module surfaces as a raw java
			// exception from the require searcher - the callback must fire
			// either way
			String msg = e instanceof LuaError && e.getMessage() != null ? e.getMessage() : String.valueOf(e);
			if (e instanceof LuaError && task.engine != null) {
				try {
					msg = task.engine.get("debug").get("traceback").call(LuaValue.valueOf(msg)).tojstring();
				} catch (Throwable t) {
					// the original message must still reach the callback
				}
			}
			out.set("ok", LuaValue.FALSE);
			out.set("error", LuaValue.valueOf(msg));
		}
		deliver(task, out);
	}

	// game thread: hand the prepared result to the game-engine callback
	private static void deliver(Task task, LuaTable result) {
		if (task.callback == null || task.callback.isnil()) {
			return;
		}
		GameLoop.pushUiTask(() -> {
			try {
				task.callback.call(result);
			} catch (LuaError e) {
				// a broken callback must not take the game loop down
				GLog.toFile("LuaTaskEngine: task %d callback failed: %s", task.id, e);
			}
		});
	}

	/**
	 * Walk a lua value and rebuild it as engine-independent plain data
	 * (fresh tables; primitives are immutable and shared as-is). Any
	 * function/userdata/thread crossing the boundary is a contract violation
	 * - fail loud with the path, so the offending script gets a readable error.
	 */
	private static LuaValue copyPlain(LuaValue value, String path) {
		if (value.istable()) {
			return copyTable(value.checktable(), path, new IdentityHashMap<>(), 0);
		}
		if (value.isboolean() || value.isinttype() || value.isnumber() || value.isstring() || value.isnil()) {
			return value;
		}
		throw new ModError("LuaTaskEngine: only plain data crosses the task boundary, "
				+ path + " is " + value.typename());
	}

	private static LuaTable copyTable(LuaTable src, String path, IdentityHashMap<LuaTable, Boolean> seen, int depth) {
		if (depth > 64) {
			throw new ModError("LuaTaskEngine: task data nested too deep at " + path);
		}
		if (seen.put(src, Boolean.TRUE) != null) {
			throw new ModError("LuaTaskEngine: task data has a cycle at " + path);
		}
		LuaTable dst = new LuaTable();
		LuaValue k = LuaValue.NIL;
		while (true) {
			var n = src.next(k);
			k = n.arg1();
			if (k.isnil()) {
				break;
			}
			if (!k.isboolean() && !k.isnumber() && !k.isstring()) {
				throw new ModError("LuaTaskEngine: task data key at " + path + " is " + k.typename());
			}
			String sub = path + "." + k.tojstring();
			dst.set(k, copyTableOrValue(n.arg(2), sub, seen, depth + 1));
		}
		return dst;
	}

	private static LuaValue copyTableOrValue(LuaValue value, String path,
			IdentityHashMap<LuaTable, Boolean> seen, int depth) {
		if (value.istable()) {
			return copyTable(value.checktable(), path, seen, depth);
		}
		return copyPlain(value, path);
	}

	/**
	 * The bare sandbox: enough stdlib for pure-compute lua (sunfish needs
	 * string/math/bit32/table/os.time), require over the moddable resource
	 * finder, DebugLib for readable task error tracebacks. Deliberately NOT
	 * loaded: luajava (no java access from tasks), io, FiberLib, RpdMathLib
	 * (game seeded stream), the game bindings, quirks.lua, StackTracePlus.
	 */
	private static Globals createWorkerEngine() {
		Globals globals = new Globals();
		globals.load(new JseBaseLib());
		globals.load(new PackageLib());
		globals.load(new Bit32Lib());
		globals.load(new TableLib());
		globals.load(new StringLib());
		globals.load(new CoroutineLib());
		globals.load(new JseMathLib());
		globals.load(new JseOsLib());
		globals.load(new DebugLib());

		LoadState.install(globals);
		LuaC.install(globals);

		globals.finder = finder;
		return globals;
	}
}
