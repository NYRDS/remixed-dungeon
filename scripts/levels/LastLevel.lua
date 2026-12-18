--
-- LastLevel kind script (bd 0p9e slice 3): the amulet pedestal room of the
-- old LastLevel.java - a fixed 7x7 layout, fully expressed here via onBuild.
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
    noMobs           = true,
    noRandomItems    = true,
    noRespawn        = true,
    visuals          = { WATER = "Stream" },
}

local SIZE = 7

-- java parity: level:setFeeling via the java helper (setFeeling is public)
local pedestal = -1

local module = {}

function module.desc()
    return desc
end

-- was LastLevel.build
function module.onBuild(level)
    local width = level:getWidth()

    Painter:fill(level, 0, 0, width, level:getLength() / width, Terrain.WALL)
    Painter:fill(level, 1, 1, SIZE, SIZE, Terrain.WATER)
    Painter:fill(level, 2, 2, SIZE - 2, SIZE - 2, Terrain.EMPTY)
    Painter:fill(level, SIZE / 2, SIZE / 2, 3, 3, Terrain.EMPTY_SP)

    local entrance = SIZE * width + SIZE / 2 + 1
    level.entrance = entrance
    level:set(entrance, Terrain.ENTRANCE)

    pedestal = (SIZE / 2 + 1) * (width + 1)

    level:putLevelObject("pedestal", pedestal)
    level:putLevelObject("statue", pedestal - 1)
    level:putLevelObject("statue", pedestal + 1)
    level:setFeeling(Feeling.NONE)

    return true
end

-- was LastLevel.decorate
function module.onDecorate(level)
    local length = level:getLength()
    for i = 0, length - 1 do
        if level:getTile(i) == Terrain.EMPTY and RPD.Random:Int(10) == 0 then
            level:set(i, Terrain.EMPTY_DECO)
        end
    end
end

-- was LastLevel.createItems
function module.onCreateItems(level)
    level:drop(RPD.ItemFactory:itemByName("Amulet"), pedestal, RPD.Heap.Type.HEAP)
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
