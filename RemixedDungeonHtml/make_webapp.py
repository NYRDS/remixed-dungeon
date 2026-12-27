#!/usr/bin/env python3
"""Assemble a servable webapp dir for the TeaVM html build.

Layout expected by the gdx-teavm backend (AssetLoadImpl):
  <webroot>/index.html        page hosting the canvas
  <webroot>/teavm-app.js      TeaVM output (generateJavaScript task)
  <webroot>/assets/assets.txt preload manifest: type:kind:path:length:overwrite
  <webroot>/assets/<...>      game asset tree (RemixedDungeon/src/main/assets)

Usage: python3 make_webapp.py [--app-dir build/webapp]
After it, run serve.py --dir build/webapp and open http://localhost:8081
"""
import argparse
import hashlib
import os
import re
import shutil
import subprocess
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
ASSETS_SRC = os.path.normpath(os.path.join(HERE, "..", "RemixedDungeon", "src", "main", "assets"))
# line-based JSON i18n bundles read by StringsManager.useLocale via
# ModdingMode.getInputStream("strings_<lang>.json")
L10NS_SRC = os.path.join(HERE, "l10ns")


def build_teavm_js() -> str:
    subprocess.check_call(
        ["./gradlew", "-c", "settings.html.gradle", ":RemixedDungeonHtml:generateJavaScript",
         "--console=plain"],
        cwd=os.path.normpath(os.path.join(HERE, "..")),
    )
    return os.path.join(HERE, "build", "generated", "teavm", "js", "teavm-app.js")


# TeaVM's Long_fromNumber (double -> long cast) throws RangeError on Infinity/NaN
# (BigInt of a non-integer), while JVM semantics clamp to Long.MAX/MIN and map
# NaN to 0 - luaj's LuaDouble.tojstring hits this on tostring(inf). Patch the
# runtime helper until a local teavm-core build can replace the upstream jar.
LONG_FROM_NUMBER_SRC = (
    "Long_fromNumber = val => BigInt.asIntN(64, "
    "BigInt(val >= 0 ? Math.floor(val) : Math.ceil(val)))"
)
LONG_FROM_NUMBER_DST = (
    "Long_fromNumber = val => val !== val ? BigInt(0)"
    " : (val >= 9223372036854775808 ? BigInt('9223372036854775807')"
    " : (val < -9223372036854775808 ? BigInt('-9223372036854775808')"
    " : BigInt.asIntN(64, BigInt(val >= 0 ? Math.floor(val) : Math.ceil(val)))))"
)


def patch_teavm_js(js_text: str) -> str:
    if LONG_FROM_NUMBER_SRC in js_text:
        js_text = js_text.replace(LONG_FROM_NUMBER_SRC, LONG_FROM_NUMBER_DST)
    elif "val !== val ? BigInt(0)" in js_text:
        # the fork picked up the NaN/clamp guard upstream (formatting differs
        # from LONG_FROM_NUMBER_DST but the semantics match)
        pass
    else:
        print("warning: Long_fromNumber pattern not found - runtime patch skipped")
    js_text = patch_tea_input_coords(js_text)
    js_text = patch_reflection_failure_log(js_text)
    # keep a ring buffer of JS errors crossing into Java, with real JS stacks
    # (TeaVM's getStackTrace is always empty, so this is the only way to see
    # where a (JavaScript) TypeError actually came from)
    wrap_src = "$rt_wrapException = err => {\n    let ex = err[$rt_javaExceptionProp];"
    wrap_dst = (
        "$rt_wrapException = err => {\n"
        "    if (typeof window !== 'undefined') {\n"
        "        let rb = (window.__jsErrLog = window.__jsErrLog || []);\n"
        "        if (rb.length < 50) rb.push({msg: String(err && err.message || err),\n"
        "            stack: String(err && err.stack || '')});\n"
        "    }\n"
        "    let ex = err[$rt_javaExceptionProp];"
    )
    if wrap_src in js_text:
        js_text = js_text.replace(wrap_src, wrap_dst)
    else:
        print("warning: $rt_wrapException pattern not found - error log hook skipped")
    # TeaVM async suspensions unwind the frame chain SILENTLY (no exception, no
    # promise): when $rt_suspending() turns true the generated code breaks out
    # of the frame callback and parks the continuation on the native thread.
    # Record the JS stack at each unwind so a stalled loop can be attributed to
    # the exact suspension point (e.g. file IO inside level loading).
    susp_src = "$rt_suspending = () => {\n    let thread = $rt_nativeThread();\n    return thread != null && thread.isSuspending();\n}"
    susp_dst = (
        "$rt_suspending = () => {\n"
        "    let thread = $rt_nativeThread();\n"
        "    let r = thread != null && thread.isSuspending();\n"
        "    if (r && typeof window !== 'undefined') {\n"
        "        window.__lastSuspendStack = String(new Error().stack || '');\n"
        "        window.__lastSuspendAt = Date.now();\n"
        "    }\n"
        "    return r;\n"
        "}"
    )
    if susp_src in js_text:
        js_text = js_text.replace(susp_src, susp_dst)
    else:
        print("warning: $rt_suspending pattern not found - suspend tracer skipped")
    return js_text


# Java-side exceptions on TeaVM carry no stack frames, so a bare
# NoSuchMethodException (e.g. from a failed getMethod/getDeclaredConstructor
# during level generation) is otherwise unattributable. Wrap TeaVM's
# reflective lookup entry points to record which class/member failed.
REFL_HOOK_ANCHOR = "$rt_exports.main = $rt_export_main;"
REFL_HOOK_CODE = """{
const __reflWrap = (orig, label, withName) => (...a) => {
    try { return orig(...a); } catch (e) {
        try {
            let m = label + "(" + $rt_ustr(jl_Class_getName(a[0]));
            if (withName && typeof a[1] === "object" && a[1] !== null) m += ", " + $rt_ustr(a[1]);
            m += ") -> " + e;
            (window.__reflFail = window.__reflFail || []).push(m);
        } catch (e2) {}
        throw e;
    }
};
const __reflWrapIf = (name, label, withName) => {
    // some of these are dead-code-eliminated by TeaVM; ReferenceError means skip
    try {
        const cur = eval(name);
        if (typeof cur === "function") eval(name + " = __reflWrap(cur, label, withName)");
    } catch (e) {}
};
__reflWrapIf("jl_Class_getMethod", "getMethod", true);
__reflWrapIf("jl_Class_getDeclaredMethod", "getDeclaredMethod", true);
__reflWrapIf("jl_Class_getConstructor", "getConstructor", false);
__reflWrapIf("jl_Class_getDeclaredConstructor", "getDeclaredConstructor", false);
__reflWrapIf("jl_Class_newInstance", "newInstance", false);
}
"""


