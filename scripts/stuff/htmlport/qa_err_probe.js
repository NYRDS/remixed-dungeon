// Capture console output during an auto-test run to get lua error file:line.
const puppeteer = require('puppeteer');
const fs = require('fs');
const sleep = ms => new Promise(r => setTimeout(r, ms));
const scene = p => p.evaluate(() => (window.__gameState || {}).scene || '?');

(async () => {
    const browser = await puppeteer.launch({ headless: true, args: ['--no-sandbox', '--enable-unsafe-swiftshader', '--use-gl=swiftshader'] });
    const page = await browser.newPage();
    await page.setViewport({ width: 1024, height: 600 });
    const lines = [];
    page.on('console', m => lines.push(m.text()));
    page.on('pageerror', e => lines.push('PAGEERROR: ' + e.message.slice(0, 300)));

    await page.goto('http://127.0.0.1:8081/', { waitUntil: 'domcontentloaded', timeout: 60000 });
    for (let i = 0; i < 60; i++) { if (await scene(page) === 'TitleScene') break; await sleep(2000); }

    const canvas = await page.$('canvas');
    const box = await canvas.boundingBox();
    const cx = x => box.x + x, cy = y => box.y + y;
    await page.mouse.click(cx(8), cy(56));
    await sleep(2500);
    console.log('scene: ' + await scene(page));
    const tap = async () => { for (let i = 0; i < 11; i++) { await page.mouse.click(cx(407), cy(54)); await sleep(300); } };
    await tap();
    await page.keyboard.press('Escape');
    for (let i = 0; i < 90; i++) {
        const s = await scene(page);
        if (s === 'GameScene' || s === 'InterlevelScene') break;
        if (s === 'IntroScene') await page.mouse.click(cx(400), cy(240));
        await sleep(1000);
    }
    console.log('run scene: ' + await scene(page));

    // clear the boot noise, then capture 60s of play
    lines.length = 0;
    await sleep(60000);

    fs.writeFileSync('/tmp/rd-qa/console_capture.txt', lines.join('\n'));
    console.log('captured ' + lines.length + ' lines -> /tmp/rd-qa/console_capture.txt');
    await browser.close();
})();
