--
-- Tile text tables (bd 1rmu): tileName/tileDesc as data tables instead of
-- if/elseif chains. Each level script declares its Terrain->string-id maps
-- here-adjacent; the table is built once at module load, so the Terrain.X
-- constants are read through luajava once instead of on every call.
--
-- A table value is either a StringsManager var id (resolved per call, so
-- locale switches stay live) or a function returning the final string, for
-- entries that need formatting (PortalExit_Desc etc).
--
local RPD = require "scripts/lib/commonClasses"

local M = {}

-- builds the module.tileName / module.tileDesc accessor from a
-- { [Terrain.X] = "StringId" } table
function M.lookup(map)
    return function(tile)
        local v = map[tile]
        if v == nil then
            return nil
        end
        if type(v) == "function" then
            return v()
        end
        return RPD.StringsManager:getVar(v)
    end
end

return M