def patch_reflection_failure_log(js_text: str) -> str:
    if REFL_HOOK_ANCHOR not in js_text:
        print("warning: reflection hook anchor not found - no reflective failure logging")
        return js_text
    js_text = js_text.replace(REFL_HOOK_ANCHOR, REFL_HOOK_CODE + REFL_HOOK_ANCHOR, 1)
    print("reflection failure logging installed (5 entry points wrapped)")
    return js_text


# xpenatan gdx-teavm 1.3.0 TeaInput.getSubPixelAbsoluteLeft/Top advances its
# second loop with the wrong local (elem = curr.getOffsetParent() instead of
# elem.getOffsetParent()), so any canvas offset coming from a parent element
# (e.g. our centered #game-container) is dropped and every click lands
# shifted by that offset. Replace the clientXY -> canvasXY conversion with
# getBoundingClientRect(), which is viewport-relative (ancestor scroll
# already included) and pairs directly with clientX/clientY; keep the
# canvas-pixel / CSS-client ratio so CSS scaling still maps correctly.
TEA_INPUT_COORD_FUNCS = {
    # generated fn name: (event param, client prop, rect prop, canvas size prop, client size fn)
    "getRelativeX0": ("$e", "clientX", "left", "width", "getClientWidth"),
    "getRelativeY0": ("$e", "clientY", "top", "height", "getClientHeight"),
    "getRelativeX": ("$touch", "clientX", "left", "width", "getClientWidth"),
    "getRelativeY": ("$touch", "clientY", "top", "height", "getClientHeight"),
}


def patch_tea_input_coords(js_text: str) -> str:
    patched = 0
    for fn, (ev, client, rect, size, dim_fn) in TEA_INPUT_COORD_FUNCS.items():
        pattern = re.compile(
            r"([\w$]+)_TeaInput_" + fn
            + r" = \(\$this, " + re.escape(ev) + r", \$target\) => \{\n"
            r"    return [^\n]*\n\},")
        def repl(m, fn=fn, ev=ev, client=client, rect=rect, size=size, dim_fn=dim_fn):
            p = m.group(1)
            return (f"{p}_TeaInput_{fn} = ($this, {ev}, $target) => {{\n"
                    f"    return jl_Math_round($target.{size} * 1.0"
                    f" / {p}_TeaInput_{dim_fn}($this, $target)"
                    f" * ({ev}.{client} - $target.getBoundingClientRect().{rect}));\n}},")
        js_text, n = pattern.subn(repl, js_text)
        patched += n
    if patched < len(TEA_INPUT_COORD_FUNCS):
        print(f"warning: TeaInput coord patch applied to {patched}/"
              f"{len(TEA_INPUT_COORD_FUNCS)} functions")
    else:
        print("TeaInput coord patch: 4 functions rewritten (getBoundingClientRect)")
    return js_text


