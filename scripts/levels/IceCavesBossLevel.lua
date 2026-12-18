--
-- IceCavesBossLevel kind script (bd 0p9e slice 3): textures, colors, tile
-- texts (portal gate naming) and ice-vein visuals for the Ice Guardian
-- arena. The hall build and the two-guardian arena press stay in
-- IceCavesBossLevel.java (pedestal() stays public for IceGuardian.lua).
--
local RPD = require "scripts/lib/commonClasses"

local desc = {
    tiles            = "tiles0.png",
    tiles_x          = "tiles_ice_caves_x.png",
    tiles_xyz        = "tilesets/tiles_ice_caves_xyz.png",
    water            = "water_ice_caves.png",
    colors           = { top = 0x4b6636, bottom = 0xf2f2f2 },
    objectsKind      = 8,
    waterAmount      = 0.45,
    waterFeelAmount  = 0.45,
    waterPasses      = 5,
    grassAmount      = 0.30,
    grassFeelAmount  = 0.30,
    grassPasses      = 4,
    visuals          = { WALL_DECO = "IceVein" },
}

local Terrain = RPD.Terrain

local module = {}

function module.desc()
    return desc
end

function module.tileName(tile)
    if tile == Terrain.GRASS then
        return RPD.StringsManager:getVar("IceCaves_TileGrass")
    elseif tile == Terrain.HIGH_GRASS then
        return RPD.StringsManager:getVar("IceCaves_TileHighGrass")
    elseif tile == Terrain.WATER then
        return RPD.StringsManager:getVar("Caves_TileWater")
    elseif tile == Terrain.STATUE or tile == Terrain.STATUE_SP then
        return RPD.StringsManager:getVar("IceCaves_TileStatue")
    elseif tile == Terrain.UNLOCKED_EXIT or tile == Terrain.LOCKED_EXIT then
        return RPD.StringsManager:getVar("PortalGate_Name")
    end
    return nil
end

function module.tileDesc(tile)
    if tile == Terrain.ENTRANCE then
        return RPD.StringsManager:getVar("Caves_TileDescEntrance")
    elseif tile == Terrain.EXIT then
        return RPD.StringsManager:getVar("Caves_TileDescExit")
    elseif tile == Terrain.HIGH_GRASS then
        return RPD.StringsManager:getVar("IceCaves_TileDescHighGrass")
    elseif tile == Terrain.WALL_DECO then
        return RPD.StringsManager:getVar("IceCaves_TileDescDeco")
    elseif tile == Terrain.BOOKSHELF then
        return RPD.StringsManager:getVar("Caves_TileDescBookshelf")
    elseif tile == Terrain.STATUE or tile == Terrain.STATUE_SP then
        return RPD.StringsManager:getVar("IceCaves_TileDescStatue")
    elseif tile == Terrain.UNLOCKED_EXIT then
        return RPD.JavaUtils:format(RPD.StringsManager:getVar("PortalExit_Desc"),
                RPD.StringsManager:getVar("PortalExit_Desc_IceCaves"))
    end
    return nil
end

return module
