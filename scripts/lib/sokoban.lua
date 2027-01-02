---
--- Lua facade for the Sokoban generator/solver. All heavy search stays in
--- java (SokobanGenerator behind SokobanFacade); this module only encodes the
--- options and decodes the JSON result into plain Lua tables.
---
local RPD = require "scripts/lib/commonClasses"
local json = require "scripts/lib/json"

local sokoban = {}

local function decode(raw)
    if raw == nil then
        return nil, "sokoban facade returned nil"
    end
    local ok, data = pcall(json.decode, raw)
    if not ok or data == nil then
        return nil, "sokoban facade returned bad json: " .. tostring(raw)
    end
    if data.ok == false then
        return nil, data.error or "sokoban generation failed"
    end
    return data
end

--- Generate a puzzle: width/height are inner playable cells, requiredStart is
--- the local index (y * width + x) that must stay free for the room entrance.
--- opts is the standalone generator option table (shape, crates, minMoves,
--- minPushes, minDetour, pullScale, requirePushMinimal, ...).
--- Returns the decoded result table or nil, error.
function sokoban.generate(width, height, requiredStart, opts)
    local raw
    if opts ~= nil then
        raw = RPD.Sokoban:generate(width, height, requiredStart, json.encode(opts))
    else
        raw = RPD.Sokoban:generate(width, height, requiredStart)
    end
    return decode(raw)
end

--- Solve an arbitrary board (walls/goals/crates as '0'/'1' masks of length
--- width*height). Returns solution string + move/push metrics.
function sokoban.solve(width, height, walls, goals, crates, player, maxStates)
    local raw
    if maxStates ~= nil then
        raw = RPD.Sokoban:solve(width, height, walls, goals, crates, player, maxStates)
    else
        raw = RPD.Sokoban:solve(width, height, walls, goals, crates, player)
    end
    return decode(raw)
end

return sokoban