INDEX_HTML = """<!DOCTYPE html>
<html>
<head>
    <title>Remixed Dungeon</title>
    <meta http-equiv="Content-Type" content="text/html; charset=utf-8">
    <!-- user-scalable=no + touch-action:none keep pinch/double-tap zoom from
         fighting TeaInput on phones; viewport-fit=cover + the safe-area
         padding below keep the canvas out of notches/home indicators -->
    <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no,viewport-fit=cover">
    <meta name="theme-color" content="#000000">
    <!-- PWA / Add-to-Home-Screen: standalone fullscreen, own (more durable
         on iOS) storage container. See bd 7j0 / 827. -->
    <link rel="manifest" href="manifest.webmanifest">
    <meta name="mobile-web-app-capable" content="yes">
    <meta name="apple-mobile-web-app-capable" content="yes">
    <meta name="apple-mobile-web-app-status-bar-style" content="black-translucent">
    <meta name="apple-mobile-web-app-title" content="Remixed Dungeon">
    <link rel="apple-touch-icon" href="assets/icon-180.png">
    <style>
        html, body { height: 100%; overscroll-behavior: none; }
        body { margin: 0; padding: 0; background: #000; color: #fff;
               font-family: Arial, sans-serif; }
        #game-container { position: relative; width: 800px; height: 480px;
                          margin: 20px auto; }
        /* The buffer is CSS-pixel sized (dpr deliberately not applied - the
           TeaVM backend's usePhysicalPixels would cost 4-9x fragments on
           3x-dpr phones for a pixel-art game). pixelated keeps the browser's
           upscale nearest-neighbor instead of blurry bilinear on real
           handsets; on dpr=1 screens it is a no-op. */
        #canvas { width: 100%; height: 100%; touch-action: none;
                  image-rendering: pixelated; }
        /* Touch devices (and narrow windows): the game fills the viewport,
           kept out of notches/home indicators by the safe-area insets.
           Desktop keeps the centered 800x480 layout. */
        @media (pointer: coarse), (max-width: 900px) {
            #game-container {
                position: fixed;
                left: env(safe-area-inset-left);
                right: env(safe-area-inset-right);
                top: env(safe-area-inset-top);
                bottom: env(safe-area-inset-bottom);
                width: auto; height: auto; margin: 0;
            }
        }
        #loading { position: absolute; top: 50%; left: 50%; transform: translate(-50%, -50%);
                   font-size: 24px; }
        #heavyload { position: absolute; left: 0; right: 0; top: 0; bottom: 0;
                     display: none; align-items: center; justify-content: center;
                     background: rgba(0,0,0,0.72); z-index: 9000; }
        #heavyload .panel { display: flex; flex-direction: column; align-items: center;
                            gap: 12px; padding: 20px 34px; border-radius: 6px;
                            background: rgba(20,20,20,0.9); border: 1px solid #444; }
        #heavyload img { max-width: 260px; image-rendering: pixelated; }
        #heavyload .label { font-size: 15px; color: #cfcfcf; }
        #heavyload .bar { width: 220px; height: 10px; border: 1px solid #666;
                          background: #111; overflow: hidden; }
        #heavyload .bar > div { height: 100%; width: 0%; background: #9aab8d; }
        #heavyload .bar.indeterminate > div {
            width: 35%; animation: rdslide 1.1s linear infinite; }
        @keyframes rdslide { from { margin-left: -35%; } to { margin-left: 100%; } }
    </style>
</head>
<body>
    <script>
        // Heavy-resource splash: window.__rdLoad is the registry Java code
        // (HeavyLoad.java) drives via JSBody. A load only becomes visible
        // after 400ms in flight, so fast fetches (localhost, browser cache)
        // never flash the overlay at the player.
        window.__rdLoad = (function() {
            var loads = {};
            var el = null, labelText = null, bar = null, barFill = null, showTimer = null;
            function ensureEl() {
                if (el) { return; }
                el = document.createElement('div');
                el.id = 'heavyload';
                var panel = document.createElement('div');
                panel.className = 'panel';
                var img = document.createElement('img');
                img.src = 'assets/rd-icon.png';
                img.onerror = function() { img.style.display = 'none'; };
                labelText = document.createElement('div');
                labelText.className = 'label';
                bar = document.createElement('div');
                bar.className = 'bar';
                barFill = document.createElement('div');
                bar.appendChild(barFill);
                panel.appendChild(img);
                panel.appendChild(labelText);
                panel.appendChild(bar);
                el.appendChild(panel);
                document.body.appendChild(el);
            }
            function refresh() {
                var ids = Object.keys(loads);
                if (ids.length === 0) {
                    if (showTimer) { clearTimeout(showTimer); showTimer = null; }
                    if (el) { el.style.display = 'none'; }
                    return;
                }
                var cur = loads[ids[ids.length - 1]];
                if (!cur.shown) {
                    if (Date.now() - cur.at < 400) { return; }
                    cur.shown = true;
                }
                ensureEl();
                labelText.textContent = cur.label;
                if (cur.total > 0) {
                    bar.className = 'bar';
                    barFill.style.width = Math.min(100, Math.round(100 * cur.loaded / cur.total)) + '%';
                } else {
                    bar.className = 'bar indeterminate';
                }
                el.style.display = 'flex';
            }
            return {
                start: function(id, label) {
                    loads[id] = { label: label || 'Loading…', loaded: 0, total: 0,
                                  at: Date.now(), shown: false };
                    if (!showTimer) {
                        showTimer = setInterval(refresh, 200);
                    }
                    refresh();
                },
                progress: function(id, loaded, total) {
                    var cur = loads[id];
                    if (!cur) { return; }
                    cur.loaded = loaded;
                    cur.total = total || 0;
                    refresh();
                },
                end: function(id) {
                    delete loads[id];
                    refresh();
                },
                active: function() { return Object.keys(loads); }
            };
        })();
        // bd 827: IndexedDB mirror of the rdg_file_* localStorage save vault.
        // localStorage is the fast sync store (boot restore) but is small and
        // iOS ITP purges it after 7 idle days; IndexedDB is the durable
        // shadow copy. The game mirrors every file put/remove here via JSBody
        // (fire-and-forget: the promise chain serializes transactions).
        // getAll() is the one-shot boot merge the java side pulls to heal
        // entries localStorage lost, and to import the legacy vault on first
        // run. Stats surface in the ?debug=1 overlay.
        window.__rdIdb = (function() {
            var dbp = null, stats = { ok: 0, fail: 0, err: '' };
            function open() {
                if (!dbp) {
                    dbp = new Promise(function(res, rej) {
                        try {
                            var req = indexedDB.open('remixed-dungeon-files', 1);
                            req.onupgradeneeded = function() {
                                req.result.createObjectStore('files');
                            };
                            req.onsuccess = function() { res(req.result); };
                            req.onerror = function() { rej(req.error); };
                            req.onblocked = function() { rej(new Error('idb blocked')); };
                        } catch (e) { rej(e); }
                    });
                }
                return dbp;
            }
            function tx(mode, fn) {
                return open().then(function(db) {
                    return new Promise(function(res, rej) {
                        var t = db.transaction('files', mode);
                        var r = fn(t.objectStore('files'));
                        t.oncomplete = function() { res(r); };
                        t.onerror = function() { rej(t.error); };
                        t.onabort = function() { rej(t.error || new Error('idb abort')); };
                    });
                });
            }
            return {
                set: function(k, v) {
                    tx('readwrite', function(s) { s.put(v, k); })
                        .then(function() { stats.ok++; },
                              function(e) { stats.fail++; stats.err = String(e);
                                            console.error('rdIdb put failed: ' + e); });
                },
                del: function(k) {
                    tx('readwrite', function(s) { s.delete(k); })
                        .then(function() { stats.ok++; },
                              function(e) { stats.fail++; stats.err = String(e); });
                },
                getAll: function() {
                    return tx('readonly', function(s) {
                        return { keys: s.getAllKeys(), vals: s.getAll() };
                    }).then(function(r) {
                        return { keys: r.keys.result, vals: r.vals.result };
                    });
                },
                stats: function() { return stats; }
            };
        })();
        // navigator.storage.persist() exempts the origin from automatic
        // storage eviction (the iOS ITP purge included). Grant needs user
        // interaction - arm on the first pointer/key event. Result lands in
        // __rdPersist for the debug overlay; standalone-installed PWAs are
        // exempt from ITP anyway, this covers plain browser-tab play.
        (function() {
            var done = false;
            function tryPersist() {
                if (done) { return; }
                done = true;
                if (!navigator.storage || !navigator.storage.persist) {
                    window.__rdPersist = 'unsupported';
                    return;
                }
                window.__rdPersist = 'pending';
                navigator.storage.persisted().then(function(p) {
                    if (p) { window.__rdPersist = 'persisted'; return; }
                    navigator.storage.persist().then(function(g) {
                        window.__rdPersist = g ? 'granted' : 'denied';
                    }, function(e) { window.__rdPersist = 'error: ' + e; });
                }, function(e) { window.__rdPersist = 'error: ' + e; });
            }
            document.addEventListener('pointerdown', tryPersist, { once: true });
            document.addEventListener('keydown', tryPersist, { once: true });
        })();
        // rAF never fires in an occluded pane/tab, which stalls the whole game.
        // Occlusion comes in two flavors: visibilityState 'hidden' (real background
        // tab) and 'visible' but throttled (embedded pane in an unfocused window) -
        // real rAF just never delivers in both. So: schedule via real rAF, and arm
        // a 250ms timer as a stall fallback. When rAF is punctual (any normal
        // visible page) the fallback no-ops; when rAF is dead the fallback drives
        // frames at timer pace (throttled to ~1/s; GameLoop clamps dt to 250ms, so
        // game time advances at ~0.25x).
        (function() {
            var origRAF = window.requestAnimationFrame.bind(window);
            var synthT = 0;
            var lastRafFire = 0;
            window.__rafCbCounts = new Map();
            window.__rafShimStats = { sched: 0, fired: 0, viaRaf: 0, viaFallback: 0, viaWorker: 0, err: 0 };
            // Web-worker ticker: unlike the page's timers and rAF, a worker's
            // setInterval keeps firing (at ~500ms) when the page is occluded or
            // backgrounded. Every scheduled frame registers with it; a frame
            // that rAF (or the starvation timer) hasn't run within 600ms of its
            // schedule is fired from the tick, so the game keeps making
            // progress instead of hard-freezing in the background.
            var pendingFrames = [];
            var workerOn = false;
            try {
                var blob = new Blob(
                    ['setInterval(function(){postMessage(0)},500);'],
                    {type: 'application/javascript'});
                var w = new Worker(URL.createObjectURL(blob));
                w.onmessage = function() {
                    workerOn = true;
                    window.__workerTicks = (window.__workerTicks || 0) + 1;
                    if (pendingFrames.length === 0) { return; }
                    var now = Date.now();
                    var still = [];
                    for (var i = 0; i < pendingFrames.length; i++) {
                        var p = pendingFrames[i];
                        if (p.done) { continue; }
                        if (now - p.at > 600) {
                            p.done = true;
                            window.__rafShimStats.viaWorker++;
                            runFrame(p.cb, 0, false);
                        } else {
                            still.push(p);
                        }
                    }
                    pendingFrames = still;
                };
            } catch (e) { window.__rafShimStats.noWorker = true; }
            var runFrame = function(cb, t, viaRaf) {
                window.__rafShimStats.fired++;
                var before = window.__rafShimStats.sched;
                var r = undefined;
                try {
                    r = cb(synthT);
                } catch (e) {
                    window.__rafShimStats.err++;
                    window.__errors.push('shim cb error: ' + e + ' :: ' + (e && e.stack ? String(e.stack).split('\\n').slice(0, 60).join(' | ') : 'no stack'));
                    // a thrown frame never reached its self-reschedule, which
                    // killed the whole loop (bd trader-hang: one swallowed
                    // lua error = permanent freeze). Poke the loop's last
                    // callback; rate-limited so a persistently throwing
                    // frame degrades to a 2s error drip instead of spam.
                    var now = Date.now();
                    if (!window.__lastKickAt || now - window.__lastKickAt > 2000) {
                        window.__lastKickAt = now;
                        setTimeout(function() { try { window.__kickLoop(); } catch (e2) {} }, 50);
                    }
                    return;
                }
                if (viaRaf) { window.__rafShimStats.viaRaf++; synthT = t; }
                else { window.__rafShimStats.viaFallback++; synthT += 250; }
                // TeaVM async suspension: a blocking call (latch await, sleep)
                // unwinds the frame as a returned Promise; the loop stops until
                // it resolves. Log both that and a plain "no reschedule" stall.
                if (r && typeof r.then === 'function') {
                    window.__errors.push('shim: frame suspended async (promise returned)');
                    r.then(function() {
                            window.__errors.push('shim: async frame resumed');
                        }, function(e) {
                            window.__rafShimStats.err++;
                            window.__errors.push('shim: async frame failed: ' + e);
                        });
                    return;
                }
                if (window.__rafShimStats.sched === before) {
                    window.__rafShimStats.err++;
                    window.__errors.push('shim: chain stalled - frame cb returned without rescheduling');
                }
                try {
                    window.__frameData =
                        document.getElementById('canvas').toDataURL('image/png');
                } catch (e) {}
            };
            window.requestAnimationFrame = function(cb) {
                window.__rafShimStats.sched++;
                // Remember the most recent scheduled callback: the game's frame
                // loop reschedules itself, so on a stall the last one is the
                // loop's continuation and can be poked with __kickLoop().
                window.__lastGameRafCb = cb;
                window.__lastScheduleAt = Date.now();
                var done = false;
                var pending = { done: false, at: Date.now(), cb: cb };
                pendingFrames.push(pending);
                window.__pendingCount = pendingFrames.length;
                origRAF(function(t) {
                    if (done) { return; }
                    done = true;
                    pending.done = true;
                    lastRafFire = Date.now();
                    runFrame(cb, t, true);
                });
                // Starvation timer for the lightly-throttled case (fires at
                // ~250ms); the worker tick above is the last resort when even
                // page timers stop running.
                if (Date.now() - lastRafFire > 1000) {
                    setTimeout(function() {
                        if (done) { return; }
                        done = true;
                        pending.done = true;
                        runFrame(cb, 0, false);
                    }, 250);
                }
                return 0;
            };
        })();
        // Emergency restart for the TeaApplication frame loop: re-invoke the
        // game's last frame callback; it reschedules itself if still alive.
        window.__kickLoop = function() {
            var cb = window.__lastGameRafCb;
            if (!cb) { return 'no cb'; }
            try { cb(0); return 'kicked'; } catch (e) { return 'kick threw: ' + e; }
        };
        // Perf watchdog: sample the render heartbeat every 5s. When the game
        // crawls while the document is visible, dump one line into __errors
        // with the rAF shim split (viaRaf = frames are slow, viaFallback/
        // viaWorker = rAF is dead/throttled) - that split is the whole
        // attribution. Also time measureMemory (gcHint) - real Chrome has it,
        // headless does not, so its cost can only be seen here.
        window.__fps = -1;
        setInterval(function() {
            var s = window.__gameState || {};
            var now = Date.now();
            var w = window.__perfWatch || (window.__perfWatch = { last: now, lastFrames: s.frames || 0,
                raf: { viaRaf: 0, viaFallback: 0, viaWorker: 0 } });
            var dt = (now - w.last) / 1000;
            if (dt < 4.5) { return; }
            w.last = now;
            var frames = s.frames || 0;
            window.__fps = Math.round((frames - w.lastFrames) / dt);
            w.lastFrames = frames;
            var st = window.__rafShimStats || {};
            var dRaf = (st.viaRaf || 0) - w.raf.viaRaf;
            var dFall = (st.viaFallback || 0) - w.raf.viaFallback;
            var dWork = (st.viaWorker || 0) - w.raf.viaWorker;
            w.raf = { viaRaf: st.viaRaf || 0, viaFallback: st.viaFallback || 0, viaWorker: st.viaWorker || 0 };
            var src = dWork > 0 ? 'worker' : (dFall > 0 ? 'timer' : 'raf');
            if (dRaf === 0 && dFall === 0 && dWork === 0) { src = 'stalled'; }
            var badge = document.getElementById('rd-fps-badge');
            if (!badge) {
                badge = document.createElement('div');
                badge.id = 'rd-fps-badge';
                badge.style.cssText = 'position:fixed;left:4px;bottom:4px;z-index:9999;'
                    + 'font:10px monospace;padding:1px 5px;border-radius:3px;'
                    + 'background:rgba(0,0,0,0.55);color:#0f0;opacity:0.75;pointer-events:none;';
                document.body.appendChild(badge);
            }
            badge.textContent = window.__fps + 'fps ' + src;
            badge.style.color = window.__fps >= 40 ? '#0f0' : (window.__fps >= 15 ? '#ff0' : '#f44');
            if (window.__fps < 15 && document.visibilityState === 'visible') {
                var mem = performance.memory ? Math.round(performance.memory.usedJSHeapSize / 1048576) : '?';
                window.__errors.push('[perf] fps=' + window.__fps + ' src=' + src + ' vis=visible heapMB=' + mem
                    + ' raf=' + JSON.stringify(st));
            }
        }, 5000);
        if (window.performance && performance.measureMemory) {
            var origMM = performance.measureMemory.bind(performance);
            performance.measureMemory = function(opts) {
                var t0 = Date.now();
                var p = origMM(opts);
                try {
                    p['finally'](function() {
                        var ms = Date.now() - t0;
                        window.__lastMeasureMemoryMs = ms;
                        if (ms > 200) {
                            window.__errors.push('[perf] measureMemory took ' + ms + 'ms');
                        }
                    });
                } catch (ignored) {}
                return p;
            };
        }
        // ?debug=1 (or #debug) overlay: orientation + virtual resolution,
        // durable-storage state (bd 827), java telemetry (scene, idb merge),
        // raf shim split, error counts. Read-only, pointer-events:none.
        (function() {
            if (location.search.indexOf('debug=1') < 0
                && location.hash.indexOf('debug') < 0) { return; }
            var el = document.createElement('div');
            el.id = 'rd-debug';
            el.style.cssText = 'position:fixed;right:4px;top:4px;z-index:9999;'
                + 'font:10px monospace;line-height:1.35;padding:6px 8px;'
                + 'background:rgba(0,0,0,0.65);color:#0f0;white-space:pre;'
                + 'pointer-events:none;text-align:left;';
            document.body.appendChild(el);
            setInterval(function() {
                var s = window.__gameState || {};
                var st = window.__rafShimStats || {};
                var idb = window.__rdIdb ? window.__rdIdb.stats() : { ok: '?', fail: '?' };
                var lsn = 0, ls = 0;
                try {
                    for (var i = 0; i < localStorage.length; i++) {
                        var k = localStorage.key(i);
                        if (k && k.indexOf('rdg_file_') === 0) {
                            lsn++;
                            ls += (localStorage.getItem(k) || '').length;
                        }
                    }
                } catch (e) { lsn = -1; }
                var w = innerWidth, h = innerHeight;
                el.textContent =
                    (w > h ? 'LANDSCAPE' : 'PORTRAIT') + ' ' + w + 'x' + h
                        + ' dpr=' + (window.devicePixelRatio || 1) + '\\n'
                    + 'persist=' + (window.__rdPersist || '?')
                    + ' idb ok=' + idb.ok + ' fail=' + idb.fail + '\\n'
                    + 'lsFiles=' + lsn + ' lsKB=' + Math.round(ls / 1024) + '\\n'
                    + 'java: orient=' + (s.orientation || '?')
                    + ' vw=' + (s.vw || '?') + 'x' + (s.vh || '?') + '\\n'
                    + 'scene=' + (s.sceneName || '?')
                    + ' idbMerge=' + (s.idbMergeDone ? 'done' : 'pending')
                    + ' ' + (s.idbStats || '') + '\\n'
                    + 'frames=' + (s.frames || 0) + ' fps=' + (window.__fps || '?') + '\\n'
                    + 'raf=' + JSON.stringify(st) + '\\n'
                    + 'errors=' + (window.__errors || []).length
                    + ' suspends=' + (window.__suspends || []).length;
            }, 1000);
        })();
        // boot error capture - must run before teavm-app.js
        window.__errors = [];
        window.__logs = [];
        window.addEventListener('error', function(e) {
            var stack = (e.error && e.error.stack) ? String(e.error.stack) : '';
            window.__errors.push(String(e.message) + ' @ ' + String(e.filename || '?') + ':' + e.lineno
                + (stack ? ' STACK: ' + stack.substring(0, 2000) : ''));
            if (e.error) {
                window.__lastError = e.error;
                try {
                    window.__lastErrorProps = {};
                    var o = e.error;
                    do {
                        Object.getOwnPropertyNames(o).forEach(function(k) {
                            if (!(k in window.__lastErrorProps)) {
                                var v;
                                try { v = String(o[k]); } catch (err) { v = '<unavailable>'; }
                                window.__lastErrorProps[k] = v.substring(0, 300);
                            }
                        });
                        o = Object.getPrototypeOf(o);
                    } while (o && o !== Object.prototype);
                } catch (err) {}
            }
        });
        window.addEventListener('unhandledrejection', function(e) {
            window.__errors.push('rejection: ' + String(e.reason));
        });
        (function() {
            var origLog = console.log.bind(console);
            console.log = function() {
                var a = Array.prototype.slice.call(arguments);
                if (window.__logs.length < 500) window.__logs.push(a.map(String).join(' '));
                origLog.apply(null, a);
            };
            var origErr = console.error.bind(console);
            console.error = function() {
                var a = Array.prototype.slice.call(arguments);
                window.__errors.push(a.map(String).join(' '));
                origErr.apply(null, a);
            };
            var origWarn = console.warn.bind(console);
            console.warn = function() {
                var a = Array.prototype.slice.call(arguments);
                if (window.__logs.length < 500) window.__logs.push('WARN: ' + a.map(String).join(' '));
                origWarn.apply(null, a);
            };
        })();
    </script>
    <div id="game-container">
        <div id="loading">Loading Remixed Dungeon...</div>
        <canvas id="canvas" tabindex="1"></canvas>
    </div>
    <script type="text/javascript" src="teavm-app.js"></script>
    <script>
        // TeaVM coroutine tracer: TeaVM async calls unwind the JS stack
        // SILENTLY via TeaVMThread.suspend (no exception, no promise), which
        // kills the rAF frame chain until thread.resume(). Log every suspend
        // with a JS stack so a stalled loop can be attributed.
        (function() {
            if (!window.TeaVMThread) { return; }
            var proto = window.TeaVMThread.prototype;
            window.__suspends = [];
            var origSuspend = proto.suspend;
            proto.suspend = function(cb) {
                try {
                    var st = '';
                    try { st = (new Error().stack || '').split('\\n').slice(1, 8).join(' | '); } catch (e) {}
                    window.__suspends.push(st);
                    if (window.__suspends.length > 30) { window.__suspends.shift(); }
                    window.__gameState = window.__gameState || {};
                    window.__gameState.lastSuspend = Date.now();
                } catch (e) {}
                return origSuspend.call(this, cb);
            };
            // push() stashes continuation frames when an async call unwinds -
            // catches suspensions regardless of which check flag was used
            var origPush = proto.push;
            proto.push = function() {
                try {
                    window.__pushCount = (window.__pushCount || 0) + 1;
                    if (!window.__lastPushStack) {
                        window.__lastPushStack = (new Error().stack || '').split('\\n').slice(1, 8).join(' | ');
                    }
                    window.__gameState = window.__gameState || {};
                    window.__gameState.lastPush = Date.now();
                } catch (e) {}
                return origPush.apply(this, arguments);
            };
            var origResume = proto.resume;
            proto.resume = function() {
                try {
                    window.__gameState = window.__gameState || {};
                    window.__gameState.lastResume = Date.now();
                } catch (e) {}
                return origResume.call(this);
            };
        })();
        // count render-loop ticks so the boot overlay can retire itself once
        // the game is actually drawing
        (function() {
            var ticks = 0;
            var orig = window.requestAnimationFrame;
            if (!orig) { return; }
            window.requestAnimationFrame = function(cb) {
                ticks++;
                window.__rafTicks = ticks;
                return orig.call(window, cb);
            };
        })();
        // TeaVM exports the entry point as main() - plain script tags put it
        // on window, so start the game explicitly
        if (typeof main === "function") {
            main();
        } else {
            document.getElementById("loading").textContent =
                "teavm-app.js did not export main()";
        }
        // the game never touches this div; once the render loop is ticking it
        // only covers the canvas, so drop it
        (function() {
            var tries = 0;
            var timer = setInterval(function() {
                tries++;
                if (window.__rafTicks > 5 || tries > 30) {
                    clearInterval(timer);
                    var el = document.getElementById("loading");
                    if (el) { el.style.display = "none"; }
                }
            }, 1000);
        })();
        // service worker (bd 4pex): installability + offline play. Secure
        // contexts only (https, or localhost for QA) - on plain http LAN
        // serving the browser would reject the registration with a console
        // error, so gate it here.
        if ('serviceWorker' in navigator
            && (location.protocol === 'https:'
                || location.hostname === 'localhost'
                || location.hostname === '127.0.0.1')) {
            navigator.serviceWorker.register('sw.js').then(function(reg) {
                window.__swState = 'registered';
            }).catch(function(e) {
                window.__swState = 'failed: ' + e;
                console.warn('SW registration failed: ' + e);
            });
        } else {
            window.__swState = 'insecure-context';
        }
    </script>
</body>
</html>
"""


