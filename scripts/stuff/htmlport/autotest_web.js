// Web (TeaVM) built-in lua auto test (levelsTest) runner.
// Boots the game, enables LEVELS_TEST via the AboutScene 11-tap easter egg,
// returns to TitleScene (the bot then self-starts a run), and monitors
// scene transitions + fps + heap for a bounded soak window.
//
// Usage: node autotest_web.js [soakSeconds] [baseUrl]
const puppeteer = require('puppeteer');
const fs = require('fs');

const SOAK_S = parseInt(process.argv[2] || '420', 10);
const BASE = process.argv[3] || 'http://127.0.0.1:8081';

const sleep = ms => new Promise(r => setTimeout(r, ms));
const scene = p => p.evaluate(() => (window.__gameState || {}).scene || '?');

async function waitForScene(p, want, polls, interval = 2000) {
    for (let i = 0; i < polls; i++) {
        const s = await scene(p);
        if (s === want) return true;
        await sleep(interval);
    }
    return false;
}

(async () => {
    const browser = await puppeteer.launch({ headless: true, args: ['--no-sandbox', '--enable-unsafe-swiftshader', '--use-gl=swiftshader'] });
    const page = await browser.newPage();
    await page.setViewport({ width: 1024, height: 600 });
    page.on('pageerror', e => console.log('pageerror: ' + e.message.slice(0, 200)));
    page.on('popup', async p => { console.log('popup closed: ' + p.url().slice(0, 60)); await p.close().catch(() => {}); });

    console.log('booting ' + BASE + '/?debug=1');
    await page.goto(BASE + '/?debug=1', { waitUntil: 'domcontentloaded', timeout: 60000 });
    if (!await waitForScene(page, 'TitleScene', 60)) {
        console.log('FAIL: never reached TitleScene');
        await browser.close();
        process.exit(1);
    }
    console.log('TitleScene reached');

    const canvas = await page.$('canvas');
    const box = await canvas.boundingBox();
    const cx = x => box.x + x, cy = y => box.y + y;

    // --- open AboutScene: the About icon is the 4th icon of the left VBox
    // (Prefs, Discord, TG, About), 16px icons, gap 0 -> center ~(8,56).
    let inAbout = false;
    for (const y of [56, 48, 64, 40]) {
        await page.mouse.click(cx(8), cy(y));
        await sleep(2500);
        const s = await scene(page);
        if (s === 'AboutScene') { inAbout = true; break; }
        // close any window the tap may have opened (neutral dead spot, top center)
        await page.mouse.click(cx(400), cy(30));
        await sleep(1200);
    }
    if (!inAbout) {
        console.log('FAIL: AboutScene not reached');
        await page.screenshot({ path: '/tmp/rd-qa/autotest_stuck_title.png' });
        await browser.close();
        process.exit(1);
    }
    console.log('AboutScene reached');
    await sleep(2500);

    // --- locate the NYRDIE icon by frame diff: its Flare animates forever,
    // so two screenshots 400ms apart differ exactly around it. Shot band:
    // canvas y 100..220 (above the about text, below the page top).
    const clip = { x: box.x, y: box.y + 100, width: 800, height: 120 };
    const shotBuf = async () => (await page.screenshot({ clip })).toString('base64');
    const b64a = await shotBuf();
    await sleep(400);
    const b64b = await shotBuf();

    // diff in-page (decode both, mark pixels with channel delta > 24, centroid
    // of the changed cluster = flare/nyrdie position in band coords)
    const flare = await page.evaluate(async (da, db) => {
        const load = src => new Promise(res => { const im = new Image(); im.onload = () => res(im); im.src = 'data:image/png;base64,' + src; });
        const [ia, ib] = await Promise.all([load(da), load(db)]);
        const c = document.createElement('canvas'); c.width = ia.width; c.height = ia.height;
        const ctx = c.getContext('2d');
        ctx.drawImage(ia, 0, 0); const pa = ctx.getImageData(0, 0, c.width, c.height).data;
        ctx.clearRect(0, 0, c.width, c.height);
        ctx.drawImage(ib, 0, 0); const pb = ctx.getImageData(0, 0, c.width, c.height).data;
        let sx = 0, sy = 0, n = 0;
        for (let y = 0; y < c.height; y += 2) {
            for (let x = 0; x < c.width; x += 2) {
                const i = (y * c.width + x) * 4;
                const d = Math.abs(pa[i] - pb[i]) + Math.abs(pa[i + 1] - pb[i + 1]) + Math.abs(pa[i + 2] - pb[i + 2]);
                if (d > 72) { sx += x; sy += y; n++; }
            }
        }
        return n > 20 ? { x: Math.round(sx / n), y: Math.round(sy / n), n } : null;
    }, b64a, b64b);

    // nyrdie center: vision-measured sprite bbox (407,54) on the 800x480
    // landscape canvas, plus vertical neighbors
    const SPOTS = [[407, 54], [407, 45], [407, 62], [400, 54], [415, 54]];
    let nx = SPOTS[0][0], ny = SPOTS[0][1];
    if (flare) {
        console.log(`flare cluster (diagnostic): canvas(${flare.x},${100 + flare.y}) px=${flare.n}`);
    }
    const tapNyrdie = async (x, y) => {
        for (let i = 0; i < 11; i++) { await page.mouse.click(cx(x), cy(y)); await sleep(300); }
    };
    const leaveAbout = async () => {
        await page.keyboard.press('Escape');
        await sleep(2000);
        if (await scene(page) !== 'TitleScene') {
            await page.mouse.click(cx(792), cy(8)); // AboutScene ExitButton
            await sleep(2000);
        }
        return scene(page);
    };
    const waitAutoStart = async (ms) => {
        const t1 = Date.now();
        while (Date.now() - t1 < ms) {
            const s = await scene(page);
            if (s === 'IntroScene') { await page.mouse.click(cx(400), cy(240)); }
            if (s === 'GameScene' || s === 'InterlevelScene') return true;
            await sleep(1000);
        }
        return false;
    };

    await tapNyrdie(nx, ny);
    await sleep(1500);
    console.log('after taps: ' + await leaveAbout());

    const enterAbout = async () => {
        // neutral dead spot first - closes any quit-confirm window a previous
        // Escape may have left open on TitleScene
        await page.mouse.click(cx(650), cy(430));
        await sleep(1200);
        await page.mouse.click(cx(8), cy(56));
        await sleep(2500);
        return (await scene(page)) === 'AboutScene';
    };

    let started = await waitAutoStart(45000);
    if (!started) {
        // the taps missed - retry on the other candidate spots
        const spots = SPOTS.filter(([x, y]) => Math.abs(x - nx) + Math.abs(y - ny) > 2);
        for (const [rx, ry] of spots) {
            if (started) break;
            if (!await enterAbout()) {
                console.log(`retry (${rx},${ry}): About not reached, scene=${await scene(page)}`);
                continue;
            }
            await sleep(800);
            console.log(`retry: tap (${rx},${ry}) x11`);
            await tapNyrdie(rx, ry);
            await leaveAbout();
            started = await waitAutoStart(45000);
        }
    }
    if (!started) {
        console.log('FAIL: auto run never started (scene=' + await scene(page) + ')');
        const errs = await page.evaluate(() => (window.__jsErrLog || []).slice(-8));
        console.log('jsErrLog: ' + JSON.stringify(errs).slice(0, 800));
        await page.screenshot({ path: '/tmp/rd-qa/autotest_no_start.png' });
        await browser.close();
        process.exit(1);
    }
    console.log('auto run started');

    // --- soak monitor
    const samples = [];
    const soakT0 = Date.now();
    let lastScene = await scene(page), lastSceneT = Date.now();
    const sceneStretches = [];
    let lastFrames = await page.evaluate(() => (window.__gameState || {}).frames || 0), lastFramesT = soakT0;
    while (Date.now() - soakT0 < SOAK_S * 1000) {
        await sleep(5000);
        const now = Date.now();
        const st = await page.evaluate(() => {
            const g = window.__gameState || {};
            const mem = performance.memory || {};
            return {
                scene: g.scene, frames: g.frames || 0,
                heapMB: mem.usedJSHeapSize ? Math.round(mem.usedJSHeapSize / 1e6) : 0,
                err: (window.__jsErrLog || []).length,
            };
        });
        const fpsCalc = ((st.frames - lastFrames) * 1000 / (now - lastFramesT));
        samples.push({ t: Math.round((now - soakT0) / 1000), scene: st.scene, fps5s: Number(fpsCalc.toFixed(1)), heapMB: st.heapMB, errs: st.err });
        if (st.scene !== lastScene) {
            sceneStretches.push({ scene: lastScene, sec: Math.round((now - lastSceneT) / 1000) });
            console.log(`[t=${Math.round((now - soakT0) / 1000)}s] ${lastScene} -> ${st.scene} (${fpsCalc.toFixed(1)} fps)`);
            lastScene = st.scene; lastSceneT = now;
        }
        lastFrames = st.frames; lastFramesT = now;
    }
    sceneStretches.push({ scene: lastScene, sec: Math.round((Date.now() - lastSceneT) / 1000) });

    const errs = await page.evaluate(() => (window.__jsErrLog || []).slice(-12));
    const raf = await page.evaluate(() => window.__rafShimStats || {});
    const hops = sceneStretches.filter(s => s.scene === 'InterlevelScene').length;
    const report = {
        soakSeconds: SOAK_S,
        sceneStretches,
        hops,
        fpsAvg: (samples.reduce((a, s) => a + s.fps5s, 0) / Math.max(samples.length, 1)).toFixed(1),
        fpsMin: Math.min(...samples.map(s => s.fps5s)),
        heapLastMB: samples.length ? samples[samples.length - 1].heapMB : 0,
        heapMaxMB: Math.max(0, ...samples.map(s => s.heapMB)),
        jsErrCount: samples.length ? samples[samples.length - 1].errs : 0,
        jsErrTail: errs,
        raf,
    };
    fs.writeFileSync('/tmp/rd-qa/autotest_report.json', JSON.stringify(report, null, 1));
    console.log('hops: ' + hops + '  avg fps: ' + report.fpsAvg + '  min fps: ' + report.fpsMin
        + '  heap max: ' + report.heapMaxMB + 'MB  raf err: ' + (raf.err || 0));
    console.log('report -> /tmp/rd-qa/autotest_report.json');
    await browser.close();
})();
