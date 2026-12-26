// assets.js - Loads Remixed Dungeon sprite JSONs + textures (same scheme as mob-viewer)

export async function loadJson(path) {
    const res = await fetch(path);
    if (!res.ok) throw new Error(`Failed to load ${path}: ${res.status}`);
    return res.json();
}

export function loadImage(path) {
    return new Promise((resolve, reject) => {
        const img = new Image();
        img.onload = () => resolve(img);
        img.onerror = () => reject(new Error(`Failed to load image ${path}`));
        img.src = path;
    });
}

/**
 * Load a mob sprite definition + its texture.
 * Returns { data, width, height, texture } mirroring mob-viewer's structure.
 */
export async function loadSprite(mobName) {
    const data = await loadJson(`assets/spritesDesc/${mobName}.json`);
    const texture = await loadImage(`assets/${data.texture}`);
    return {
        name: mobName,
        data,
        width: data.width,
        height: data.height,
        texture,
    };
}

/**
 * Load a plain texture by path (used for tiles / decoration).
 */
export async function loadTexture(textureName) {
    return loadImage(`assets/${textureName}`);
}
