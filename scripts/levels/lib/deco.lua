---
--- Shared decorate loops of the level scripts (the cavesDeco pattern): the
--- sewer-line moss loops (SewerLevel/GutsLevel decorate identically) and the
--- uniform EMPTY->EMPTY_DECO sprinkle (HallsBossLevel/LastLevel/
--- FakeLastLevel). Per-level scripts keep their own loop set; call only the
--- helpers that mirror their java originals.
---
local RPD = require "scripts/lib/commonClasses"

local Terrain = RPD.Terrain

local M = {}

-- the moss wall decoration: rare WALL-over-water paint on the top row,
-- common on inner walls hanging over water. SewerLevel/GutsLevel.
function M.moss(level)
    local width = level:getWidth()

    for i = 0, width - 1 do
        if level:getTile(i) == Terrain.WALL
                and level:getTile(i + width) == Terrain.WATER
                and RPD.Random:Int(4) == 0 then
            level:set(i, Terrain.WALL_DECO)
        end
    end

    local length = level:getLength()

    for i = width, length - width - 1 do
        if level:getTile(i) == Terrain.WALL
                and level:getTile(i - width) == Terrain.WALL
                and level:getTile(i + width) == Terrain.WATER
                and RPD.Random:Int(2) == 0 then
            level:set(i, Terrain.WALL_DECO)
        end
    end
end

-- the uniform sprinkle: every EMPTY cell becomes EMPTY_DECO with chance 1/10.
-- HallsBossLevel/LastLevel/FakeLastLevel.
function M.sprinkle(level)
    local length = level:getLength()
    for i = 0, length - 1 do
        if level:getTile(i) == Terrain.EMPTY and RPD.Random:Int(10) == 0 then
            level:set(i, Terrain.EMPTY_DECO)
        end
    end
end

return M
