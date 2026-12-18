--
-- IceCavesLevel kind script (bd 0p9e slice 3): the per-level surface of the
-- old IceCavesLevel.java. The caves painter body (shared lib), the caged
-- kobold quest, tile texts and ice-vein visuals live here.
--
local RPD = require "scripts/lib/commonClasses"
local caves = require "scripts/levels/lib/cavesDeco"
local tiles = require "scripts/levels/lib/tiles"

local desc = {
    -- the java class overrode tilesTexEx only; the base tiles texture
    -- inherited the sewers set - mirrored here exactly
    tiles            = "tiles0.png",
    tiles_x          = "tiles_ice_caves_x.png",
    tiles_xyz        = "tilesets/tiles_ice_caves_xyz.png",
    water            = "water_ice_caves.png",
    colors           = { top = 0x534f3e, bottom = 0xb9d661 },
    objectsKind      = 8,
    viewDistance     = 6,
    waterAmount      = 0.45,
    waterFeelAmount  = 0.60,
    waterPasses      = 6,
    grassAmount      = 0.35,
    grassFeelAmount  = 0.55,
    grassPasses      = 3,
    visuals          = { WALL_DECO = "IceVein" },
}

local Terrain = RPD.Terrain

local module = {}

function module.desc()
    return desc
end

-- was IceCavesLevel.decorate (same painter core as CavesLevel)
function module.onDecorate(level)
    caves.core(level)

    RPD.LevelTools:northWallDecorate(level, 10, 12)

    caves.chasmSeams(level)
end

-- was IceCavesLevel.createMobs: cagedKobold, d18 gate, placed in the exit
-- room off the EXIT tile; once-per-run state is lua-side
function module.onCreateMobs(level)
    if RPD.Dungeon.depth == 18 and RPD.QuestBridge:trySpawn("cagedKobold", RPD.Dungeon.depth + 1) then
        local kobold = RPD.MobFactory:mobByName("CagedKobold")
        local cell
        repeat
            cell = level:exitRoom(0):random(level)
        until level:getTile(cell) ~= Terrain.EXIT
        kobold:setPos(cell)
        level:spawnMob(kobold)
    end
end

module.tileName = tiles.lookup {
    [Terrain.GRASS]      = "IceCaves_TileGrass",
    [Terrain.HIGH_GRASS] = "IceCaves_TileHighGrass",
    [Terrain.WATER]      = "Caves_TileWater",
    [Terrain.STATUE]     = "IceCaves_TileStatue",
    [Terrain.STATUE_SP]  = "IceCaves_TileStatue",
}

module.tileDesc = tiles.lookup {
    [Terrain.ENTRANCE]   = "Caves_TileDescEntrance",
    [Terrain.EXIT]       = "Caves_TileDescExit",
    [Terrain.HIGH_GRASS] = "IceCaves_TileDescHighGrass",
    [Terrain.WALL_DECO]  = "IceCaves_TileDescDeco",
    [Terrain.BOOKSHELF]  = "Caves_TileDescBookshelf",
    [Terrain.STATUE]     = "IceCaves_TileDescStatue",
    [Terrain.STATUE_SP]  = "IceCaves_TileDescStatue",
}

return module
