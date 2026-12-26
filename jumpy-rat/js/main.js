// main.js - Entry point: load assets, wire input, run the loop.

import { Renderer } from './renderer.js';
import { Game } from './game.js';
import { loadSprite, loadTexture } from './assets.js';

// Surface any uncaught error visibly on the page (aids debugging).
window.addEventListener('error', (e) => {
  document.body.insertAdjacentHTML('beforeend',
    `<pre style="color:#e94560;background:#000;padding:10px;font:11px monospace;white-space:pre-wrap;">${
      String(e.error ? e.error.stack : e.message).replace(/</g, '&lt;')}</pre>`);
});
window.addEventListener('unhandledrejection', (e) => {
  document.body.insertAdjacentHTML('beforeend',
    `<pre style="color:#e94560;background:#000;padding:10px;font:11px monospace;white-space:pre-wrap;">PROMISE: ${
      String(e.reason && e.reason.stack ? e.reason.stack : e.reason).replace(/</g, '&lt;')}</pre>`);
});

async function init() {
    const canvas = document.getElementById('game');
    const renderer = new Renderer(canvas);

    // Load Remixed Dungeon assets in parallel.
    // - rat: player sprite (rat.png + spritesDesc/Rat.json)
    // - tilesX: sewer tile sheet tiles0_x.png (256x256, 16x16 tiles)
    //   indices per tilemapDesc/tiles_x_default.json (walls=16/17/18, floor=0/1/2...)
    // - water: animated sewer water (water0.png, 4 frames)
    const [rat, tilesX, water] = await Promise.all([
        loadSprite('Rat'),
        loadTexture('tiles0_x.png'),
        loadTexture('water0.png'),
    ]);

    const assets = { rat, tilesX, water };
    const game = new Game(canvas, renderer, assets);
    window.spriteViewerGame = game;   // exposed for debugging/tests
    window.__jrGame = game;

    // ---- UI overlays ----
    const startScreen = document.getElementById('startScreen');
    const gameOverScreen = document.getElementById('gameOverScreen');
    const finalScoreEl = document.getElementById('finalScore');
    const bestScoreEl = document.getElementById('bestScore');

    game.onStateChange = (state) => {
        startScreen.classList.toggle('hidden', state !== 'ready');
        if (state === 'dead') {
            finalScoreEl.textContent = String(game.score);
            bestScoreEl.textContent = String(game.best);
            gameOverScreen.classList.remove('hidden');
        } else {
            gameOverScreen.classList.add('hidden');
        }
    };

    // ---- Input: flap on tap / click / space ----
    const flap = (e) => {
        if (e) e.preventDefault();
        game.flap();
    };

    canvas.addEventListener('mousedown', flap);
    canvas.addEventListener('touchstart', flap, { passive: false });

    window.addEventListener('keydown', (e) => {
        if (e.code === 'Space' || e.code === 'ArrowUp' || e.code === 'KeyW') {
            e.preventDefault();
            game.flap();
        }
    });

    // ---- Main loop (fixed-ish; dt-agnostic for simplicity, ~60fps) ----
    function loop() {
        game.update();
        game.render();
        requestAnimationFrame(loop);
    }
    requestAnimationFrame(loop);
}

init().catch((err) => {
    console.error('Jumpy Rat failed to start:', err);
    document.body.insertAdjacentHTML(
        'beforeend',
        `<div style="color:#e94560;padding:20px;font-family:monospace;">
            Failed to load: ${err.message}.<br>
            Run a static server from the project root, e.g.<br>
            <code>python3 -m http.server 8080</code><br>
            then open <code>http://localhost:8080/jumpy-rat/index.html</code>
        </div>`
    );
});
