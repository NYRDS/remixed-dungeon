package com.nyrds.pixeldungeon.mechanics;

import com.nyrds.lua.LuaEngine;
import com.nyrds.platform.EventCollector;
import com.nyrds.util.ModError;
import com.nyrds.util.ModdingMode;
import com.nyrds.util.Util;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Utils;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.jetbrains.annotations.Nullable;
import org.luaj.vm2.LuaString;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;
import org.luaj.vm2.lib.jse.CoerceLuaToJava;

/**
 * Created by mike on 26.05.2018.
 * This file is part of Remixed Pixel Dungeon.
 */
public class LuaScript {

    private final String scriptFile;
    private boolean asInstance = false;

    private static final LuaValue[] emptyArgs = new LuaValue[0];
    private final LuaValue[] onlyParentArgs = new LuaValue[1];

    @Nullable
    private final Object   parent;

    // j12r: resolved handlers of the current module, per hook name. The probe
    // used to coerce the method-name String to a fresh LuaString on every
    // hasMethod/run call - the top allocation path on crowded turns
    // (~100MB+ of byte/char arrays per 8s in the 80-pet bench). Keyed on the
    // module table identity: LuaEngine.reset() (new game / script reload)
    // hands out a different table, which drops the cache.
    @Nullable
    private LuaTable scriptTable;
    private final Map<String, LuaValue> resolvedMethods = new HashMap<>();

    // hook-name -> LuaString intern table: a few dozen distinct names per
    // build (engine hooks + mod hook names), filled lazily
    private static final Map<String, LuaString> luaKeys = new ConcurrentHashMap<>();

    private static LuaString luaKey(String name) {
        LuaString key = luaKeys.get(name);
        if (key == null) {
            key = LuaString.valueOf(name);
            luaKeys.put(name, key);
        }
        return key;
    }

    // caveman: report each wedged script+handler once - a stuck script runs
    // its handler every tick and must not flood the device log.
    // TeaVM has no ConcurrentHashMap.newKeySet - build the same thing manually.
    private static final Set<String> slowScriptReported =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    public LuaScript(String scriptFile, @Nullable Object parent)
    {
        this.parent = parent;
        this.scriptFile = scriptFile;
        onlyParentArgs[0] = CoerceJavaToLua.coerce(parent);
        EventCollector.setSessionData("script", scriptFile);
    }

    public LuaScript(String scriptFile, String fallbackScript, @Nullable Object parent)
    {
        this.parent = parent;
        if (ModdingMode.isResourceExists(scriptFile+".lua")) {
            this.scriptFile = scriptFile;
        } else {
            this.scriptFile = fallbackScript;
        }
        onlyParentArgs[0] = CoerceJavaToLua.coerce(parent);
        EventCollector.setSessionData("script", this.scriptFile);
    }

    public void asInstance() {
        asInstance = true;
    }

    private LuaTable getScript() {
        if(asInstance) {
            return LuaEngine.moduleInstance(this, scriptFile);
        }
        return LuaEngine.require(scriptFile);
    }

    // the module table behind every handler lookup; drops the resolution
    // cache when the engine handed out a new table (reset / reload)
    private LuaTable currentScript() {
        LuaTable script = getScript();
        if (script != scriptTable) {
            resolvedMethods.clear();
            scriptTable = script;
        }
        return script;
    }

    private LuaValue resolve(String method) {
        LuaTable script = currentScript();
        // require-mode module tables are shared and the engine RE-WIRES
        // handlers on them at runtime (scripts/services/scene.lua reassigns
        // service.onStep per scene mode) - only per-entity asInstance tables
        // are static enough to cache (found the hard way: the levelsTest bot
        // froze when the cached pre-mode onStep kept running)
        if (!asInstance) {
            return script.get(luaKey(method));
        }
        LuaValue fn = resolvedMethods.get(method);
        if (fn == null) {
            fn = script.get(luaKey(method));
            resolvedMethods.put(method, fn);
        }
        return fn;
    }

