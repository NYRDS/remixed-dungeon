--
-- CavesBossLevel kind script (bd 0p9e slice 3): textures (caves set with the
-- _x base variant), colors, tile texts and vein visuals for the DM-300
-- arena. The randomized-rectangle build, the SIGN deco and the camera-shake
-- arena press stay in CavesBossLevel.java.
--
local RPD = require "scripts/lib/commonClasses"

local desc = {
    tiles            = "tiles2.png",
    tiles_x          = "tiles2_x.png",
    tiles_xyz        = "tilesets/tiles_caves_xyz.png",
    water            = "water2.png",
    colors           = { top = 0x534f3e, bottom = 0xb9d661 },
    objectsKind      = 2,
    viewDistance     = 6,
    waterAmount      = 0.45,
    waterFeelAmount  = 0.45,
    waterPasses      = 6,
    grassAmount      = 0.30,
    grassFeelAmount  = 0.30,
    grassPasses      = 4,
    visuals          = { WALL_DECO = "Vein" },
}

local Terrain = RPD.Terrain

local module = {}

function module.desc()
    return desc
end

function module.tileName(tile)
    if tile == Terrain.GRASS then
        return RPD.StringsManager:getVar("Caves_TileGrass")
    elseif tile == Terrain.HIGH_GRASS then
        return RPD.StringsManager:getVar("Caves_TileHighGrass")
    elseif tile == Terrain.WATER then
        return RPD.StringsManager:getVar("Caves_TileWater")
    end
    return nil
end

function module.tileDesc(tile)
    if tile == Terrain.ENTRANCE then
        return RPD.StringsManager:getVar("Caves_TileDescEntrance")
    elseif tile == Terrain.EXIT then
        return RPD.StringsManager:getVar("Caves_TileDescExit")
    elseif tile == Terrain.HIGH_GRASS then
        return RPD.StringsManager:getVar("Caves_TileDescHighGrass")
    elseif tile == Terrain.WALL_DECO then
        return RPD.StringsManager:getVar("Caves_TileDescDeco")
    end
    return nil
end

return module
