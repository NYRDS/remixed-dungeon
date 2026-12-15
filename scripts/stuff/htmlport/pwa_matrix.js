// PWA acceptance matrix (bd 4pex / 827 / i1l0):
//   A. fresh profile: boot -> newgame+save -> files mirrored into IndexedDB
//      (fire-and-forget writes), service worker registered
//   B. bd 827: wipe localStorage (simulates the iOS ITP 7-day purge) ->
//      reload -> IDB merge restores everything (idbStats.merged > 0)
//   C. bd 4pex: orientation auto-layout - portrait build -> rotate viewport
//      -> landscape build, scene restarts (RemixedDungeon.landscape())
//   D. bd 4pex: offline boot through the service worker cache
//
// Usage: node pwa_matrix.js [baseUrl]   (default http://127.0.0.1:8081)
const puppeteer = require('puppeteer');
const { KnownDevices: devices } = require('puppeteer');

const BASE = process.argv[2] || 'http://127.0.0.1:8081';

async function waitForScene(page, want, maxPolls, settleMs = 0) {
    let scene = null;
    for (let i = 0; i < maxPolls; i++) {
        await new Promise(r => setTimeout(r, 2000));
        scene = await page.evaluate(() => (window.__gameState || {}).scene || null);
        if (scene === want) {
            if (settleMs) await new Promise(r => setTimeout(r, settleMs));
            return scene;
        }
    }
    return scene;
}

async function lsFileCount(page) {
    return page.evaluate(() => {
        let n = 0;
        for (let i = 0; i < localStorage.length; i++) {
            const k = localStorage.key(i);
            if (k && k.indexOf('rdg_file_') === 0) n++;
        }
        return n;
    });
}

async function jsErrors(page) {
    return page.evaluate(() => (window.__errors || []).slice(-8));
}

