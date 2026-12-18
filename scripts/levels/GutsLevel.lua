--
-- GutsLevel kind script (bd 0p9e slice 3): the per-level surface of the old
-- GutsLevel.java. Note the texture quirk preserved: the java class returned
-- TILES_GUTS ("tiles_guts_x.png") from tilesTexEx and inherited the sewer
-- tiles as the non-isometric base - the desc mirrors that exactly.
--
local RPD = require "scripts/lib/commonClasses"
local tiles = require "scripts/levels/lib/tiles"

local desc = {
    tiles            = "tiles0.png",
    tiles_x          = "tiles_guts_x.png",
    tiles_xyz        = "tilesets/tiles_guts_xyz.png",
    water            = "water_guts.png",
    colors           = { top = 0x534f3e, bottom = 0xb9d661 },
    objectsKind      = 5,
    viewDistance     = 6,
    nMobsBase        = 12,
    waterAmount      = 0.45,
    waterFeelAmount  = 0.60,
    waterPasses      = 6,
    grassAmount      = 0.35,
    grassFeelAmount  = 0.55,
    grassPasses      = 3,
    visuals          = { WALL_DECO = "BloodSink" },
}

local Terrain = RPD.Terrain

local module = {}

function module.desc()
    return desc
end

-- was GutsLevel.decorate
function module.onDecorate(level)
    local width = level:getWidth()
    local length = level:getLength()

    for i = 0, width - 1 do
        if level:getTile(i) == Terrain.WALL
                and level:getTile(i + width) == Terrain.WATER
                and RPD.Random:Int(4) == 0 then
            level:set(i, Terrain.WALL_DECO)
        end
    end

    for i = width, length - width - 1 do
        if level:getTile(i) == Terrain.WALL
                and level:getTile(i - width) == Terrain.WALL
                and level:getTile(i + width) == Terrain.WATER
                and RPD.Random:Int(2) == 0 then
            level:set(i, Terrain.WALL_DECO)
        end
    end

    for i = width + 1, length - width - 2 do
        if level:getTile(i) == Terrain.EMPTY then
            local count =
                    (level:getTile(i + 1) == Terrain.WALL and 1 or 0) +
                    (level:getTile(i - 1) == Terrain.WALL and 1 or 0) +
                    (level:getTile(i + width) == Terrain.WALL and 1 or 0) +
                    (level:getTile(i - width) == Terrain.WALL and 1 or 0)

            if RPD.Random:Int(16) < count * count then
                level:set(i, Terrain.EMPTY_DECO)
            end
        end
    end

    level:placeEntranceSign()
end

module.tileName = tiles.lookup {
    [Terrain.GRASS]      = "Guts_TileGrass",
    [Terrain.HIGH_GRASS] = "Guts_TileHighGrass",
    [Terrain.WATER]      = "Guts_TileWater",
}

module.tileDesc = tiles.lookup {
    [Terrain.ENTRANCE]   = "Guts_TileDescEntrance",
    [Terrain.EXIT]       = "Guts_TileDescExit",
    [Terrain.HIGH_GRASS] = "Guts_TileDescHighGrass",
    [Terrain.WALL_DECO]  = "Guts_TileDescDeco",
    [Terrain.BOOKSHELF]  = "Guts_TileDescBookshelf",
}

return module
