--
-- SewerBossLevel kind script (bd 0p9e slice 2): the Goo arena's per-level
-- surface of the old SewerBossLevel.java. The bespoke room layout generation
-- (entrance/exit selection, rat king room) stays in SewerBossLevel.java;
-- textures, patch params, the boss-exit wall decoration, tile texts, water
-- sinks and the arena press live here.
--
-- "arenaExitRoom": first hero step into the exit room spawns the boss
-- (Bestiary pick by depth) and seals the doors - BossLevel machinery.
--
local RPD = require "scripts/lib/commonClasses"

local desc = {
    tiles            = "tiles0.png",
    tiles_x          = "tiles0_x.png",
    tiles_xyz        = "tilesets/tiles_sewers_xyz.png",
    water            = "water0.png",
    colors           = { top = 0x48763c, bottom = 0x59994a },
    arenaExitRoom    = true,
    waterAmount      = 0.50,
    waterPasses      = 5,
    grassAmount      = 0.40,
    grassPasses      = 4,
    visuals          = { WALL_DECO = "WaterSink" },
}

local Terrain = RPD.Terrain

local module = {}

function module.desc()
    return desc
end

-- was SewerBossLevel.decorate: carve the shallow water strip in front of the
-- boss exit, moss up its wall, place the entrance sign
function module.onDecorate(level)
    local exitRoom = level:getRoomExit()
    local width = level:getWidth()

    local start = exitRoom.top * width + exitRoom.left + 1
    local fin = start + exitRoom:width() - 1
    for i = start, fin - 1 do
        if level:getTile(i) == Terrain.WALL then
            level:set(i, Terrain.WALL_DECO)
            level:set(i + width, Terrain.WATER)
        else
            level:set(i + width, Terrain.EMPTY)
        end
    end

    level:placeEntranceSign()
end

function module.tileName(tile)
    if tile == Terrain.WATER then
        return RPD.StringsManager:getVar("Sewer_TileWater")
    end
    return nil
end

function module.tileDesc(tile)
    if tile == Terrain.EMPTY_DECO then
        return RPD.StringsManager:getVar("Sewer_TileDescDeco")
    end
    return nil
end

return module
