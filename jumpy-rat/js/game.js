// game.js - Jumpy Rat game state, physics, and update loop

import { SpriteSheet } from './spritesheet.js';

// ---- Tunables (all values in canvas pixels / frame@60fps where applicable) ----
const TILE = 32;             // on-canvas tile size (16px source * 2 scale)
const CONFIG = {
    gravity: 0.30,
    flapVelocity: -5.4,        // upward impulse on flap
    maxFallSpeed: 7.0,
    ratSpeed: 1.8,             // world scroll speed (px/frame)
    pipeWidth: TILE * 2,       // 64px (2 tiles wide)
    pipeGap: 104,              // gap between pipe walls (~3.25 tiles)
    pipeSpacing: 160,          // horizontal distance between pipes
    groundHeight: TILE * 2,    // two tile rows of floor
    ratDrawW: 30,
    ratDrawH: 28,
    ratStartX: 70,
    // Rat animation frames (from Rat.json: idle [0,0,0,1], run [6,7,8,9,10])
    flapFrames: [1, 0],        // quick wingbeat-ish flicker between two idle frames
    idleFrame: 0,
    dieFrame: 11,
};

export class Game {
    constructor(canvas, renderer, assets) {
        this.canvas = canvas;
        this.renderer = renderer;
        this.assets = assets;

        this.W = canvas.width;
        this.H = canvas.height;
        this.groundY = this.H - CONFIG.groundHeight;

        // Rat sprite sheet
        this.ratSheet = new SpriteSheet(assets.rat);

        // High-level state machine
        this.state = 'ready';   // 'ready' | 'playing' | 'dead'
        this.score = 0;
        this.best = Number(localStorage.getItem('jumpyRatBest') || 0);

        this.pipes = [];
        this.particles = [];
        this.scroll = 0;
        this.flashAlpha = 0;
        this.onStateChange = null;   // callback(state)

        this._resetRat();
    }

    _resetRat() {
        this.rat = {
            sheet: this.ratSheet,
            x: CONFIG.ratStartX,
            y: (this.groundY) / 2 - CONFIG.ratDrawH / 2,
            vy: 0,
            drawW: CONFIG.ratDrawW,
            drawH: CONFIG.ratDrawH,
            frame: CONFIG.idleFrame,
            animTime: 0,
            rotation: 0,
        };
    }

    // ---- Public API ----
    flap() {
        if (this.state === 'ready') {
            this._start();
        }
        if (this.state === 'playing') {
            this.rat.vy = CONFIG.flapVelocity;
            this._spawnFlapParticles();
        } else if (this.state === 'dead' && this._deadReadyToRestart) {
            this.restart();
        }
    }

    restart() {
        this.state = 'ready';
        this.score = 0;
        this.pipes = [];
        this.particles = [];
        this.scroll = 0;
        this.flashAlpha = 0;
        this._deadReadyToRestart = false;
        this._resetRat();
        this._notify();
    }

    _start() {
        this.state = 'playing';
        this.rat.vy = CONFIG.flapVelocity;
        this._notify();
    }

    _die() {
        if (this.state !== 'playing') return;
        this.state = 'dead';
        this.flashAlpha = 0.9;
        this.rat.vy = -2.5;            // little death hop
        this.rat.frame = CONFIG.dieFrame;
        if (this.score > this.best) {
            this.best = this.score;
            localStorage.setItem('jumpyRatBest', String(this.best));
        }
        // brief lockout so the death-tap doesn't instantly restart
        this._deadReadyToRestart = false;
        setTimeout(() => { this._deadReadyToRestart = true; }, 600);
        this._notify();
    }

    _notify() {
        if (this.onStateChange) this.onStateChange(this.state, this.score, this.best);
    }

    // ---- Pipe management ----
    _spawnPipe(x) {
        const minTop = TILE * 2;                            // enough room above gap
        const maxTop = this.groundY - CONFIG.pipeGap - TILE * 2;
        const topHeight = minTop + Math.random() * (maxTop - minTop);
        this.pipes.push({
            x,
            topHeight,
            gap: CONFIG.pipeGap,
            width: CONFIG.pipeWidth,
            groundY: this.groundY,
            scored: false,
            seed: Math.floor(Math.random() * 1000),
        });
    }

    _ensurePipes() {
        // Keep at least one pipe near the right edge pending
        const lastX = this.pipes.length ? this.pipes[this.pipes.length - 1].x : -Infinity;
        if (lastX < this.W + CONFIG.pipeSpacing) {
            this._spawnPipe(Math.max(this.W, lastX + CONFIG.pipeSpacing));
        }
    }

    // ---- Collision ----
    _ratHitsPipe(p) {
        const r = this.rat;
        // Slightly forgiving hitbox (inner padding)
        const pad = 4;
        const rx = r.x + pad;
        const ry = r.y + pad;
        const rw = r.drawW - pad * 2;
        const rh = r.drawH - pad * 2;
        // Within horizontal span of pipe?
        if (rx + rw <= p.x || rx >= p.x + p.width) return false;
        // Hits top column or bottom column?
        if (ry < p.topHeight) return true;
        const bottomTop = p.topHeight + p.gap;
        if (ry + rh > bottomTop) return true;
        return false;
    }

