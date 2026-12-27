// Portrait PWA visual QA: phone-sized portrait viewport, capture title +
// gameplay screenshots + orientation telemetry for the vision check.
const puppeteer = require('puppeteer');
const fs = require('fs');
const sleep = ms => new Promise(r => setTimeout(r, ms));
const scene = p => p.evaluate(() => (window.__gameState || {}).scene || '?');

(async () => {
    const browser = await puppeteer.launch({ headless: true, args: ['--no-sandbox', '--enable-unsafe-swiftshader', '--use-gl=swiftshader'] });
    const page = await browser.newPage();
    await page.setViewport({ width: 412, height: 915, isMobile: true, hasTouch: true, deviceScaleFactor: 2 });
    page.on('pageerror', e => console.log('pageerror: ' + e.message.slice(0, 200)));

    // 1) title screen in portrait (no ?debug=1 - the overlay pollutes the
    // vision check; add it back manually when testing the overlay itself)
    await page.goto('http://127.0.0.1:8081/', { waitUntil: 'domcontentloaded', timeout: 60000 });
    for (let i = 0; i < 60; i++) { if (await scene(page) === 'TitleScene') break; await sleep(2000); }
    await sleep(3000);
    console.log('title scene: ' + await scene(page));
    const titleTel = await page.evaluate(() => ({
        orientation: (window.__gameState || {}).orientation,
        vw: (window.__gameState || {}).vw, vh: (window.__gameState || {}).vh,
    }));
    console.log('title telemetry: ' + JSON.stringify(titleTel));
    await page.screenshot({ path: '/tmp/rd-qa/portrait_title.png' });

    // 2) gameplay in portrait
    await page.goto('http://127.0.0.1:8081/?ep=newgame&nosound=1', { waitUntil: 'domcontentloaded', timeout: 60000 });
    for (let i = 0; i < 60; i++) {
        const s = await scene(page);
        if (s === 'GameScene') break;
        await sleep(2000);
    }
    await sleep(6000);
    console.log('game scene: ' + await scene(page));
    const gameTel = await page.evaluate(() => ({
        orientation: (window.__gameState || {}).orientation,
        vw: (window.__gameState || {}).vw, vh: (window.__gameState || {}).vh,
    }));
    console.log('game telemetry: ' + JSON.stringify(gameTel));
    await page.screenshot({ path: '/tmp/rd-qa/portrait_game.png' });

    // 3) rotate viewport to landscape mid-game (PWA rotate flow)
    await page.setViewport({ width: 915, height: 412, isMobile: true, hasTouch: true, deviceScaleFactor: 2 });
    await sleep(8000);
    const rotTel = await page.evaluate(() => ({
        orientation: (window.__gameState || {}).orientation,
        vw: (window.__gameState || {}).vw, vh: (window.__gameState || {}).vh,
        scene: (window.__gameState || {}).scene,
    }));
    console.log('rotated telemetry: ' + JSON.stringify(rotTel));
    await page.screenshot({ path: '/tmp/rd-qa/landscape_game.png' });

    fs.writeFileSync('/tmp/rd-qa/portrait_telemetry.json', JSON.stringify({ titleTel, gameTel, rotTel }, null, 1));
    console.log('done');
    await browser.close();
})();
