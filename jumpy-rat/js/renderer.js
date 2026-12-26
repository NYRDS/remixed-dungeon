// renderer.js - All canvas drawing for Jumpy Rat.
// Uses real Remixed Dungeon sewer tiles (see tiles.js for indices).

import { tileRect, drawTile } from './spritesheet.js';
import { SEWER, PIPE, variant } from './tiles.js';

const TS = 16;          // source tile size
const SCALE = 2;        // on-canvas scale -> 32x32 tiles on a 240-wide field
const TILE = TS * SCALE;

export class Renderer {
    constructor(canvas) {
        this.canvas = canvas;
        this.ctx = canvas.getContext('2d');
        this.ctx.imageSmoothingEnabled = false;
        this.W = canvas.width;
        this.H = canvas.height;
        this._t = 0;
    }

    tick(dt) { this._t += dt; }

    // ============================================================ Background
    // Dark sewer void: a faint tiled-stone wall receding into darkness,
    // parallax-scrolling slowly. No busy textures -- keeps the rat readable.
    drawBackground(assets, scroll, groundY) {
        const { ctx, W } = this;

        // Deep gradient sky (cave opening -> dark)
        const grad = ctx.createLinearGradient(0, 0, 0, groundY);
        grad.addColorStop(0, '#0a0e1a');
        grad.addColorStop(0.6, '#121a2b');
        grad.addColorStop(1, '#1b2638');
        ctx.fillStyle = grad;
        ctx.fillRect(0, 0, W, groundY);

        // Faint wall-stone pattern, parallax (slow), heavily darkened.
        const sheet = assets.tilesX;          // tiles0_x.png
        const off = -((scroll * 0.35) % TILE);
        ctx.globalAlpha = 0.18;
        for (let y = -TILE; y < groundY; y += TILE) {
            // checker of two WALL variants for subtle texture
            const row = Math.round(y / TILE);
            for (let x = off - TILE; x < W + TILE; x += TILE) {
                const col = Math.round((x - off) / TILE);
                const idx = variant(SEWER.WALL, row * 7 + col);
                drawTile(ctx, sheet, idx, x, y, TILE);
            }
        }
        ctx.globalAlpha = 1;

        // Far background torches (ambient glow), slower parallax
        this._drawTorches(scroll * 0.5);
    }

    _drawTorches(scroll) {
        const { ctx, W } = this;
        const spacing = 120;
        const off = -((scroll % spacing) + spacing);
        for (let x = off; x < W + spacing; x += spacing) {
            const y = 40;
            const g = ctx.createRadialGradient(x + 6, y + 4, 1, x + 6, y + 4, 26);
            g.addColorStop(0, 'rgba(255, 176, 64, 0.45)');
            g.addColorStop(0.5, 'rgba(233, 69, 96, 0.18)');
            g.addColorStop(1, 'rgba(233, 69, 96, 0)');
            ctx.fillStyle = g;
            ctx.fillRect(x - 20, y - 22, 52, 52);
            // flickering flame
            const f = 4 + Math.sin(this._t * 0.02 + x) * 1;
            ctx.fillStyle = '#ffce54';
            ctx.fillRect(x + 4, y + 2, 4, f);
            ctx.fillStyle = '#e94560';
            ctx.fillRect(x + 5, y + 4, 2, 2);
        }
    }

    // ============================================================ Pipes
    // A pipe = a flat dungeon wall column (sewer WALL tiles 16/17/18).
    // No isometric cap tile exists, so the gap lip is a drawn brick rim
    // (dark border + accent line) so the opening reads clearly.
    drawPipe(pipe, assets) {
        const { ctx } = this;
        const sheet = assets.tilesX;          // tiles0_x.png (flat sewer walls)
        const pw = pipe.width;
        const bottomY = pipe.topHeight + pipe.gap;

        // ---- Top column: ceiling down to the gap opening ----
        this._drawWallColumn(sheet, pipe.x, 0, pw, pipe.topHeight, pipe.seed);
        // ---- Bottom column: gap opening down to the ground ----
        this._drawWallColumn(sheet, pipe.x, bottomY, pw, pipe.groundY - bottomY, pipe.seed);

        // ---- Drawn lips at the gap edges (top pipe bottom, bottom pipe top) ----
        this._drawLip(pipe.x, pipe.topHeight - 4, pw, 4);
        this._drawLip(pipe.x, bottomY, pw, 4);
    }