def find_backend_jar() -> str:
    """Locate the gdx-teavm backend jar in the gradle cache."""
    import glob
    hits = glob.glob(os.path.expanduser(
        "~/.gradle/caches/modules-2/files-2.1/com.github.xpenatan.gdx-teavm/"
        "backend-teavm/*/*/backend-teavm-*.jar"))
    hits = [h for h in hits if not h.endswith("sources.jar")]
    if not hits:
        raise SystemExit("backend-teavm jar not found in gradle cache")
    return sorted(hits)[-1]


def find_freetype_jar() -> str:
    """Locate the gdx-teavm freetype jar (ships the emscripten freetype.js)."""
    import glob
    hits = glob.glob(os.path.expanduser(
        "~/.gradle/caches/modules-2/files-2.1/com.github.xpenatan.gdx-teavm/"
        "gdx-freetype-teavm/*/*/gdx-freetype-teavm-*.jar"))
    hits = [h for h in hits if not h.endswith("sources.jar")]
    if not hits:
        raise SystemExit("gdx-freetype-teavm jar not found in gradle cache")
    return sorted(hits)[-1]


def extract_backend_resources(app_dir: str) -> None:
    """TeaApplication.initGdx() loads <page>/scripts/gdx.wasm.js and the
    preload screen wants assets/startup-logo.png - both are backend jar
    resources that TeaBuilder would normally copy into the webapp.
    freetype.js (emscripten freetype Module) comes from gdx-freetype-teavm;
    TeaVMLauncher's preload listener loads <page>/scripts/freetype.js before
    the game starts, so FreeTypeFontGenerator works."""
    import zipfile
    jar = find_backend_jar()
    os.makedirs(os.path.join(app_dir, "scripts"), exist_ok=True)
    with zipfile.ZipFile(jar) as z:
        with z.open("gdx.wasm.js") as src, \
                open(os.path.join(app_dir, "scripts", "gdx.wasm.js"), "wb") as dst:
            shutil.copyfileobj(src, dst)
        with z.open("startup-logo.png") as src, \
                open(os.path.join(app_dir, "assets", "startup-logo.png"), "wb") as dst:
            shutil.copyfileobj(src, dst)
    with zipfile.ZipFile(find_freetype_jar()) as z:
        with z.open("freetype.js") as src, \
                open(os.path.join(app_dir, "scripts", "freetype.js"), "wb") as dst:
            shutil.copyfileobj(src, dst)


