---
--- Monocle: brass-rimmed lens on a chain (artifact slot). While worn,
--- examining a bookshelf can shake a codex loose (25% per examine, one
--- find per shelf) - scripts/lib/bookshelf.lua does the rolling.
---
local RPD  = require "scripts/lib/commonClasses"
local item = require "scripts/lib/item"

return item.init{
    desc = function()
        return {
            image     = 24,
            imageFile = "items.png",
            name      = "Monocle_Name",
            info      = "Monocle_Info",
            price     = 60,
            equipable = RPD.Slots.artifact,
        }
    end,
}
