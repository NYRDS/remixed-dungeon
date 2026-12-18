--
-- Shared caves-family painter (bd 0p9e slice 3): the decorate body cloned
-- verbatim between CavesLevel.java and IceCavesLevel.java - room corner
-- walls, door deco, wall-count floor deco, chasm seams between adjacent
-- unconnected STANDARD rooms. Per-level scripts pass their own
-- northWallDecorate rates.
--
-- Java enums read through luajava compare by identity; tostring() gives the
-- enum name, so room types are tested that way.
--
local RPD = require "scripts/lib/commonClasses"

local Terrain = RPD.Terrain

local M = {}

local function isType(room, name)
    return tostring(room.type) == name
end

-- corner walls + door deco + wall-count EMPTY_DECO (java-identical loop set)
function M.core(level)
    local width = level:getWidth()
    local rooms = level:getRooms():toArray()

    for i = 1, rooms.length do
        local room = rooms[i]

        if not isType(room, "STANDARD") then
            -- java: continue
        elseif room:width() <= 3 or room:height() <= 3 then
            -- java: continue
        else
            local s = room:square()

            if RPD.Random:Int(s) > 8 then
                local corner = (room.left + 1) + (room.top + 1) * width
                if level:getTile(corner - 1) == Terrain.WALL and level:getTile(corner - width) == Terrain.WALL then
                    level:set(corner, Terrain.WALL)
                end
            end

            if RPD.Random:Int(s) > 8 then
                local corner = (room.right - 1) + (room.top + 1) * width
                if level:getTile(corner + 1) == Terrain.WALL and level:getTile(corner - width) == Terrain.WALL then
                    level:set(corner, Terrain.WALL)
                end
            end

            if RPD.Random:Int(s) > 8 then
                local corner = (room.left + 1) + (room.bottom - 1) * width
                if level:getTile(corner - 1) == Terrain.WALL and level:getTile(corner + width) == Terrain.WALL then
                    level:set(corner, Terrain.WALL)
                end
            end

            if RPD.Random:Int(s) > 8 then
                local corner = (room.right - 1) + (room.bottom - 1) * width
                if level:getTile(corner + 1) == Terrain.WALL and level:getTile(corner + width) == Terrain.WALL then
                    level:set(corner, Terrain.WALL)
                end
            end

            local connected = room.connected:keySet():toArray()
            for j = 1, connected.length do
                local n = connected[j]
                local ntype = tostring(n.type)
                if (ntype == "STANDARD" or ntype == "TUNNEL") and RPD.Random:Int(3) == 0 then
                    RPD.Painter:set(level, room.connected:get(n), Terrain.EMPTY_DECO)
                end
            end
        end
    end

    local length = level:getLength()
    for i = width + 1, length - width - 1 do
        if level:getTile(i) == Terrain.EMPTY then
            local n = 0
            if level:getTile(i + 1) == Terrain.WALL then n = n + 1 end
            if level:getTile(i - 1) == Terrain.WALL then n = n + 1 end
            if level:getTile(i + width) == Terrain.WALL then n = n + 1 end
            if level:getTile(i - width) == Terrain.WALL then n = n + 1 end
            if RPD.Random:Int(6) <= n then
                level:set(i, Terrain.EMPTY_DECO)
            end
        end
    end
end

-- chasm seams between adjacent unconnected STANDARD rooms
function M.chasmSeams(level)
    local rooms = level:getRooms():toArray()

    for i = 1, rooms.length do
        local r = rooms[i]
        if isType(r, "STANDARD") then
            local neighbours = r.neighbours:toArray()
            for j = 1, neighbours.length do
                local n = neighbours[j]
                if isType(n, "STANDARD") and not r.connected:containsKey(n) then
                    local w = r:intersect(n)
                    if w.left == w.right and w.bottom - w.top >= 5 then
                        w.top = w.top + 2
                        w.bottom = w.bottom - 1
                        w.right = w.right + 1
                        RPD.Painter:fill(level, w.left, w.top, 1, w:height(), Terrain.CHASM)
                    elseif w.top == w.bottom and w.right - w.left >= 5 then
                        w.left = w.left + 2
                        w.right = w.right - 1
                        w.bottom = w.bottom + 1
                        RPD.Painter:fill(level, w.left, w.top, w:width(), 1, Terrain.CHASM)
                    end
                end
            end
        end
    end
end

return M
