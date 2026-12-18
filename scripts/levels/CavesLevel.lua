--
-- CavesLevel kind script (bd 0p9e slice 3): the per-level surface of the old
-- CavesLevel.java. Room layout (blacksmith room scan) stays java via the
-- desc flag; the caves painter (shared lib), tile texts and vein visuals
-- live here.
--
local RPD = require "scripts/lib/commonClasses"
local caves = require "scripts/levels/lib/cavesDeco"
local tiles = require "scripts/levels/lib/tiles"

local desc = {
    tiles            = "tiles2.png",
    tiles_x          = "tiles2_x.png",
    tiles_xyz        = "tilesets/tiles_caves_xyz.png",
    water            = "water2.png",
    colors           = { top = 0x534f3e, bottom = 0xb9d661 },
    objectsKind      = 2,
    viewDistance     = 6,
    blacksmithRoom   = true,
    waterAmount      = 0.45,
    waterFeelAmount  = 0.60,
    waterPasses      = 6,
    grassAmount      = 0.35,
    grassFeelAmount  = 0.55,
    grassPasses      = 3,
    visuals          = { WALL_DECO = "Vein" },
}

local Terrain = RPD.Terrain

local module = {}

function module.desc()
    return desc
end

-- was CavesLevel.decorate (the painter body now shared with IceCavesLevel)
function module.onDecorate(level)
    caves.core(level)

    RPD.LevelTools:northWallDecorate(level, 10, 8)

    level:placeEntranceSign()

    caves.chasmSeams(level)
end

module.tileName = tiles.lookup {
    [Terrain.GRASS]      = "Caves_TileGrass",
    [Terrain.HIGH_GRASS] = "Caves_TileHighGrass",
    [Terrain.WATER]      = "Caves_TileWater",
}

module.tileDesc = tiles.lookup {
    [Terrain.ENTRANCE]  = "Caves_TileDescEntrance",
    [Terrain.EXIT]      = "Caves_TileDescExit",
    [Terrain.HIGH_GRASS] = "Caves_TileDescHighGrass",
    [Terrain.WALL_DECO] = "Caves_TileDescDeco",
    [Terrain.BOOKSHELF] = "Caves_TileDescBookshelf",
}

return module
