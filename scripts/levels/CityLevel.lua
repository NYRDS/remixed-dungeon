--
-- CityLevel kind script (bd 0p9e slice 3): the per-level surface of the old
-- CityLevel.java. Room layout (TUNNEL->PASSAGE conversion) stays java via
-- the desc flag; decorate, the imp quest, tile texts and smoke visuals live
-- here.
--
local RPD = require "scripts/lib/commonClasses"

local desc = {
    tiles            = "tiles3.png",
    tiles_xyz        = "tilesets/tiles_metropolis_xyz.png",
    water            = "water3.png",
    colors           = { top = 0x4b6636, bottom = 0xf2f2f2 },
    objectsKind      = 3,
    passageTunnels   = true,
    waterAmount      = 0.45,
    waterFeelAmount  = 0.65,
    waterPasses      = 4,
    grassAmount      = 0.40,
    grassFeelAmount  = 0.60,
    grassPasses      = 3,
    visuals          = { WALL_DECO = "Smoke" },
}

local Terrain = RPD.Terrain

local module = {}

function module.desc()
    return desc
end

-- was CityLevel.decorate
function module.onDecorate(level)
    RPD.LevelTools:northWallDecorate(level, 8, 6)

    level:placeEntranceSign()
    level:placeBarrels(RPD.Random:Int(10))
end

-- was CityLevel.createItems: imp quest state and roll live in
-- scripts/lib/quest.lua; the mechanical placement on a heap-free cell
function module.onCreateItems(level)
    if RPD.QuestBridge:trySpawn("imp", 20) then
        local imp = RPD.MobFactory:mobByName("Imp")
        repeat
            imp:setPos(level:randomRespawnCell())
        until imp:getPos() ~= -1 and level:getHeap(imp:getPos()) == nil
        level:spawnMob(imp)
    end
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
