--
-- ShadowLordLevel kind script (bd 0p9e slice 3): textures, colors and the
-- tight view distance for the shadow-lord arena. The maze build
-- (LevelTools.makeShadowLordLevel) and the anywhere-arena press stay in
-- ShadowLordLevel.java.
--
local RPD = require "scripts/lib/commonClasses"

local desc = {
    tiles            = "tiles_shadow_lord.png",
    tiles_xyz        = "tilesets/tiles_halls_xyz.png",
    water            = "water4.png",
    colors           = { top = 0x801500, bottom = 0xa68521 },
    objectsKind      = 4,
    viewDistance     = 3,
    waterAmount      = 0.45,
    waterFeelAmount  = 0.45,
    waterPasses      = 5,
    grassAmount      = 0.30,
    grassFeelAmount  = 0.30,
    grassPasses      = 4,
}

local Terrain = RPD.Terrain

local module = {}

function module.desc()
    return desc
end

return module
