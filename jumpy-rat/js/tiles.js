// tiles.js - Named tile indices into the Remixed Dungeon sewer sheets.
//
// Sources of truth:
//   - tilemapDesc/tiles_x_default.json  (terrain -> tile index for tiles0_x.png)
//   - XyzDungeonTilemap.java            (hardcoded indices for tiles_sewers_xyz.png)
//   - Terrain.java / DungeonTilemap.java (SIZE = 16)
//
// tiles0_x.png        : 256x256, 16x16 tiles, row-major (cols=16)
// tiles_sewers_xyz.png: 256x256, 16x16 tiles, row-major (cols=16)
// water0.png          : 32x32,  16x16 tiles (4 animation frames)

// ---- tiles0_x.png (sewer, variative) ----
export const SEWER = {
    // floor variants (EMPTY/GRASS base) - tile seamlessly
    FLOOR:   [0, 1, 2],
    // wall face variants (WALL base) - flat stone wall, tiles seamlessly
    WALL:    [16, 17, 18],
    // wall decorations (WALL_DECO) - wall face with torch/runes
    WALL_DECO: [160, 161, 162],
    // grass overlay (low)
    GRASS:   [48, 49, 50],
    // high grass (taller tufts) - good ground foliage
    HIGH_GRASS: [54, 55, 56],
    // embers / scorched floor
    EMBERS:  [96, 97, 98],
    // doors
    DOOR_CLOSED: 80,
    DOOR_OPEN:   81,
    DOOR_LOCKED: 82,
    ENTRANCE: 85,    // stairs down
    EXIT:      86,   // stairs up
    // obstacles (deco overlays)
    BARRICADE: [115, 116, 117],
    BOOKSHELF: [112, 113, 114],
    STATUE:    129,
    WELL:      [67, 68, 69],
    ALCHEMY:   [70, 71, 72],
};

// ---- Pipe (flat walls, no isometric) ----
// Body = WALL face tiles (16/17/18); the gap lip is drawn as a rim.
export const PIPE = {
    BODY: [16, 17, 18],
};

// ---- tiles_sewers_xyz.png (isometric sewer walls) ----
// NOT USED - we stick to flat walls for cleaner pipe columns.
export const XYZ = {
    WALL_BODY: [0, 16],     // vertical wall face (stacks seamlessly)
    WALL_CAP:  [32, 33, 34],// wall top "S" connector -> cap/lip
    FLOOR:     [48, 49, 50],
};

/** Pick a deterministic variant from an index array (cell-based variation). */
export function variant(arr, cell) {
    return arr[cell % arr.length];
}
