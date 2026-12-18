--
-- CityBossLevel kind script (bd 0p9e slice 3): textures, colors, tile texts
-- and smoke visuals for the Dwarf King's palace. Everything else - throne
-- hall layout, chess board, servants, loot rooms, per-instance derived
-- state - is too intertwined to fold and stays in CityBossLevel.java.
--
local RPD = require "scripts/lib/commonClasses"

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

function module.tileName(tile)
    if tile == Terrain.WATER then
        return RPD.StringsManager:getVar("City_TileWater")
    elseif tile == Terrain.HIGH_GRASS then
        return RPD.StringsManager:getVar("City_TileHighGrass")
    end
    return nil
end

function module.tileDesc(tile)
    if tile == Terrain.ENTRANCE then
        return RPD.StringsManager:getVar("City_TileDescEntrance")
    elseif tile == Terrain.EXIT then
        return RPD.StringsManager:getVar("City_TileDescExit")
    elseif tile == Terrain.WALL_DECO or tile == Terrain.EMPTY_DECO then
        return RPD.StringsManager:getVar("City_TileDescDeco")
    elseif tile == Terrain.EMPTY_SP then
        return RPD.StringsManager:getVar("City_TileDescEmptySP")
    elseif tile == Terrain.STATUE or tile == Terrain.STATUE_SP then
        return RPD.StringsManager:getVar("City_TileDescStatue")
    elseif tile == Terrain.BOOKSHELF then
        return RPD.StringsManager:getVar("City_TileDescBookshelf")
    end
    return nil
end

return module
