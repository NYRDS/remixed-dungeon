--
-- IceCavesBossLevel kind script (bd 0p9e slice 3): textures, colors, tile
-- texts (portal gate naming) and ice-vein visuals for the Ice Guardian
-- arena. The hall build and the two-guardian arena press stay in
-- IceCavesBossLevel.java (pedestal() stays public for IceGuardian.lua).
--
local RPD = require "scripts/lib/commonClasses"
local tiles = require "scripts/levels/lib/tiles"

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

module.tileName = tiles.lookup {
    [Terrain.GRASS]        = "IceCaves_TileGrass",
    [Terrain.HIGH_GRASS]   = "IceCaves_TileHighGrass",
    [Terrain.WATER]        = "Caves_TileWater",
    [Terrain.STATUE]       = "IceCaves_TileStatue",
    [Terrain.STATUE_SP]    = "IceCaves_TileStatue",
    [Terrain.UNLOCKED_EXIT] = "PortalGate_Name",
    [Terrain.LOCKED_EXIT]   = "PortalGate_Name",
}

module.tileDesc = tiles.lookup {
    [Terrain.ENTRANCE]   = "Caves_TileDescEntrance",
    [Terrain.EXIT]       = "Caves_TileDescExit",
    [Terrain.HIGH_GRASS] = "IceCaves_TileDescHighGrass",
    [Terrain.WALL_DECO]  = "IceCaves_TileDescDeco",
    [Terrain.BOOKSHELF]  = "Caves_TileDescBookshelf",
    [Terrain.STATUE]     = "IceCaves_TileDescStatue",
    [Terrain.STATUE_SP]  = "IceCaves_TileDescStatue",
    [Terrain.UNLOCKED_EXIT] = function()
        return RPD.JavaUtils:format(RPD.StringsManager:getVar("PortalExit_Desc"),
                RPD.StringsManager:getVar("PortalExit_Desc_IceCaves"))
    end,
}

return module
