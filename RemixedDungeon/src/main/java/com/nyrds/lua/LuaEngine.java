package com.nyrds.lua;

/**
 * Created by mike on 16.06.2017.
 * This file is part of Remixed Pixel Dungeon.
 */

import com.nyrds.pixeldungeon.mechanics.LuaScript;
import com.nyrds.platform.lua.PlatformLuajavaLib;
import com.nyrds.util.ModError;
import com.nyrds.util.ModdingMode;
import com.watabou.pixeldungeon.utils.GLog;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import lombok.Synchronized;
import org.apache.commons.io.input.BOMInputStream;
import org.jetbrains.annotations.NotNull;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LoadState;
import org.luaj.vm2.LuaString;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.compiler.LuaC;
import org.luaj.vm2.lib.Bit32Lib;
import org.luaj.vm2.lib.CoroutineLib;
import org.luaj.vm2.lib.DebugLib;
import org.luaj.vm2.lib.OneArgFunction;
import org.luaj.vm2.lib.PackageLib;
import org.luaj.vm2.lib.ResourceFinder;
import org.luaj.vm2.lib.StringLib;
import org.luaj.vm2.lib.TableLib;
import org.luaj.vm2.lib.VarArgFunction;
import org.luaj.vm2.lib.fiber.FiberLib;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;
import org.luaj.vm2.lib.jse.JseBaseLib;
import org.luaj.vm2.lib.jse.JseIoLib;
import org.luaj.vm2.lib.jse.JseOsLib;


public class LuaEngine implements ResourceFinder {

	public class traceback extends VarArgFunction {

		public static final String DetailsSeparator = "\n!!!!!!!!\n";

		public Varargs invoke(Varargs args) {

			String errMsg = args.arg1() + "\n" + globals.debuglib.traceback(1);
			if(stp!=null) {
				// caveman: STP walks the live stack mid-error - if it throws we
				// must still surface the original message instead of luaj's
				// opaque "error in error handling"
				try {
					errMsg += DetailsSeparator + stp.get("stacktrace").call();
				} catch (Throwable t) {
					errMsg += DetailsSeparator + "(stacktrace failed: " + t + ")";
				}
			}
			GLog.toFile("\n%s\n",errMsg);

			return LuaString.valueOf(errMsg);
		}
	}

	public static final String    SCRIPTS_LIB_STORAGE = "scripts/lib/storage";
	public static final String    SCRIPTS_LIB_QUEST   = "scripts/lib/quest";
    public static final String    LUA_DATA = "luaData";
	public static final LuaTable  emptyTable = new LuaTable();

	static private      LuaEngine engine              = new LuaEngine();

	// bumped on reset(), lets static lua-table caches drop tables of the dead engine
	static private volatile int generation;

    private final WeakHashMap<String, LuaTable> modules = new WeakHashMap<>();
    private final WeakHashMap<LuaScript, LuaTable> moduleInstance = new WeakHashMap<>();

    private final LuaValue stp;

	private final Globals globals;

	@Synchronized
	public static void reset() {
		engine = new LuaEngine();
		generation++;
		// the worker long-task engine caches module state too - a new game
		// must not inherit it (bd 7i0q)
		LuaTaskEngine.reset();
	}

	public static int getGeneration() {
		return generation;
	}

	static public LuaValue call(String method) {
		return getEngine().globals.get(method).call();
	}

	private LuaValue call(String method, Object arg1) {
		LuaValue methodForData = globals.get(method);
		return methodForData.call(CoerceJavaToLua.coerce(arg1));
	}

	@Synchronized
	static public LuaTable moduleInstance(LuaScript script, String module) {

		var moduleInstance = getEngine().moduleInstance;
		if(moduleInstance.containsKey(script)) {
			return moduleInstance.get(script);
		}

		LuaValue luaModule = getEngine().call("dofile", module+".lua");

		if(luaModule.istable()) {
			moduleInstance.put(script, luaModule.checktable());
			return moduleInstance.get(script);
		}

		throw new RuntimeException("failed to load instance of lua module: "+module);
	}


	private static class resLoader extends OneArgFunction {
		public LuaValue call(LuaValue x) {
			return LuaValue.valueOf(ModdingMode.getResource(x.tojstring()));
		}
	}

	@Synchronized
	private static LuaEngine getEngine() {
		return engine;
	}