# gdx classpath resources the game reads via Gdx.files.classpath (e.g. the
# default BitmapFont). On web the Classpath file storage is populated only
# from 'c:' entries in assets.txt, so ship them alongside the game assets.
CLASSPATH_RESOURCES = [
    "com/badlogic/gdx/utils/lsans-15.fnt",
    "com/badlogic/gdx/utils/lsans-15.png",
]


def extract_classpath_resources(assets_dir: str, lines: list) -> None:
    import glob
    import zipfile
    jars = glob.glob(os.path.expanduser(
        "~/.gradle/caches/modules-2/files-2.1/com.badlogicgames.gdx/gdx/*/*/gdx-*.jar"))
    # only the core gdx jar, not -sources and not sibling artifacts
    jars = [j for j in jars if "/gdx/" in j and not j.endswith("sources.jar")]
    if not jars:
        raise SystemExit("gdx jar not found in gradle cache")
    jars.sort()
    with zipfile.ZipFile(jars[-1]) as z:
        for res in CLASSPATH_RESOURCES:
            target = os.path.join(assets_dir, res)
            os.makedirs(os.path.dirname(target), exist_ok=True)
            with z.open(res) as src, open(target, "wb") as dst:
                shutil.copyfileobj(src, dst)
            lines.append("c:b:%s:%d:0" % (res, os.path.getsize(target)))


