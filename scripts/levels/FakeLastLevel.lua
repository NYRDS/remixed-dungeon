--
-- FakeLastLevel kind script (bd 0p9e slice 3): the fake amulet room of the
-- old FakeLastLevel.java - a fixed 9x9 layout with the locked exit north,
-- fully expressed here via onBuild.
--
local RPD = require "scripts/lib/commonClasses"

local Painter = RPD.Painter
local Terrain = RPD.Terrain
local Feeling = luajava.bindClass("com.watabou.pixeldungeon.levels.Level$Feeling")

local desc = {
    tiles            = "tiles4.png",
    tiles_xyz        = "tilesets/tiles_halls_xyz.png",
    water            = "water4.png",
    colors           = { top = 0x801500, bottom = 0xa68521 },
    boss_level       = true,
    noMobs           = true,
    noRandomItems    = true,
    noRespawn        = true,
    visuals          = { WATER = "Stream" },
}

local SIZE = 9

local pedestal = -1

local module = {}

function module.desc()
    return desc
end

-- was FakeLastLevel.build
function module.onBuild(level)
    local width = level:getWidth()
    local height = level:getLength() / width

    Painter:fill(level, 0, 0, width, height, Terrain.WALL)
    Painter:fill(level, 2, 2, SIZE - 2, SIZE - 2, Terrain.WATER)
    Painter:fill(level, 3, 3, SIZE - 4, SIZE - 4, Terrain.EMPTY)
    Painter:fill(level, SIZE / 2, SIZE / 2, 3, 3, Terrain.EMPTY_SP)

    local entrance = SIZE * width + SIZE / 2 + 1
    level.entrance = entrance
    level:set(entrance, Terrain.ENTRANCE)

    level:setExit(entrance - width * (SIZE - 1), 0)
    level:set(level:getExit(0), Terrain.LOCKED_EXIT)

    pedestal = (SIZE / 2 + 1) * (width + 1)

    level:putLevelObject("pedestal", pedestal)
    level:putLevelObject("statue_sp", pedestal - 1)
    level:putLevelObject("statue_sp", pedestal + 1)

    level:setFeeling(Feeling.NONE)

    return true
end

-- was FakeLastLevel.decorate
function module.onDecorate(level)
    local length = level:getLength()
    for i = 0, length - 1 do
        if level:getTile(i) == Terrain.EMPTY and RPD.Random:Int(10) == 0 then
            level:set(i, Terrain.EMPTY_DECO)
        end
    end
end

-- was FakeLastLevel.createItems
function module.onCreateItems(level)
    level:drop(RPD.ItemFactory:itemByName("PseudoAmulet"), pedestal)
end

function module.tileName(tile)
    if tile == Terrain.WATER then
        return RPD.StringsManager:getVar("LastLevel_TileWater")
    elseif tile == Terrain.GRASS then
        return RPD.StringsManager:getVar("LastLevel_TileGrass")
    elseif tile == Terrain.HIGH_GRASS then
        return RPD.StringsManager:getVar("LastLevel_TileHighGrass")
    elseif tile == Terrain.STATUE or tile == Terrain.STATUE_SP then
        return RPD.StringsManager:getVar("LastLevel_TileStatue")
    end
    return nil
end

function module.tileDesc(tile)
    if tile == Terrain.WATER then
        return RPD.StringsManager:getVar("LastLevel_TileDescWater")
    elseif tile == Terrain.STATUE or tile == Terrain.STATUE_SP then
        return RPD.StringsManager:getVar("LastLevel_TileDescStatue")
    end
    return nil
end

return module
