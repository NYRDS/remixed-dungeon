---
--- Shared wrapper for data keys: the key family of Item root (the levelId
--- binding, depth status and the iron-key HUD counter stay java-side).
---
local item = require "scripts/lib/item"

local key = {}

key.__index = key
setmetatable(key, item)

key.desc = function(self)
    return {}
end

-- init wraps the kind's desc so every desc call carries the family key.
key.init = function(desc)
    local kindDesc = desc.desc
    desc.desc = function(self, ...)
        local d = kindDesc and kindDesc(self, ...) or {}
        d.family = "key"
        return d
    end
    setmetatable(desc, key)
    return desc
end

return key