def transcode_ogg_fallbacks(assets_dir: str) -> None:
    """iOS Safari has no vorbis decoder: ship an mp3 twin of every ogg as a
    serve-only file. Deliberately NOT in assets.txt/index.lst - the boot
    preload would otherwise hold both audio copies in the JS heap for every
    player; WebAudio fetches the twin over http only when canPlayType says
    the browser can't decode ogg. Needs ffmpeg on the build host (no CI
    builds the webapp today, so this is a local-recipe requirement)."""
    import subprocess
    for root, _dirs, files in os.walk(assets_dir):
        for name in sorted(files):
            if not name.lower().endswith((".ogg", ".oga")):
                continue
            src = os.path.join(root, name)
            dst = os.path.splitext(src)[0] + ".mp3"
            if os.path.exists(dst):
                continue
            subprocess.check_call(
                ["ffmpeg", "-y", "-loglevel", "error", "-i", src,
                 "-codec:a", "libmp3lame", "-q:a", "4", dst])


def gen_pwa_shell(app_dir: str, icon_src: str) -> None:
    """PWA shell (bd 7j0): manifest + icons for Add-to-Home-Screen.
    Installed web apps get standalone fullscreen chrome and, on iOS, a more
    durable storage container than a plain Safari tab (pairs with bd 827).
    Icons are nearest-neighbor scaled from the xxxhdpi launcher icon with
    ffmpeg (already required for the mp3 twins)."""
    if not os.path.exists(icon_src):
        print("warning: launcher icon missing, PWA icons skipped")
        icon_src = None
    else:
        import subprocess
        for size in (192, 512, 180):
            dst = os.path.join(app_dir, "assets", "icon-%d.png" % size)
            subprocess.check_call(
                ["ffmpeg", "-y", "-loglevel", "error", "-i", icon_src,
                 "-vf", "scale=%d:%d:flags=neighbor" % (size, size), dst])
    manifest = {
        "name": "Remixed Dungeon",
        "short_name": "RemixedDungeon",
        "description": "Classic roguelike with mods and lua scripting",
        "start_url": "./",
        "scope": "./",
        "display": "fullscreen",
        "orientation": "any",
        "background_color": "#000000",
        "theme_color": "#000000",
        "icons": [
            {"src": "assets/icon-192.png", "sizes": "192x192", "type": "image/png",
             "purpose": "any"},
            {"src": "assets/icon-512.png", "sizes": "512x512", "type": "image/png",
             "purpose": "any maskable"},
        ],
    }
    import json
    with open(os.path.join(app_dir, "manifest.webmanifest"), "w") as f:
        json.dump(manifest, f, indent=2)


