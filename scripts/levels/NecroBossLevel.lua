--
-- NecroBossLevel kind script (bd 0p9e slice 3): textures, colors, tile
-- texts (portal gate naming) and smoke visuals for the necropolis arena.
-- The water-hall/statue-chamber build and the entrance-room arena press
-- stay in NecroBossLevel.java.
--
local RPD = require "scripts/lib/commonClasses"

local desc = {
    tiles            = "tiles_necropolis.png",
    tiles_xyz        = "tilesets/tiles_necropolis_xyz.png",
    water            = "water_necropolis.png",
    colors           = { top = 0x4b6636, bottom = 0xf2f2f2 },
    objectsKind      = 7,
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
        return RPD.StringsManager:getVar("Prison_TileWater")
    elseif tile == Terrain.HIGH_GRASS then
        return RPD.StringsManager:getVar("City_TileHighGrass")
    elseif tile == Terrain.UNLOCKED_EXIT or tile == Terrain.LOCKED_EXIT then
        return RPD.StringsManager:getVar("PortalGate_Name")
    end
    return nil
end

function module.tileDesc(tile)
    if tile == Terrain.BOOKSHELF then
        return RPD.StringsManager:getVar("Halls_TileDescBookshelf")
    elseif tile == Terrain.UNLOCKED_EXIT then
        return RPD.JavaUtils:format(RPD.StringsManager:getVar("PortalExit_Desc"),
                RPD.StringsManager:getVar("PortalExit_Desc_Necropolis"))
    end
    return nil
end

return module