    private LuaValue run(String method, LuaValue[] args) {
        // caveman: snap-ps4 followup - a lua script can wedge mid-execution
        // (infinite loop, runaway search) and luaj frames are invisible to
        // stack dumps. name the wedged script + handler + owner.
        long slowScriptStart = System.currentTimeMillis();
        try {
            // replicates LuaTable.invokemethod(method, args) - which inserts
            // the module table as the first argument - with the handler
            // resolved once through the cache instead of per call
            Varargs result = resolve(method).invoke(scriptTable, LuaValue.varargsOf(args));
            return result.arg1();
        } finally {
            long took = System.currentTimeMillis() - slowScriptStart;
            if (took > 10_000 && slowScriptReported.add(scriptFile + ":" + method)) {
                String who = "script=" + scriptFile;
                if (parent instanceof Char) {
                    Char c = (Char) parent;
                    who += " char=" + c.getEntityKind() + " id=" + c.getId() + " pos=" + c.getPos();
                }
                String line = "SLOW SCRIPT: " + who + " handler=" + method + " took " + took + " ms";
                System.out.println("[SLOW SCRIPT] " + line);
                GLog.toFile(line);
            }
        }
    }

    public LuaValue run(String method, Object arg1) {
        if(parent!=null) {
            return run(method, new LuaValue[]{
                    onlyParentArgs[0],
                    CoerceJavaToLua.coerce(arg1)});
        } else {
            return run(method, new LuaValue[]{
                    CoerceJavaToLua.coerce(arg1)});
        }
    }

    public LuaValue run(String method, Object arg1, Object arg2) {
        if(parent!=null) {
            return run(method, new LuaValue[]{
                    onlyParentArgs[0],
                    CoerceJavaToLua.coerce(arg1),
                    CoerceJavaToLua.coerce(arg2)});
        } else {
            return run(method, new LuaValue[]{
                    CoerceJavaToLua.coerce(arg1),
                    CoerceJavaToLua.coerce(arg2)});
        }
    }

    public LuaValue run(String method, Object arg1, Object arg2, Object arg3) {
        return run(method,new LuaValue[]{
                onlyParentArgs[0],
                CoerceJavaToLua.coerce(arg1),
                CoerceJavaToLua.coerce(arg2),
                CoerceJavaToLua.coerce(arg3)});
    }

    public LuaValue run(String method) {
        if(parent==null) {
            return run(method, emptyArgs);
        } else {
            return run(method, onlyParentArgs);
        }
    }

    public void runOptional(String method) {
        if(!hasMethod(method)) {
            return;
        }
        // tick-path variant (buff/act etc.): a script error here must be
        // logged, not propagated - it would escape into the update loop and
        // kill the app (desktop uncaught handler exits)
        try {
            run(method);
        } catch (Exception e) {
            ModError.doReport(Utils.format("Error while running script %s:%s", scriptFile, method), e);
        }
    }

    public boolean hasMethod(String method) {
        return resolve(method).isfunction();
    }

    /**
     * Whether the module table has no own-or-inherited field {@code name}
     * (exact `self.name == nil` semantics). The mob/buff libs define default
     * hooks that return the java-side default unless the script defines the
     * corresponding plain field - this is the cheap gate for skipping the
     * lua round trip then. Evaluated per call: a script may set fields on
     * itself at runtime.
     */
    public boolean scriptFieldIsAbsent(String fieldName) {
        return currentScript().get(luaKey(fieldName)).isnil();
    }

    public void runOptionalNoRet(String method, Object... args) {
        runOptional(method, null, args);
    }

    public <T> T runOptional(String method, T defaultValue, Object... args) {
        if (!hasMethod(method)) {
            return defaultValue;
        }

        int startIndex = 1;

        if(parent==null) {
            startIndex = 0;
        }

        LuaValue []luaArgs = new LuaValue[args.length+startIndex];

        if(parent!=null) {
            luaArgs[0] = onlyParentArgs[0];
        }


        for (int i = startIndex;i<luaArgs.length;++i) {
            luaArgs[i] = CoerceJavaToLua.coerce(args[i-startIndex]);
        }

        try {
            if (Util.isDebug() && !method.equals("onStep")) {
                //GLog.debug("Running script %s:%s", scriptFile, method);
            }
            if(defaultValue==null) {
                run(method, luaArgs);
                return null;
            }

            return (T) CoerceLuaToJava.coerce(
                    run(method, luaArgs),
                    defaultValue.getClass());
        } catch (Exception e) {
            ModError.doReport(Utils.format("Error while running script %s:%s", scriptFile, method), e);
            return defaultValue;
        }
    }
}