SERVICE_WORKER_JS = """// Remixed Dungeon service worker (bd 4pex): makes the PWA installable
// (Chrome's install criteria need a fetch handler) and playable offline.
// Generated by make_webapp.py - the cache name embeds the teavm-app.js
// content hash, so a rebuilt app swaps caches wholesale on activate.
var CACHE = 'rd-@BUILD_STAMP@';
var SHELL = [
    'index.html',
    'teavm-app.js',
    'manifest.webmanifest',
    'scripts/freetype.js',
    'assets/rd-icon.png',
    'assets/icon-192.png',
    'assets/icon-512.png',
    'assets/icon-180.png'
];

self.addEventListener('install', function(e) {
    e.waitUntil(caches.open(CACHE).then(function(c) {
        return Promise.all(SHELL.map(function(u) {
            return c.add(u).catch(function() {}); // tolerate missing optionals
        }));
    }).then(function() { return self.skipWaiting(); }));
});

self.addEventListener('activate', function(e) {
    e.waitUntil(caches.keys().then(function(keys) {
        return Promise.all(keys.filter(function(k) { return k !== CACHE; })
            .map(function(k) { return caches.delete(k); }));
    }).then(function() { return self.clients.claim(); }));
});

self.addEventListener('fetch', function(e) {
    var req = e.request;
    if (req.method !== 'GET' || req.headers.has('range')) { return; }
    var url = new URL(req.url);
    if (url.origin !== location.origin) { return; }
    // shell: network-first so a new build is never served stale (the cache
    // fallback keeps offline boots alive). Everything else: cache-first -
    // assets are stable within a build and the cache name changes per build.
    var netFirst = req.mode === 'navigate'
        || url.pathname.endsWith('/teavm-app.js')
        || url.pathname.endsWith('/index.html');
    e.respondWith((netFirst
        ? fetch(req).then(function(res) {
              var copy = res.clone();
              caches.open(CACHE).then(function(c) { c.put(req, copy); });
              return res;
          }).catch(function() {
              return caches.match(req).then(function(hit) {
                  return hit || Response.error();
              });
          })
        : caches.match(req).then(function(hit) {
              if (hit) { return hit; }
              return fetch(req).then(function(res) {
                  var copy = res.clone();
                  caches.open(CACHE).then(function(c) { c.put(req, copy); });
                  return res;
              });
          })));
});
"""


