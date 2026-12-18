--
-- HallsLevel kind script (bd 0p9e slice 3): the per-level surface of the old
-- HallsLevel.java. decorate, the once-per-run Hedgehog (module state rides
-- serialize/restore), tile texts, the torch drop and fire-stream visuals
-- live here; the shrinking view distance rides the viewDistanceBase desc.
--
local RPD = require "scripts/lib/commonClasses"

local TerrainFlags = RPD.TerrainFlags
local Terrain = RPD.Terrain

local desc = {
    tiles            = "tiles4.png",
    tiles_xyz        = "tilesets/tiles_halls_xyz.png",
    water            = "water4.png",
    colors           = { top = 0x801500, bottom = 0xa68521 },
    objectsKind      = 4,
    minRoomSize      = 6,
    viewDistanceBase = 25,
    waterAmount      = 0.40,
    waterFeelAmount  = 0.55,
    waterPasses      = 6,
    grassAmount      = 0.30,
    grassFeelAmount  = 0.55,
    grassPasses      = 3,
    visuals          = { WATER = "Stream" },
}

-- once-per-run Hedgehog guard (was a java static): survives save/load
-- through the level script state
local hedgehogSpawned = false

local module = {}

function module.desc()
    return desc
end

function module.serialize()
    return hedgehogSpawned and "1" or ""
end

function module.restore(state)
    hedgehogSpawned = state == "1"
end

-- was HallsLevel.create (the torch joined itemsToSpawn before the base pass)
function module.onCreateItems(level)
    level:addItemToSpawn(RPD.ItemFactory:itemByName("Torch"))
end

-- was HallsLevel.decorate: passable-neighbour floor deco, water-adjacent
-- wall deco
function module.onDecorate(level)
    local N8 = RPD.Level.NEIGHBOURS8
    local N4 = RPD.Level.NEIGHBOURS4

    local width = level:getWidth()
    local length = level:getLength()

    for i = width + 1, length - width - 2 do
        local tile = level:getTile(i)

        if tile == Terrain.EMPTY then
            local count = 0
            for v = 1, N8.length do
                -- java arrays index 1-based from lua; flags[] too
                if bit32.band(TerrainFlags.flags[level:getTile(i + N8[v]) + 1], TerrainFlags.PASSABLE) > 0 then
                    count = count + 1
                end
            end

            if RPD.Random:Int(80) < count then
                level:set(i, Terrain.EMPTY_DECO)
            end

        elseif tile == Terrain.WALL then
            local count = 0
            for v = 1, N4.length do
                if level:getTile(i + N4[v]) == Terrain.WATER then
                    count = count + 1
                end
            end

            if RPD.Random:Int(4) < count then
                level:set(i, Terrain.WALL_DECO)
            end
        end
    end

    level:placeEntranceSign()
end

-- was HallsLevel.createMobs: the Hedgehog, once per run, depth 23 only
function module.onCreateMobs(level)
    if not hedgehogSpawned and RPD.Dungeon.depth == 23 then
        local mobPos = level:randomRespawnCell()

        if level:cellValid(mobPos) then
            local hedgehog = RPD.MobFactory:mobByName("Hedgehog")
            hedgehog:setPos(mobPos)
            level.mobs:add(hedgehog)
            RPD.Actor:occupyCell(hedgehog)

            hedgehogSpawned = true
        end
    end
end

function module.tileName(tile)
    if tile == Terrain.WATER then
        return RPD.StringsManager:getVar("Halls_TileWater")
    elseif tile == Terrain.GRASS then
        return RPD.StringsManager:getVar("Halls_TileGrass")
    elseif tile == Terrain.HIGH_GRASS then
        return RPD.StringsManager:getVar("Halls_TileHighGrass")
    elseif tile == Terrain.STATUE or tile == Terrain.STATUE_SP then
        return RPD.StringsManager:getVar("Halls_TileStatue")
    end
    return nil
end

function module.tileDesc(tile)
    if tile == Terrain.WATER then
        return RPD.StringsManager:getVar("Halls_TileDescWater")
    elseif tile == Terrain.STATUE or tile == Terrain.STATUE_SP then
        return RPD.StringsManager:getVar("Halls_TileDescStatue")
    elseif tile == Terrain.BOOKSHELF then
        return RPD.StringsManager:getVar("Halls_TileDescBookshelf")
    end
    return nil
end

return module
