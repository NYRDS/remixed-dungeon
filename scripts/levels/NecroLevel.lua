--
-- NecroLevel kind script (bd 0p9e slice 3): the per-level surface of the old
-- NecroLevel.java. Room layout (TUNNEL->PASSAGE) stays java via the desc
-- flag; the jar of souls, prison-style decoration, tile texts and candle
-- visuals live here.
--
local RPD = require "scripts/lib/commonClasses"

local desc = {
    tiles            = "tiles_necropolis.png",
    tiles_xyz        = "tilesets/tiles_necropolis_xyz.png",
    water            = "water_necropolis.png",
    colors           = { top = 0x534f3e, bottom = 0xb9d661 },
    objectsKind      = 7,
    viewDistance     = 6,
    passageTunnels   = true,
    waterAmount      = 0.45,
    waterFeelAmount  = 0.65,
    waterPasses      = 4,
    grassAmount      = 0.40,
    grassFeelAmount  = 0.60,
    grassPasses      = 3,
    visuals          = { WALL_DECO = "Candle" },
}

local Terrain = RPD.Terrain

local module = {}

function module.desc()
    return desc
end

-- was NecroLevel.createMobs: the jar of souls lands before the base pass
function module.onCreateMobs(level)
    local pos = level:randomRespawnCell()
    while RPD.Actor:findChar(pos) ~= nil do
        pos = level:randomRespawnCell()
    end
    if level:cellValid(pos) then
        RPD.MobSpawner:spawnJarOfSouls(level, pos)
    end
end

-- was NecroLevel.decorate (prison-style corner moss, gentler north walls)
function module.onDecorate(level)
    local width = level:getWidth()
    local length = level:getLength()

    for i = width + 1, length - width - 2 do
        if level:getTile(i) == Terrain.EMPTY then

            local c = 0.05
            if level:getTile(i + 1) == Terrain.WALL and level:getTile(i + width) == Terrain.WALL then
                c = c + 0.2
            end
            if level:getTile(i - 1) == Terrain.WALL and level:getTile(i + width) == Terrain.WALL then
                c = c + 0.2
            end
            if level:getTile(i + 1) == Terrain.WALL and level:getTile(i - width) == Terrain.WALL then
                c = c + 0.2
            end
            if level:getTile(i - 1) == Terrain.WALL and level:getTile(i - width) == Terrain.WALL then
                c = c + 0.2
            end

            if RPD.Random:Float() < c then
                level:set(i, Terrain.EMPTY_DECO)
            end
        end
    end

    RPD.LevelTools:northWallDecorate(level, 10, 4)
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
    elseif tile == Terrain.BOOKSHELF then
        return RPD.StringsManager:getVar("Halls_TileDescBookshelf")
    end
    return nil
end

return module
