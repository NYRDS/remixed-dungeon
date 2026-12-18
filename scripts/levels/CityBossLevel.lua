--
-- CityBossLevel kind script (bd 0p9e slice 3): textures, colors, tile texts
-- and smoke visuals for the Dwarf King's palace. Everything else - throne
-- hall layout, chess board, servants, loot rooms, per-instance derived
-- state - is too intertwined to fold and stays in CityBossLevel.java.
--
local RPD = require "scripts/lib/commonClasses"
local tiles = require "scripts/levels/lib/tiles"

local desc = {
    tiles            = "tiles3.png",
    tiles_xyz        = "tilesets/tiles_metropolis_xyz.png",
    water            = "water3.png",
    colors           = { top = 0x4b6636, bottom = 0xf2f2f2 },
    objectsKind      = 3,
    waterAmount      = 0.45,
    waterFeelAmount  = 0.45,
    waterPasses      = 5,
    grassAmount      = 0.30,
    grassFeelAmount  = 0.30,
    grassPasses      = 4,
    visuals          = { WALL_DECO = "Smoke" },
}

local Terrain = RPD.Terrain

local module = {}

function module.desc()
    return desc
end

module.tileName = tiles.lookup {
    [Terrain.WATER]      = "City_TileWater",
    [Terrain.HIGH_GRASS] = "City_TileHighGrass",
}

module.tileDesc = tiles.lookup {
    [Terrain.ENTRANCE]   = "City_TileDescEntrance",
    [Terrain.EXIT]       = "City_TileDescExit",
    [Terrain.WALL_DECO]  = "City_TileDescDeco",
    [Terrain.EMPTY_DECO] = "City_TileDescDeco",
    [Terrain.EMPTY_SP]   = "City_TileDescEmptySP",
    [Terrain.STATUE]     = "City_TileDescStatue",
    [Terrain.STATUE_SP]  = "City_TileDescStatue",
    [Terrain.BOOKSHELF]  = "City_TileDescBookshelf",
}

return module
