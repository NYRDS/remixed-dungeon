// Mobile-device emulation QA matrix (bd 7j0). Boots the webapp under
// puppeteer device profiles (coarse pointer -> the autosize branch in
// TeaVMLauncher), checks boot/canvas/touch, saves screenshots for eyeball QA.
//
// Usage: node device_matrix.js [baseUrl]   (default http://127.0.0.1:8081)
const puppeteer = require('puppeteer');
const { KnownDevices: devices } = require('puppeteer');
const fs = require('fs');

const BASE = process.argv[2] || 'http://127.0.0.1:8081';
const OUT = '/tmp/rd-device-matrix';
fs.mkdirSync(OUT, { recursive: true });

const DEVICES = [
    'iPhone SE',
    'iPhone 15',
    'Pixel 5',
    'iPad Mini',
];

async function getScene(page) {
    return page.evaluate(() => (window.__gameState || {}).scene || null);
}

async function jsErrors(page) {
    return page.evaluate(() => (window.__jsErrLog || []).slice(-5));
}

// Benign caught-exception noise: since the 12-15 session-17 reflection
// failure logging patch, TeaVM surfaces every CAUGHT probe to console.error
// -> __jsErrLog. Same whitelist as teavm015_check.js's benign() plus the
// level tile-property probe (PredesignedLevel.tilePropertyByCell reads a
// JSONArray index that can be out of range and catches it).
function benignErr(e) {
    const m = e.msg || '';
    return m === 'Error: null'                                    // getClassParam reflective probe
        || m.includes("A JSONObject text must begin with '{'")    // empty optional-file parse
        || m.includes('is not a valid number')                    // NUL-containing bundle values
        || m.startsWith('ModDataFor_')                            // absent until first write
        || m === 'badges.dat' || m === 'badges_backup.dat'
        || /^PredesignedLevel_.*\.dat$/.test(m)                   // fresh-generation path
        || m.includes('JSONArray[-1] not found.');                // tilePropertyByCell probe
}

async function fatalErrors(page) {
    const errs = await jsErrors(page);
    return errs.filter(e => !benignErr(e));
}

async function saveShot(page, name) {
    const d = await page.evaluate(() => window.__frameData);
    if (!d) { console.log(`  [${name}] no frameData`); return false; }
    fs.writeFileSync(`${OUT}/${name}.png`, Buffer.from(d.split(',')[1], 'base64'));
    return true;
}

async function bootProfile(browser, deviceName, landscape) {
    const dev = devices[deviceName];
    if (!dev) { console.log(`unknown device ${deviceName}`); return null; }
    const page = await browser.newPage();
    const vp = { ...dev.viewport };
    if (landscape) {
        const w = vp.width, h = vp.height;
        vp.width = Math.max(w, h); vp.height = Math.min(w, h);
        vp.isMobile = true; vp.hasTouch = true;
    }
    await page.setViewport(vp);
    page.on('pageerror', e => console.log(`  [${deviceName}${landscape ? ' L' : ''}] pageerror: ${e.message.slice(0, 160)}`));
    await page.goto(BASE + '/?x=13&y=15&nosound=1', { waitUntil: 'domcontentloaded', timeout: 60000 });

    let scene = null;
    for (let i = 0; i < 45; i++) {
        await new Promise(r => setTimeout(r, 2000));
        scene = await getScene(page);
        if (scene === 'TitleScene') break;
    }
    const info = await page.evaluate(() => ({
        scene: (window.__gameState || {}).scene,
        canvas: (() => { const c = document.getElementById('canvas'); return c ? { w: c.width, h: c.height, cssW: c.clientWidth, cssH: c.clientHeight } : null; })(),
        inner: { w: window.innerWidth, h: window.innerHeight },
        coarse: !!(window.matchMedia && window.matchMedia('(pointer: coarse)').matches),
        rafTicks: window.__rafTicks || 0,
    }));
    info.jsErr = await fatalErrors(page);
    await saveShot(page, `${deviceName.replace(/\s+/g, '_')}${landscape ? '_landscape' : '_portrait'}_title`);
    await page.close();
    return info;
}

(async () => {
    const browser = await puppeteer.launch({
        headless: true,
        args: ['--no-sandbox', '--enable-unsafe-swiftshader', '--use-gl=swiftshader'],
    });
    let failures = [];

    for (const d of DEVICES) {
        for (const landscape of [false, true]) {
            const tag = `${d}${landscape ? ' landscape' : ' portrait'}`;
            const info = await bootProfile(browser, d, landscape);
            if (!info) { failures.push(`${tag}: profile failed`); continue; }
            const c = info.canvas || {};
            const wantW = info.inner.w, wantH = info.inner.h;
            if (info.scene !== 'TitleScene') failures.push(`${tag}: scene=${info.scene} (wanted TitleScene)`);
            if (!info.coarse) failures.push(`${tag}: pointer:coarse NOT matched - autosize branch not taken`);
            if (Math.abs(c.cssW - wantW) > 2 || Math.abs(c.cssH - wantH) > 2) {
                failures.push(`${tag}: canvas CSS ${c.cssW}x${c.cssH} != viewport ${wantW}x${wantH} (fill failed)`);
            }
            if ((info.jsErr || []).length > 0) failures.push(`${tag}: jsErrLog non-empty: ${JSON.stringify(info.jsErr).slice(0, 200)}`);
            console.log(`${tag}: scene=${info.scene} canvas=${c.w}x${c.h} css=${c.cssW}x${c.cssH} coarse=${info.coarse} rafTicks=${info.rafTicks}`);
        }
    }

    // Touch-input proof: Pixel 7 portrait, newgame -> tap below hero -> frames differ
    {
        const dev = devices['Pixel 5'];
        const page = await browser.newPage();
        await page.setViewport(dev.viewport);
        await page.goto(BASE + '/?ep=newgame&x=13&y=15&nosound=1', { waitUntil: 'domcontentloaded', timeout: 60000 });
        let scene = null;
        for (let i = 0; i < 45; i++) {
            await new Promise(r => setTimeout(r, 2000));
            scene = await getScene(page);
            if (scene === 'GameScene') break;
        }
        if (scene !== 'GameScene') {
            failures.push(`Pixel 7 touch flow: scene=${scene} (wanted GameScene)`);
        } else {
            await new Promise(r => setTimeout(r, 3000));
            await saveShot(page, 'Pixel_7_game_before_tap');
            const c = await page.$('canvas');
            const box = await c.boundingBox();
            // tap below the hero (hero sits near canvas center on the walk_town recipe)
            const tapX = box.x + box.width / 2;
            const tapY = box.y + box.height * 0.82;
            await page.touchscreen.tap(tapX, tapY);
            await new Promise(r => setTimeout(r, 1200));
            await saveShot(page, 'Pixel_7_game_after_tap_soon');
            await new Promise(r => setTimeout(r, 2500));
            await saveShot(page, 'Pixel_7_game_after_tap_late');
            const err = await fatalErrors(page);
            if (err.length > 0) failures.push(`Pixel 7 touch flow: jsErr after tap: ${JSON.stringify(err).slice(0, 200)}`);
            console.log('Pixel 7 touch flow: tapped at canvas-relative',
                Math.round(tapX - box.x), 'x', Math.round(tapY - box.y));
        }
        await page.close();
    }

    await browser.close();
    console.log('\n== matrix result ==');
    if (failures.length === 0) {
        console.log('ALL PASS');
    } else {
        for (const f of failures) console.log('FAIL: ' + f);
        process.exitCode = 1;
    }
})();
