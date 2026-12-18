--
-- PrisonBossLevel kind script (bd 0p9e slice 3): textures, colors, tile
-- texts and torch visuals for the Tengu arena. The bespoke room layout
-- (entrance/exit selection, anteroom, arena door wiring, key chest) stays in
-- PrisonBossLevel.java.
--
local RPD = require "scripts/lib/commonClasses"

local desc = {
    tiles            = "tiles1_boss.png",
    tiles_xyz        = "tilesets/tiles_prison_xyz.png",
    water            = "water1.png",
    colors           = { top = 0x6a723d, bottom = 0x88924c },
    objectsKind      = 1,
    arenaExitRoom    = true,
    waterAmount      = 0.45,
    waterFeelAmount  = 0.45,
    waterPasses      = 5,
    grassAmount      = 0.30,
    grassFeelAmount  = 0.30,
    grassPasses      = 4,
    visuals          = { WALL_DECO = "Torch" },
}

local Terrain = RPD.Terrain

local module = {}

function module.desc()
    return desc
end

function module.tileName(tile)
    if tile == Terrain.WATER then
        return RPD.StringsManager:getVar("Prison_TileWater")
    end
    return nil
end

function module.tileDesc(tile)
    if tile == Terrain.EMPTY_DECO then
        return RPD.StringsManager:getVar("Prison_TileDescDeco")
    end
    return nil
end

return module
