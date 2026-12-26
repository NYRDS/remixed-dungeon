# Jumpy Rat 🐀

A tiny HTML5 **Flappy Bird** clone built with **Remixed Dungeon** sprite assets, in the same spirit as the `mob-viewer` tool.

The player is the dungeon *Rat* mob (`rat.png` + `spritesDesc/Rat.json`). Brick pipes are tiled from `tiles0.png`, the backdrop is `water0.png`, all drawn from the live game assets folder.

## Play

The game must be served over HTTP (it uses ES modules + `fetch`), just like `mob-viewer`:

```bash
# from the project root
python3 -m http.server 8080
```

Then open: <http://localhost:8080/jumpy-rat/index.html>

### Controls
- **Tap / Click** the canvas — flap
- **Space**, **↑**, or **W** — flap
- Avoid the brick pipes; don't hit the ground.
- On death, tap to restart.

Your best score is saved to `localStorage` (`jumpyRatBest`).

## How it works

```
jumpy-rat/
├── index.html        # page + overlays (start / game-over)
├── assets -> ../RemixedDungeon/src/main/assets/   # symlink to game assets
└── js/
    ├── main.js         # entry: load assets, wire input, run RAF loop
    ├── assets.js       # loadSprite / loadTexture (same scheme as mob-viewer)
    ├── spritesheet.js  # frame-index → source rect helper
    ├── renderer.js     # all canvas drawing (bg, pipes, ground, rat, HUD, FX)
    └── game.js         # state machine + physics + collisions + particles
```

The rat animation cycles the `idle` frames (0,1) as a wingbeat, switches to the `die` frame (11) on death, and tilts based on vertical velocity — classic flappy feel.

## Notes
- Pure HTML/Canvas/JS, no build step, no dependencies.
- Pixel-perfect rendering via `image-rendering: pixelated`.
- Responsive: scales to viewport while keeping the 240×360 playfield aspect.
