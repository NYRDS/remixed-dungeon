---
--- Codex: the library book. The story read and the codexId/text state stay
--- java-side (the codex family); the desc carries the sprite.
---
local codex = require "scripts/lib/codex"

return codex.init{
    desc = function()
        return {
            price = 5,
            image = 4,
        }
    end,
}
