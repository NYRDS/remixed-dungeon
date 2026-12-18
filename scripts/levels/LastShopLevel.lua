--
-- LastShopLevel kind script (bd 0p9e slice 3): the imp-shop's decoration,
-- tile texts, city textures and smoke visuals. The bespoke shop-room build
-- (entrance/exit selection, largest-connected-room scan) stays in
-- LastShopLevel.java.
--
local RPD = require "scripts/lib/commonClasses"

local desc = {
    tiles            = "tiles3.png",
    tiles_xyz        = "tilesets/tiles_metropolis_xyz.png",
    water            = "water3.png",
    colors           = { top = 0x4b6636, bottom = 0xf2f2f2 },
    noMobs           = true,
    noRandomItems    = true,
    noRespawn        = true,
    noRespawner      = true,
    waterAmount      = 0.35,
    waterFeelAmount  = 0.35,
    waterPasses      = 4,
    grassAmount      = 0.30,
    grassFeelAmount  = 0.30,
    grassPasses      = 3,
    visuals          = { WALL_DECO = "Smoke" },
}

local Terrain = RPD.Terrain

local module = {}

function module.desc()
    return desc
end

-- was LastShopLevel.decorate
function module.onDecorate(level)
    local length = level:getLength()
    for i = 0, length - 1 do
        local tile = level:getTile(i)
        if tile == Terrain.EMPTY and RPD.Random:Int(10) == 0 then
            level:set(i, Terrain.EMPTY_DECO)
        elseif tile == Terrain.WALL and RPD.Random:Int(8) == 0 then
            level:set(i, Terrain.WALL_DECO)
        elseif tile == Terrain.SECRET_DOOR then
            level:set(i, Terrain.DOOR)
        end
    end

    if RPD.QuestBridge:isCompleted("imp") then
        level:placeEntranceSign()
    end
end

-- was LastShopLevel.createItems
function module.onCreateItems(level)
    level:dropBones()
end

function module.tileName(tile)
    if tile == Terrain.WATER then
        return RPD.StringsManager:getVar("LastShopLevel_TileWater")
    elseif tile == Terrain.HIGH_GRASS then
        return RPD.StringsManager:getVar("LastShopLevel_TileHighGrass")
    end
    return nil
end

function module.tileDesc(tile)
    if tile == Terrain.ENTRANCE then
        return RPD.StringsManager:getVar("LastShopLevel_TileDescEntrance")
    elseif tile == Terrain.EXIT then
        return RPD.StringsManager:getVar("LastShopLevel_TileDescExit")
    elseif tile == Terrain.WALL_DECO or tile == Terrain.EMPTY_DECO then
        return RPD.StringsManager:getVar("LastShopLevel_TileDescDeco")
    elseif tile == Terrain.EMPTY_SP then
        return RPD.StringsManager:getVar("LastShopLevel_TileDescEmptySP")
    end
    return nil
end

return module
