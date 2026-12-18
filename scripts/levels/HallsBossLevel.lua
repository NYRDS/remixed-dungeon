--
-- HallsBossLevel kind script (bd 0p9e slice 3): the Yog-Dzewa arena's
-- textures (Guts set despite the Halls kind - quirk preserved), tile texts,
-- light floor deco and fire-stream visuals. The column layout build and the
-- doMagic/YogsEye arena press stay in HallsBossLevel.java.
--
local RPD = require "scripts/lib/commonClasses"

local desc = {
    tiles            = "tiles_guts_x.png",
    tiles_xyz        = "tilesets/tiles_guts_xyz.png",
    water            = "water_guts.png",
    colors           = { top = 0x801500, bottom = 0xa68521 },
    objectsKind      = 5,
    viewDistance     = 3,
    waterAmount      = 0.45,
    waterFeelAmount  = 0.45,
    waterPasses      = 5,
    grassAmount      = 0.30,
    grassFeelAmount  = 0.30,
    grassPasses      = 4,
    visuals          = { WATER = "Stream" },
}

local Terrain = RPD.Terrain

local module = {}

function module.desc()
    return desc
end

-- was HallsBossLevel.decorate
function module.onDecorate(level)
    local length = level:getLength()
    for i = 0, length - 1 do
        if level:getTile(i) == Terrain.EMPTY and RPD.Random:Int(10) == 0 then
            level:set(i, Terrain.EMPTY_DECO)
        end
    end
end

function module.tileName(tile)
    if tile == Terrain.WATER then
        return RPD.StringsManager:getVar("Halls_TileWater")
    elseif tile == Terrain.GRASS then
        return RPD.StringsManager:getVar("Halls_TileGrass")
    elseif tile == Terrain.HIGH_GRASS then
        return RPD.StringsManager:getVar("Halls_TileHighGrass")
    elseif tile == Terrain.STATUE or tile == Terrain.STATUE_SP then
        return RPD.StringsManager:getVar("Halls_TileStatue")
    end
    return nil
end

function module.tileDesc(tile)
    if tile == Terrain.WATER then
        return RPD.StringsManager:getVar("Halls_TileDescWater")
    elseif tile == Terrain.STATUE or tile == Terrain.STATUE_SP then
        return RPD.StringsManager:getVar("Halls_TileDescStatue")
    end
    return nil
end

return module