	private LuaEngine() {
		globals = new Globals();
		globals.load(new JseBaseLib());
		globals.load(new PackageLib());
		globals.load(new Bit32Lib());
		globals.load(new TableLib());
		globals.load(new StringLib());
		globals.load(new CoroutineLib());
		globals.load(new FiberLib());
		globals.load(new RpdMathLib());
		globals.load(new JseIoLib());
		globals.load(new JseOsLib());
		globals.load(new PlatformLuajavaLib());
		globals.load(new DebugLib());

		LoadState.install(globals);
		LuaC.install(globals);

		globals.running.errorfunc = new traceback();

		globals.finder = this;
		globals.set("loadResource", new resLoader());

		// luaj recompiles a chunk on every loadfile, and per-entity module
		// instances (LuaScript.asInstance) recompile the SAME file for every
		// new object. On TeaVM that compile runs as JS and costs 300-500ms
		// in-browser - felt as a hitch on the first attack/first buff proc.
		// Cache the compiled prototype per file: invoking it again still
		// produces a fresh module table per instance, minus the recompile.
		final LuaValue originalLoadfile = globals.get("loadfile");
		// concurrent: hit from every per-instance module compile (each mob ctor);
		// today all lua still runs game-thread-serialized, but T2 (bd gox0) will
		// run generation lua on a generator thread - this map must not corrupt
		final Map<String, LuaValue> prototypeCache = new ConcurrentHashMap<>();
		globals.set("loadfile", new VarArgFunction() {
			@Override
			public Varargs invoke(Varargs args) {
				if (args.isstring(1)) {
					String path = args.tojstring(1);
					LuaValue prototype = prototypeCache.get(path);
					if (prototype != null) {
						return prototype;
					}
					Varargs result = originalLoadfile.invoke(args);
					LuaValue chunk = result.arg1();
					if (!chunk.isnil()) {
						prototypeCache.put(path, chunk);
					}
					return result;
				}
				return originalLoadfile.invoke(args);
			}
		});

		stp = call("require", "scripts/lib/StackTracePlus");
		globals.loadfile("scripts/startup/quirks.lua").call();
	}

	@Synchronized
	static public LuaTable require(String module) {
		var modules = getEngine().modules;

		if(modules.containsKey(module)) {
			return modules.get(module);
		}

		LuaValue luaModule = getEngine().call("require", module);

		if(luaModule.istable()) {
			modules.put(module, luaModule.checktable());
			return modules.get(module);
		}

		throw new RuntimeException("failed to load lua module: "+ module);
	}

	// require() for the built-in-only set (the non-game scripted windows):
	// loads the built-in stream directly, bypassing the moddable require, so
	// a mod shipping a same-named module cannot shadow it
	static public LuaTable requireBuiltIn(String module) {
		var modules = getEngine().modules;

		if(modules.containsKey(module)) {
			return modules.get(module);
		}

		String fileName = module.endsWith(".lua") ? module : module + ".lua";
		try (Reader reader = new InputStreamReader(
				new BOMInputStream(ModdingMode.getInputStreamBuiltIn(fileName)), StandardCharsets.UTF_8)) {
			LuaValue luaModule = getEngine().globals.load(reader, "@" + module).call();

			if (luaModule.istable()) {
				modules.put(module, luaModule.checktable());
				return modules.get(module);
			}
		} catch (IOException e) {
			throw new ModError("failed to load built-in lua module: " + module, e);
		}

		throw new RuntimeException("failed to load built-in lua module: " + module);
	}

	static public void runScriptFile(@NotNull String fileName) {
		getEngine().globals.loadfile(fileName).call();
	}

	// /debug/lua_eval: run a lua chunk in the engine globals (debug tooling)
	static public LuaValue eval(@NotNull String code) {
		return getEngine().globals.load(code, "=debug_eval").call();
	}

	static public Globals getGlobals() {
		return getEngine().globals;
	}

	@Override
	public InputStream findResource(String filename) {
		InputStream result = ModdingMode.getInputStream(filename);
		if (result == null) {
			// missing module: luaj's luaSearcher treats a null stream as "not
			// here, try the next searcher" and raises a clean "no module"
			// LuaError. Wrapping null in BOMInputStream instead blew up mid-
			// load (TypeError on the null stream), which dragged the error-
			// func/traceback machinery into unbounded recursion on web -
			// every probeFamily() of a java-only item kind (Gold) hit it.
			return null;
		}
		return new BOMInputStream(result);
	}

	static public void forEach(@NotNull LuaValue arg, LuaEntryAction action) {

		LuaTable tbl = arg.opttable(emptyTable);

		var k = LuaValue.NIL;
		while ( true ) {
			var n = tbl.next(k);
			if ( (k = n.arg1()).isnil() )
				break;
			action.apply(k, n.arg(2));
		}
	}
}
