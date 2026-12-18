--
-- PrisonBossLevel kind script (bd 0p9e slice 3): textures, colors, tile
-- texts and torch visuals for the Tengu arena. The bespoke room layout
-- (entrance/exit selection, anteroom, arena door wiring, key chest) stays in
-- PrisonBossLevel.java.
--
local RPD = require "scripts/lib/commonClasses"
local tiles = require "scripts/levels/lib/tiles"

local desc = {
    tiles            = "tiles1_boss.png",
    tiles_xyz        = "tilesets/tiles_prison_xyz.png",
    water            = "water1.png",
    colors           = { top = 0x6a723d, bottom = 0x88924c },
    objectsKind      = 1,
    arenaExitRoom    = true,
    waterAmount      = 0.45,
    waterFeelAmount  = 0.45,
    waterPasses      = 5,
    grassAmount      = 0.30,
    grassFeelAmount  = 0.30,
    grassPasses      = 4,
    visuals          = { WALL_DECO = "Torch" },
}

local Terrain = RPD.Terrain

local module = {}

function module.desc()
    return desc
end

module.tileName = tiles.lookup {
    [Terrain.WATER] = "Prison_TileWater",
}

module.tileDesc = tiles.lookup {
    [Terrain.EMPTY_DECO] = "Prison_TileDescDeco",
}

return module
