// spritesheet.js - Frame indexing for Remixed Dungeon sprite/tile sheets.
//
// All dungeon sheets use the same TextureFilm rule (see TextureFilm.java):
//   cols = texW / tileW ;  x = (idx % cols) * tileW ;  y = (idx / cols) * tileH
// Tiles are 16x16; mob frames use the width/height from their spritesDesc JSON.

export class SpriteSheet {
    constructor(sprite) {
        this.sprite = sprite;            // { data, width, height, texture }
        this.frameW = sprite.width;
        this.frameH = sprite.height;
        this.texture = sprite.texture;
    }

    get frameCount() {
        const perRow = Math.max(1, Math.floor(this.texture.width / this.frameW));
        const rows = Math.max(1, Math.floor(this.texture.height / this.frameH));
        return perRow * rows;
    }

    sourceRect(frameIndex) {
        const perRow = Math.max(1, Math.floor(this.texture.width / this.frameW));
        const idx = Math.max(0, Math.min(frameIndex, this.frameCount - 1));
        return {
            x: (idx % perRow) * this.frameW,
            y: Math.floor(idx / perRow) * this.frameH,
            w: this.frameW,
            h: this.frameH,
        };
    }
}

/**
 * Source rect for a tile of `tileSize` (default 16) in any sheet texture.
 * idx follows the TextureFilm row-major rule.
 */
export function tileRect(idx, tileSize = 16, texture = { width: 256 }) {
    const cols = Math.max(1, Math.floor(texture.width / tileSize));
    return {
        x: (idx % cols) * tileSize,
        y: Math.floor(idx / cols) * tileSize,
        w: tileSize,
        h: tileSize,
    };
}

/**
 * Draw a single 16x16 tile from a sheet, scaled to `dest` size, at (dx,dy).
 */
export function drawTile(ctx, sheet, idx, dx, dy, dest = 16) {
    const r = tileRect(idx, 16, sheet);
    ctx.drawImage(sheet, r.x, r.y, r.w, r.h, dx, dy, dest, dest);
}
