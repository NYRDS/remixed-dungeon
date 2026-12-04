---
--- Shared wrapper for the codex family of Item root (the story-window read
--- and the codexId/text state stay java-side; the desc carries the image
--- and price).
---
local item = require "scripts/lib/item"

local codex = {}

codex.__index = codex
setmetatable(codex, item)

codex.desc = function(self)
    return {}
end

codex.init = function(desc)
    local kindDesc = desc.desc
    desc.desc = function(self, ...)
        local d = kindDesc and kindDesc(self, ...) or {}
        d.family = "codex"
        return d
    end
    setmetatable(desc, codex)
    return desc
end

return codex
