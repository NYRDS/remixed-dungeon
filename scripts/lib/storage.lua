--
-- User: mike
-- Date: 12.11.2017
-- Time: 20:16
-- This file is part of Remixed Pixel Dungeon.
--
local RPD = require "scripts/lib/commonClasses"

local gameData  = {}
local levelData = {}
local modData   = {}

-- put-driven serialized-string cache (2026-12-13): saves return the cached
-- wire string until ANY put dirties it. MUTATION SEMANTICS: in-place edits
-- to a stored table persist only if something re-dirties the storage before
-- the next save - any unrelated put does (level transitions re-put quest
-- state, observed live), so the stale window is a truly quiet save after a
-- silent in-place edit. Scripts here already work the safe way: read ->
-- modify -> put back.
local cache = {
    game  = nil,
    level = nil,
    mod   = nil,
}

local dirty = {
    game  = true,
    level = true,
    mod   = true,
}

local gameStorage = {}

gameStorage.serializeGameData = function()
    if not dirty.game then
        return cache.game
    end
    cache.game = RPD.saveEncode(gameData)
    dirty.game = false
    return cache.game
end

gameStorage.deserializeGameData = function(str)
    local _gameData = RPD.saveDecode(str)
    gameData = _gameData or {}
    cache.game = str
    dirty.game = false
end

gameStorage.serializeLevelData = function()
    if not dirty.level then
        return cache.level
    end
    cache.level = RPD.saveEncode(levelData)
    dirty.level = false
    return cache.level
end

gameStorage.deserializeLevelData = function(str)
    local _levelData = RPD.saveDecode(str)
    levelData = _levelData or {}
    cache.level = str
    dirty.level = false
end

gameStorage.serializeModData = function()
    if not dirty.mod then
        return cache.mod
    end
    cache.mod = RPD.saveEncode(modData)
    dirty.mod = false
    return cache.mod
end

gameStorage.deserializeModData = function(str)
    local _modData = RPD.saveDecode(str)
    modData = _modData or {}
    cache.mod = str
    dirty.mod = false
end

gameStorage.resetLevelData = function()
    levelData = {}
    dirty.level = true
    --RPD.debug("reset level data")
end

gameStorage.put = function(k,v)
    levelData[k] = v
    dirty.level = true
end

gameStorage.get = function(k, dv)
    return levelData[k] or dv
end

gameStorage.gamePut = function(k,v)
    gameData[k] = v
    dirty.game = true
end

gameStorage.gameGet = function(k, dv)
    return gameData[k] or dv
end

gameStorage.modPut = function(k,v)
    modData[k] = v
    dirty.mod = true
end

gameStorage.modGet = function(k, dv)
    return modData[k] or dv
end

return gameStorage
