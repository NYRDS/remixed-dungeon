--
-- GutsLevel kind script (bd 0p9e slice 3): the per-level surface of the old
-- GutsLevel.java. Note the texture quirk preserved: the java class returned
-- TILES_GUTS ("tiles_guts_x.png") from tilesTexEx and inherited the sewer
-- tiles as the non-isometric base - the desc mirrors that exactly.
--
local RPD = require "scripts/lib/commonClasses"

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

function module.tileName(tile)
    if tile == Terrain.GRASS then
        return RPD.StringsManager:getVar("Guts_TileGrass")
    elseif tile == Terrain.HIGH_GRASS then
        return RPD.StringsManager:getVar("Guts_TileHighGrass")
    elseif tile == Terrain.WATER then
        return RPD.StringsManager:getVar("Guts_TileWater")
    end
    return nil
end

function module.tileDesc(tile)
    if tile == Terrain.ENTRANCE then
        return RPD.StringsManager:getVar("Guts_TileDescEntrance")
    elseif tile == Terrain.EXIT then
        return RPD.StringsManager:getVar("Guts_TileDescExit")
    elseif tile == Terrain.HIGH_GRASS then
        return RPD.StringsManager:getVar("Guts_TileDescHighGrass")
    elseif tile == Terrain.WALL_DECO then
        return RPD.StringsManager:getVar("Guts_TileDescDeco")
    elseif tile == Terrain.BOOKSHELF then
        return RPD.StringsManager:getVar("Guts_TileDescBookshelf")
    end
    return nil
end

return module
