--
-- NecroBossLevel kind script (bd 0p9e slice 3): textures, colors, tile
-- texts (portal gate naming) and smoke visuals for the necropolis arena.
-- The water-hall/statue-chamber build and the entrance-room arena press
-- stay in NecroBossLevel.java.
--
local RPD = require "scripts/lib/commonClasses"
local tiles = require "scripts/levels/lib/tiles"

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

module.tileName = tiles.lookup {
    [Terrain.WATER]         = "Prison_TileWater",
    [Terrain.HIGH_GRASS]    = "City_TileHighGrass",
    [Terrain.UNLOCKED_EXIT] = "PortalGate_Name",
    [Terrain.LOCKED_EXIT]   = "PortalGate_Name",
}

module.tileDesc = tiles.lookup {
    [Terrain.BOOKSHELF] = "Halls_TileDescBookshelf",
    [Terrain.UNLOCKED_EXIT] = function()
        return RPD.JavaUtils:format(RPD.StringsManager:getVar("PortalExit_Desc"),
                RPD.StringsManager:getVar("PortalExit_Desc_Necropolis"))
    end,
}

return module