    // ---- Particles (feathers / dust) ----
    _spawnFlapParticles() {
        const r = this.rat;
        for (let i = 0; i < 4; i++) {
            this.particles.push({
                x: r.x + 4,
                y: r.y + r.drawH - 4,
                vx: -1 - Math.random() * 1.5,
                vy: -0.5 + Math.random() * 1.5,
                life: 24 + Math.random() * 12,
                color: Math.random() < 0.5 ? '#9b9b9b' : '#cfcfcf',
            });
        }
    }

    _spawnDeathParticles() {
        const r = this.rat;
        for (let i = 0; i < 14; i++) {
            const a = Math.random() * Math.PI * 2;
            const sp = 1 + Math.random() * 3;
            this.particles.push({
                x: r.x + r.drawW / 2,
                y: r.y + r.drawH / 2,
                vx: Math.cos(a) * sp,
                vy: Math.sin(a) * sp - 1,
                life: 30 + Math.random() * 20,
                color: Math.random() < 0.5 ? '#e94560' : '#ffce54',
            });
        }
    }

    // ---- Main update ----
    update() {
        if (this.flashAlpha > 0) this.flashAlpha = Math.max(0, this.flashAlpha - 0.06);

        // Always update particles + a little background drift in 'ready'
        this._updateParticles();

        if (this.state === 'ready') {
            // Gentle hover
            this.scroll += CONFIG.ratSpeed * 0.4;
            this._animateRat(0.06);
            this.rat.y = (this.groundY) / 2 - CONFIG.ratDrawH / 2
                + Math.sin(performance.now() / 300) * 4;
            return;
        }

        if (this.state === 'playing') {
            // Physics
            this.rat.vy = Math.min(this.rat.vy + CONFIG.gravity, CONFIG.maxFallSpeed);
            this.rat.y += this.rat.vy;

            // Rotation based on velocity
            const t = Math.max(-1, Math.min(1, this.rat.vy / CONFIG.maxFallSpeed));
            this.rat.rotation = t * 0.9;             // ~ -0.9 up .. +0.9 down
            this._animateRat(this.rat.vy < 0 ? 0.18 : 0.06);

            // World scroll
            this.scroll += CONFIG.ratSpeed;

            // Move pipes
            for (const p of this.pipes) p.x -= CONFIG.ratSpeed;
            this.pipes = this.pipes.filter(p => p.x + p.width > -8);

            // Score
            for (const p of this.pipes) {
                if (!p.scored && p.x + p.width < this.rat.x) {
                    p.scored = true;
                    this.score++;
                }
            }

            this._ensurePipes();

            // Collisions
            if (this.rat.y + this.rat.drawH >= this.groundY) {
                this.rat.y = this.groundY - this.rat.drawH;
                this._die();
            } else if (this.rat.y < 0) {
                this.rat.y = 0;
                this.rat.vy = 0;
            }
            for (const p of this.pipes) {
                if (this._ratHitsPipe(p)) {
                    this._spawnDeathParticles();
                    this._die();
                    break;
                }
            }
            return;
        }

        if (this.state === 'dead') {
            // Rat falls to the ground
            this.rat.vy = Math.min(this.rat.vy + CONFIG.gravity, CONFIG.maxFallSpeed);
            this.rat.y += this.rat.vy;
            this.rat.rotation = Math.min(this.rat.rotation + 0.05, 1.4);
            if (this.rat.y + this.rat.drawH >= this.groundY) {
                this.rat.y = this.groundY - this.rat.drawH;
                this.rat.vy = 0;
            }
        }
    }

    _animateRat(speed) {
        this.rat.animTime += speed;
        const frames = CONFIG.flapFrames;
        const i = Math.floor(this.rat.animTime) % frames.length;
        this.rat.frame = frames[i];
    }

    _updateParticles() {
        for (const p of this.particles) {
            p.x += p.vx;
            p.y += p.vy;
            p.vy += 0.12;
            p.life -= 1;
        }
        this.particles = this.particles.filter(p => p.life > 0);
    }

    // ---- Render (delegates to renderer) ----
    render() {
        const r = this.renderer;
        r.clear();
        r.drawBackground(this.assets, this.scroll, this.groundY);

        for (const p of this.pipes) r.drawPipe(p, this.assets);

        r.drawGround(this.assets, this.scroll, this.groundY);
        r.drawScore(this.state === 'ready' ? this.best : this.score);

        // Particles
        const ctx = r.ctx;
        for (const p of this.particles) {
            ctx.globalAlpha = Math.max(0, Math.min(1, p.life / 30));
            ctx.fillStyle = p.color;
            ctx.fillRect(p.x, p.y, 3, 3);
        }
        ctx.globalAlpha = 1;

        r.drawRat(this.rat, this.rat.rotation);
        r.drawFlash(this.flashAlpha);
    }
}
