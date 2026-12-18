--
-- CavesBossLevel kind script (bd 0p9e slice 3): textures (caves set with the
-- _x base variant), colors, tile texts and vein visuals for the DM-300
-- arena. The randomized-rectangle build, the SIGN deco and the camera-shake
-- arena press stay in CavesBossLevel.java.
--
local RPD = require "scripts/lib/commonClasses"
local tiles = require "scripts/levels/lib/tiles"

local desc = {
    tiles            = "tiles2.png",
    tiles_x          = "tiles2_x.png",
    tiles_xyz        = "tilesets/tiles_caves_xyz.png",
    water            = "water2.png",
    colors           = { top = 0x534f3e, bottom = 0xb9d661 },
    objectsKind      = 2,
    viewDistance     = 6,
    waterAmount      = 0.45,
    waterFeelAmount  = 0.45,
    waterPasses      = 6,
    grassAmount      = 0.30,
    grassFeelAmount  = 0.30,
    grassPasses      = 4,
    visuals          = { WALL_DECO = "Vein" },
}

local Terrain = RPD.Terrain

local module = {}

function module.desc()
    return desc
end

module.tileName = tiles.lookup {
    [Terrain.GRASS]      = "Caves_TileGrass",
    [Terrain.HIGH_GRASS] = "Caves_TileHighGrass",
    [Terrain.WATER]      = "Caves_TileWater",
}

module.tileDesc = tiles.lookup {
    [Terrain.ENTRANCE]   = "Caves_TileDescEntrance",
    [Terrain.EXIT]       = "Caves_TileDescExit",
    [Terrain.HIGH_GRASS] = "Caves_TileDescHighGrass",
    [Terrain.WALL_DECO]  = "Caves_TileDescDeco",
}

return module