(async () => {
    const browser = await puppeteer.launch({
        headless: true,
        args: ['--no-sandbox', '--enable-unsafe-swiftshader', '--use-gl=swiftshader'],
    });
    const failures = [];

    // fresh isolated profile so the IDB/LS story starts from zero
    const ctx = await browser.createBrowserContext();

    // --- A: fresh boot -> save -> IDB mirror + SW registered ---
    {
        const page = await ctx.newPage();
        await page.setViewport({ width: 1024, height: 600 });
        page.on('pageerror', e => console.log('  [A] pageerror: ' + e.message.slice(0, 160)));
        await page.goto(BASE + '/?ep=newgame&x=13&y=15&save=1&nosound=1', { waitUntil: 'domcontentloaded', timeout: 60000 });
        const scene = await waitForScene(page, 'GameScene', 45, 6000);
        if (scene !== 'GameScene') {
            failures.push(`A: scene=${scene} (wanted GameScene)`);
        } else {
            const d = await page.evaluate(async () => ({
                idbStats: (window.__gameState || {}).idbStats || '?',
                idbKeys: window.__rdIdb ? (await window.__rdIdb.getAll()).keys.length : -1,
                lsFiles: (() => { let n = 0; for (let i = 0; i < localStorage.length; i++) { const k = localStorage.key(i); if (k && k.indexOf('rdg_file_') === 0) n++; } return n; })(),
                sw: window.__swState || 'none',
                persist: window.__rdPersist || 'no-gesture-yet',
            }));
            if (d.lsFiles < 5) failures.push(`A: lsFiles=${d.lsFiles} (save should populate >= 5 root files)`);
            if (d.idbKeys < 5) failures.push(`A: idbKeys=${d.idbKeys} (writes should mirror into IDB)`);
            if (d.sw !== 'registered') failures.push(`A: swState=${d.sw}`);
            console.log(`A: lsFiles=${d.lsFiles} idbKeys=${d.idbKeys} sw=${d.sw} persist=${d.persist} stats=${d.idbStats}`);
        }
        // keep the page (and its storage) for phases B/C
        global.__pageA = page;
    }

    // --- B: localStorage eviction -> IDB restore-merge ---
    {
        const page = global.__pageA;
        await page.evaluate(() => {
            const drop = [];
            for (let i = 0; i < localStorage.length; i++) {
                const k = localStorage.key(i);
                if (k && k.indexOf('rdg_file_') === 0) drop.push(k);
            }
            drop.forEach(k => localStorage.removeItem(k));
        });
        const before = await lsFileCount(page);
        await page.reload({ waitUntil: 'domcontentloaded', timeout: 60000 });
        // boot + let the async IDB merge land
        await waitForScene(page, 'TitleScene', 45);
        await new Promise(r => setTimeout(r, 4000));
        const d = await page.evaluate(() => ({
            idbStats: (window.__gameState || {}).idbStats || '?',
            mergeDone: (window.__gameState || {}).idbMergeDone,
        }));
        const after = await lsFileCount(page);
        const merged = parseInt((d.idbStats.match(/merged=(\d+)/) || [0, 0])[1], 10);
        if (before !== 0) failures.push(`B: wipe left ${before} ls files`);
        if (!d.mergeDone) failures.push('B: idbMergeDone=false after boot');
        if (merged <= 0) failures.push(`B: merged=${merged} (IDB restore should heal LS)`);
        if (after < 5) failures.push(`B: lsFiles after heal=${after}`);
        console.log(`B: wiped ${before} -> merged=${merged} -> lsFiles=${after} (${d.idbStats})`);
        await page.close();
    }

    // --- C: orientation flip (Pixel 5 portrait -> landscape) ---
    {
        const page = await ctx.newPage();
        const dev = devices['Pixel 5'];
        await page.setViewport(dev.viewport);
        page.on('pageerror', e => console.log('  [C] pageerror: ' + e.message.slice(0, 160)));
        await page.goto(BASE + '/?nosound=1', { waitUntil: 'domcontentloaded', timeout: 60000 });
        await waitForScene(page, 'TitleScene', 45);
        await new Promise(r => setTimeout(r, 3000));
        let t = await page.evaluate(() => ({
            orient: (window.__gameState || {}).orientation,
            vw: (window.__gameState || {}).vw,
            vh: (window.__gameState || {}).vh,
        }));
        if (t.orient !== 'portrait') failures.push(`C: portrait boot orientation=${t.orient} (vw=${t.vw} vh=${t.vh})`);
        if (t.vw > t.vh) failures.push(`C: portrait virtual resolution is landscape (${t.vw}x${t.vh})`);

        // rotate: same device, swapped viewport
        const vp = { ...dev.viewport };
        const w = vp.width, h = vp.height;
        vp.width = Math.max(w, h); vp.height = Math.min(w, h);
        vp.isMobile = true; vp.hasTouch = true;
        await page.setViewport(vp);
        await new Promise(r => setTimeout(r, 4000));
        t = await page.evaluate(() => ({
            orient: (window.__gameState || {}).orientation,
            vw: (window.__gameState || {}).vw,
            vh: (window.__gameState || {}).vh,
            scene: (window.__gameState || {}).sceneName,
        }));
        if (t.orient !== 'landscape') failures.push(`C: after rotate orientation=${t.orient} (vw=${t.vw} vh=${t.vh})`);
        if (t.vw < t.vh) failures.push(`C: after rotate virtual resolution is portrait (${t.vw}x${t.vh})`);
        if (t.scene !== 'TitleScene') failures.push(`C: scene after rotate=${t.scene} (restart should rebuild)`);
        console.log(`C: portrait ok -> rotate -> landscape ok (vw=${t.vw} vh=${t.vh} scene=${t.scene})`);
        await page.close();
    }

    // --- D: offline boot through the SW cache ---
    {
        // warm context already has the SW from phase A (same origin)
        const page = await ctx.newPage();
        page.on('pageerror', e => console.log('  [D] pageerror: ' + e.message.slice(0, 160)));
        await page.goto(BASE + '/?nosound=1', { waitUntil: 'domcontentloaded', timeout: 60000 });
        const reg = await page.evaluate(() => !!navigator.serviceWorker);
        if (!reg) { failures.push('D: no service worker container'); }
        await page.setOfflineMode(true);
        await page.reload({ waitUntil: 'domcontentloaded', timeout: 60000 });
        const scene = await waitForScene(page, 'TitleScene', 45);
        if (scene !== 'TitleScene') {
            failures.push(`D: offline boot scene=${scene} (wanted TitleScene - SW cache miss?)`);
        } else {
            console.log('D: offline boot -> TitleScene OK');
        }
        await page.setOfflineMode(false);
        await page.close();
    }

    await ctx.close();
    await browser.close();
    console.log('\n== pwa matrix result ==');
    if (failures.length === 0) {
        console.log('ALL PASS');
    } else {
        for (const f of failures) console.log('FAIL: ' + f);
        process.exitCode = 1;
    }
})();