    // A slightly wider, darker rim with an accent line -- the flappy "cap".
    _drawLip(x, y, w, h) {
        const { ctx } = this;
        ctx.fillStyle = '#0f1020';
        ctx.fillRect(x - SCALE, y, w + SCALE * 2, h);
        ctx.fillStyle = '#e94560';
        ctx.fillRect(x - SCALE, y + h - SCALE, w + SCALE * 2, SCALE);
        ctx.fillStyle = 'rgba(255,255,255,0.18)';
        ctx.fillRect(x - SCALE, y, w + SCALE * 2, SCALE);
    }

    _drawWallColumn(sheet, x, y, w, h, seed) {
        if (h <= 0 || w <= 0) return;
        const { ctx } = this;
        const colsN = Math.ceil(w / TILE);
        const rowsN = Math.ceil(h / TILE);
        // Clip to prevent overdraw beyond the column's logical bounds
        ctx.save();
        ctx.beginPath();
        ctx.rect(x, y, w, h);
        ctx.clip();
        for (let r = 0; r < rowsN; r++) {
            for (let c = 0; c < colsN; c++) {
                const idx = variant(PIPE.BODY, r * 3 + c + (seed | 0));
                drawTile(ctx, sheet, idx, x + c * TILE, y + r * TILE, TILE);
            }
        }
        ctx.restore();
        // depth shading on the logical bounds
        ctx.fillStyle = 'rgba(0,0,0,0.32)';
        ctx.fillRect(x, y, 3, h);
        ctx.fillRect(x + w - 3, y, 3, h);
        ctx.fillStyle = 'rgba(255,255,255,0.08)';
        ctx.fillRect(x + 3, y, 2, h);
    }

    // ============================================================ Ground
    // Stone floor band + a high-grass lip above it, with animated sewer water
    // just under the surface for flavor.
    drawGround(assets, scroll, groundY) {
        const { ctx, W, H } = this;
        const sheet = assets.tilesX;          // tiles0_x.png
        const water = assets.water;           // water0.png
        const off = -((scroll % TILE));

        // Animated water strip just above the floor (4-frame cycle)
        const wFrame = Math.floor(this._t / 220) % 4;
        const wr = tileRect(wFrame, TS, { width: 32 });
        for (let x = off - TILE; x < W + TILE; x += TILE) {
            ctx.drawImage(water, wr.x, wr.y, TS, TS, x, groundY - TILE, TILE, TILE);
        }

        // Stone floor band
        for (let x = off - TILE; x < W + TILE; x += TILE) {
            const col = Math.round((x - off) / TILE);
            drawTile(ctx, sheet, variant(SEWER.FLOOR, col), x, groundY, TILE);
            drawTile(ctx, sheet, variant(SEWER.FLOOR, col + 1), x, groundY + TILE, TILE);
        }

        // High-grass lip along the top of the floor
        for (let x = off - TILE; x < W + TILE; x += TILE) {
            const col = Math.round((x - off) / TILE);
            drawTile(ctx, sheet, variant(SEWER.HIGH_GRASS, col), x, groundY - 4, TILE, TILE);
        }

        // Sewage pool below the floor band
        ctx.fillStyle = '#1a1226';
        ctx.fillRect(0, groundY + 2 * TILE, W, H - (groundY + 2 * TILE));
    }

    // ============================================================ Rat
    drawRat(rat, rotation) {
        const { ctx } = this;
        const sheet = rat.sheet;
        const src = sheet.sourceRect(rat.frame);
        const dw = rat.drawW;
        const dh = rat.drawH;

        ctx.save();
        ctx.translate(rat.x + dw / 2, rat.y + dh / 2);
        ctx.rotate(rotation);
        // Rat sprite faces right by default -- matches travel direction.
        ctx.drawImage(
            sheet.texture,
            src.x, src.y, src.w, src.h,
            -dw / 2, -dh / 2, dw, dh
        );
        ctx.restore();
    }

    // ============================================================ HUD
    drawScore(score) {
        const { ctx, W } = this;
        ctx.save();
        ctx.font = 'bold 40px "Segoe UI", sans-serif';
        ctx.textAlign = 'center';
        ctx.textBaseline = 'top';
        ctx.lineWidth = 4;
        ctx.strokeStyle = '#0f3460';
        ctx.fillStyle = '#fff';
        const txt = String(score);
        ctx.strokeText(txt, W / 2, 16);
        ctx.fillText(txt, W / 2, 16);
        ctx.restore();
    }

    // ============================================================ FX
    drawFlash(alpha) {
        if (alpha <= 0) return;
        this.ctx.fillStyle = `rgba(255,255,255,${alpha})`;
        this.ctx.fillRect(0, 0, this.W, this.H);
    }

    clear() {
        this.ctx.clearRect(0, 0, this.W, this.H);
    }
}
