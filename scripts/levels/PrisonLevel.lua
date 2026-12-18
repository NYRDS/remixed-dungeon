--
-- PrisonLevel kind script (bd 0p9e slice 3): the per-level surface of the
-- old PrisonLevel.java. Room layout (TUNNEL->PASSAGE conversion) stays java
-- via the desc flag; decorate, quest spawns, necromancer exit wiring, tile
-- texts and torch visuals live here.
--
local RPD = require "scripts/lib/commonClasses"

local NecroExitPainter = luajava.bindClass("com.watabou.pixeldungeon.levels.painters.NecroExitPainter")

local desc = {
    tiles            = "tiles1.png",
    tiles_x          = "tiles1_x.png",
    tiles_xyz        = "tilesets/tiles_prison_xyz.png",
    water            = "water1.png",
    colors           = { top = 0x6a723d, bottom = 0x88924c },
    objectsKind      = 1,
    passageTunnels   = true,
    waterAmount      = 0.45,
    waterFeelAmount  = 0.65,
    waterPasses      = 4,
    grassAmount      = 0.40,
    grassFeelAmount  = 0.60,
    grassPasses      = 3,
    visuals          = { WALL_DECO = "Torch" },
}

local Terrain = RPD.Terrain

local module = {}

function module.desc()
    return desc
end

-- was PrisonLevel.decorate: corner-weighted moss, north-wall deco, entrance
-- sign, the depth-7 necromancer exit, barrels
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

    RPD.LevelTools:northWallDecorate(level, 10, 5)

    level:placeEntranceSign()

    if RPD.Dungeon.depth == 7 and level:hasExit(1) then
        local NecroExit = level:exitRoom(1)
        if NecroExit ~= nil then
            NecroExitPainter:paint(level, NecroExit)
        end
    end
    level:placeBarrels(RPD.Random:Int(5))
end

-- was PrisonLevel.createMobs: wandmaker quest state and roll live in
-- scripts/lib/quest.lua; the mechanical placement inside the entrance room
function module.onCreateMobs(level)
    if RPD.QuestBridge:trySpawn("wandmaker", 10) then
        local wandmaker = RPD.MobFactory:mobByName("WandMaker")
        repeat
            wandmaker:setPos(level:getEntranceRoom():random(level))
        until level:getTile(wandmaker:getPos()) ~= Terrain.ENTRANCE
                -- no spawning on the entrance sign (or any object tile) - the
                -- sign shares this room, an NPC standing on it is misplaced at
                -- best and can wedge the only passage (beta.13 r3b softlock)
                and level:getTopLevelObject(wandmaker:getPos()) == nil
        level:spawnMob(wandmaker)
    end

    -- depth-7 necromancer NPC by the secret exit (necromancer heroes get
    -- none; already-present check makes level resets idempotent)
    if RPD.Dungeon.depth == 7 and level:hasExit(1)
            and RPD.Dungeon.hero:getHeroClass():getEntityKind() ~= "NECROMANCER" then
        local mobs = level.mobs:toArray()
        local present = false
        for i = 1, mobs.length do
            if mobs[i]:getEntityKind() == "NecromancerNPC" then
                present = true
                break
            end
        end
        if not present then
            local NecroExit = level:exitRoom(1)
            if NecroExit ~= nil then
                local necromancer = RPD.MobFactory:mobByName("NecromancerNPC")
                local cell
                repeat
                    cell = NecroExit:random(level)
                until level:getTile(cell) ~= Terrain.LOCKED_EXIT and level:isCellNonOccupied(cell)
                necromancer:setPos(cell)
                level:spawnMob(necromancer)
            end
        end
    end
end

-- was PrisonLevel.onHeroDescend: taking the secret exit dismisses the
-- necromancer NPC
function module.onHeroDescend(level, cell)
    if level:isExit(cell) and level:exitIndex(cell) == 1 then
        local mobs = level.mobs:toArray()
        for i = 1, mobs.length do
            if mobs[i]:getEntityKind() == "NecromancerNPC" then
                level.mobs:remove(mobs[i])
                break
            end
        end
    end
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
        return RPD.StringsManager:getVar("Prison_TileDescBookshelf")
    end
    return nil
end

return module