def gen_service_worker(app_dir: str, build_stamp: str) -> None:
    """Write sw.js with the build stamp baked into the cache name."""
    with open(os.path.join(app_dir, "sw.js"), "w") as f:
        f.write(SERVICE_WORKER_JS.replace("@BUILD_STAMP@", build_stamp))


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--app-dir", default=os.path.join(HERE, "build", "webapp"))
    parser.add_argument("--skip-build", action="store_true",
                        help="reuse build/generated/teavm/js/teavm-app.js as-is")
    args = parser.parse_args()

    app_dir = os.path.abspath(args.app_dir)
    assets_dir = os.path.join(app_dir, "assets")

    if os.path.isdir(assets_dir):
        shutil.rmtree(assets_dir)
    os.makedirs(assets_dir)

    js_src = os.path.join(HERE, "build", "generated", "teavm", "js", "teavm-app.js")
    if args.skip_build or not os.path.exists(js_src):
        if not os.path.exists(js_src):
            js_src = build_teavm_js()
    if not args.skip_build and os.environ.get("MAKE_WEBAPP_BUILD") == "1":
        js_src = build_teavm_js()
    if os.path.exists(js_src):
        age_h = (time.time() - os.path.getmtime(js_src)) / 3600
        if age_h > 24 and not args.skip_build:
            print("warning: teavm-app.js is %.0f hours old - lua-interface-map.json "
                  "(and every other build input) has moved on since; force a fresh "
                  "build with MAKE_WEBAPP_BUILD=1 before QA." % age_h)

    with open(js_src, "r", encoding="utf-8") as f:
        js_text = f.read()
    js_text = patch_teavm_js(js_text)
    with open(os.path.join(app_dir, "teavm-app.js"), "w", encoding="utf-8") as f:
        f.write(js_text)
    for extra in ("teavm-app.js.map", "teavm-app.js.teavmdbg"):
        side = os.path.join(os.path.dirname(js_src), extra)
        if os.path.exists(side):
            shutil.copy2(side, os.path.join(app_dir, extra))

    with open(os.path.join(app_dir, "index.html"), "w") as f:
        f.write(INDEX_HTML)

    extract_backend_resources(app_dir)

    # game-branded icon for the heavy-load splash (the backend's own
    # startup-logo.png is the stock libGDX logo)
    icon_src = os.path.join(HERE, "..", "RemixedDungeon", "src", "main",
                            "res", "drawable-xxxhdpi", "ic_launcher.png")
    if os.path.exists(icon_src):
        shutil.copy2(icon_src, os.path.join(app_dir, "assets", "rd-icon.png"))

    gen_pwa_shell(app_dir, icon_src)

    # (the service worker is generated at the end of main(), after the asset
    # manifests exist - its cache name pins both the JS and the manifests)

    # CJK fallback font: shipped as a plain static file (fonts/), NOT in the
    # assets manifest - the game lazy-fetches it on first need and an 18MB
    # preload would sit in the JS heap for every player. See SystemText
    # requestFallbackFont().
    fonts_src = os.path.join(HERE, "..", "RemixedDungeonDesktop",
                             "src", "desktop", "d_assets", "fonts")
    fonts_dir = os.path.join(app_dir, "fonts")
    os.makedirs(fonts_dir, exist_ok=True)
    for name in ("LXGWWenKaiScreen.ttf",):
        src = os.path.join(fonts_src, name)
        if os.path.exists(src):
            shutil.copy2(src, os.path.join(fonts_dir, name))
        else:
            raise SystemExit("CJK fallback font missing: %s" % src)

    lines = []
    count = 0
    # followlinks: assets/scripts is a symlink to the repo-root scripts/ tree
    for root, _dirs, files in os.walk(ASSETS_SRC, followlinks=True):
        for name in files:
            src = os.path.join(root, name)
            rel = os.path.relpath(src, ASSETS_SRC).replace(os.sep, "/")
            dst = os.path.join(assets_dir, rel)
            os.makedirs(os.path.dirname(dst), exist_ok=True)
            shutil.copy2(src, dst)
            size = os.path.getsize(src)
            # i=Internal, b=Binary, no local overwrite
            lines.append("i:b:%s:%d:0" % (rel, size))
            count += 1

    extract_classpath_resources(assets_dir, lines)

    # i18n bundles - StringsManager parses strings_<lang>.json at boot
    for name in sorted(os.listdir(L10NS_SRC)):
        if not name.endswith(".json"):
            continue
        src = os.path.join(L10NS_SRC, name)
        shutil.copy2(src, os.path.join(assets_dir, name))
        lines.append("i:b:%s:%d:0" % (name, os.path.getsize(src)))
        count += 1

    # mp3 twins for vorbis-less browsers (iOS Safari) - serve-only, never
    # preloaded, so placed after every manifest line was collected
    transcode_ogg_fallbacks(assets_dir)

    # TeaVM cannot list directories over http - ship the manifest paths as a
    # preloaded plain-text index so ModdingMode.listResources can discover
    # scripts/items, effects etc. (ItemFactory registers lua items from it)
    index_lines = [ln.split(":")[2] for ln in lines if ln.count(":") >= 4]
    index_path = os.path.join(assets_dir, "index.lst")
    with open(index_path, "w") as f:
        f.write("\n".join(index_lines) + "\n")
    index_size = os.path.getsize(index_path)
    index_entry = "i:b:index.lst:%d:0" % index_size
    count += 1

    # Lazy loading (bd nc4c): split the boot preload. The boot manifest keeps
    # only what first paint + newgame read synchronously; everything else
    # streams in a second phase kicked after the app starts (preload() with
    # the deferred manifest), while the player sits on the title screen.
    # Excluded from boot:
    #   - strings_<lang>.json except en: 6MB of 19 locales, only ONE is ever
    #     parsed per session (the saved locale file is added to the boot set
    #     at runtime by RpdPreloadApplicationListener; an in-game language
    #     switch to a not-yet-loaded file lazy-fetches via HeavyLoad);
    #   - sound/*: WebAudio falls back to the served file per element when a
    #     sound was never preloaded (that is how the mp3 twins already play),
    #     so oggs do not need to sit in the boot fetch at all.
    # index.lst and assets_deferred.txt stay boot-preloaded: the index is the
    # existence oracle for deferred paths (Assets.exists), and the deferred
    # manifest must be fetchable to start phase 2.
    boot_lines = []
    deferred_lines = []
    for ln in lines:
        parts = ln.split(":")
        path = parts[2] if len(parts) >= 5 else ""
        if path.startswith("strings_") and path != "strings_en.json":
            deferred_lines.append(ln)
        elif path.startswith("sound/"):
            deferred_lines.append(ln)
        else:
            boot_lines.append(ln)

    deferred_manifest = os.path.join(assets_dir, "assets_deferred.txt")
    with open(deferred_manifest, "w") as f:
        f.write("\n".join(deferred_lines) + "\n")
    deferred_entry = "i:b:assets_deferred.txt:%d:0" % os.path.getsize(deferred_manifest)
    count += 1

    boot_lines.append(index_entry)
    boot_lines.append(deferred_entry)

    with open(os.path.join(assets_dir, "assets.txt"), "w") as f:
        f.write("\n".join(boot_lines) + "\n")

    # service worker (bd 4pex): the cache name pins BOTH the JS build and the
    # asset manifests, so a rebuilt app (or asset-only change - lua scripts,
    # locale split) installs a fresh cache and evicts the previous one;
    # cache-first asset serving can otherwise go stale inside QA runs
    hasher = hashlib.sha1()
    hasher.update(js_text.encode("utf-8"))
    with open(os.path.join(assets_dir, "assets.txt"), "rb") as f:
        hasher.update(f.read())
    with open(deferred_manifest, "rb") as f:
        hasher.update(f.read())
    gen_service_worker(app_dir, hasher.hexdigest()[:12])

    boot_bytes = sum(int(ln.split(":")[3]) for ln in boot_lines if ln.count(":") >= 4)
    deferred_bytes = sum(int(ln.split(":")[3]) for ln in deferred_lines if ln.count(":") >= 4)
    print("webapp ready: %s (%d assets, %.1f MB on disk)" % (
        app_dir, count, sum(os.path.getsize(os.path.join(dp, fn))
                            for dp, _dn, fns in os.walk(assets_dir) for fn in fns) / 1e6))
    print("lazy split: boot manifest %d entries %.2f MB, deferred %d entries %.2f MB" % (
        len(boot_lines), boot_bytes / 1e6, len(deferred_lines), deferred_bytes / 1e6))


if __name__ == "__main__":
    sys.exit(main())
