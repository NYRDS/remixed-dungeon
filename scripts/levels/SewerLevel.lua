--
-- SewerLevel kind script (bd 0p9e slice 2): the per-level surface of the old
-- SewerLevel.java. Room layout generation, Patch noise and terrain init stay
-- java (RegularLevel machinery); everything configured or painted per-level
-- lives here.
--
-- desc: textures, Patch params, terrain->emitter visuals, colors
-- onDecorate:   the moss/barrel wall decoration (painter decision)
-- onCreateMobs: sadGhost + halloween scarecrow quest placements
-- onCreateItems: dew vial drop
-- tileName/tileDesc: sewer tile texts
--
local RPD = require "scripts/lib/commonClasses"

local desc = {
    tiles            = "tiles0.png",
    tiles_x          = "tiles0_x.png",
    tiles_xyz        = "tilesets/tiles_sewers_xyz.png",
    water            = "water0.png",
    colors           = { top = 0x48763c, bottom = 0x59994a },
    waterAmount      = 0.45,
    waterFeelAmount  = 0.60,
    waterPasses      = 5,
    grassAmount      = 0.40,
    grassFeelAmount  = 0.60,
    grassPasses      = 4,
    visuals          = { WALL_DECO = "WaterSink" },
}

local Terrain = RPD.Terrain

local module = {}

function module.desc()
    return desc
end

-- was SewerLevel.decorate: mossy walls above water, plain moss patches,
-- entrance sign, a chance of barrels
function module.onDecorate(level)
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

    for i = width + 1, length - width - 2 do
        if level:getTile(i) == Terrain.EMPTY then
            local count =
                    (level:getTile(i + 1) == Terrain.WALL and 1 or 0) +
                    (level:getTile(i - 1) == Terrain.WALL and 1 or 0) +
                    (level:getTile(i + width) == Terrain.WALL and 1 or 0) +
                    (level:getTile(i - width) == Terrain.WALL and 1 or 0)

            if RPD.Random:Int(16) < count * count then
                level:set(i, Terrain.EMPTY_DECO)
            end
        end
    end

    level:placeEntranceSign()
    level:placeBarrels(RPD.Random:Int(2))
end

-- was SewerLevel.createMobs: sadGhost quest state and roll live in
-- scripts/lib/quest.lua; java keeps only the mechanical placement (now lua)
function module.onCreateMobs(level)
    if RPD.QuestBridge:trySpawn("sadGhost", 5) then
        local ghost = RPD.MobFactory:mobByName("Ghost")
        repeat
            ghost:setPos(level:randomRespawnCell())
        until ghost:getPos() ~= -1
        level:spawnMob(ghost)
    end

    -- halloween scarecrow: event+depth gate stays here, once-per-run state
    -- is lua-side; rollBase depth+1 short-circuits the trySpawn roll
    if RPD.ModdingBase:isHalloweenEvent() and RPD.Dungeon.depth == 2
            and RPD.QuestBridge:trySpawn("scarecrow", RPD.Dungeon.depth + 1) then
        local scarecrow = RPD.MobFactory:mobByName("ScarecrowNPC")
        scarecrow:setPos(level:randomRespawnCell())
        level:spawnMob(scarecrow)
    end
end

-- was SewerLevel.createItems: one dew vial early in the run
function module.onCreateItems(level)
    if RPD.Dungeon.dewVial and RPD.Random:Int(4 - RPD.Dungeon.depth) == 0 then
        level:addItemToSpawn(RPD.ItemFactory:itemByName("DewVial"))
        RPD.Dungeon.dewVial = false
    end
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
    elseif tile == Terrain.BOOKSHELF then
        return RPD.StringsManager:getVar("Sewer_TileDescBookshelf")
    end
    return nil
end

return module
