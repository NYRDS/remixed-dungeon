---
--- Polished Monocle: the Monocle's better lens (artifact slot), Librarian
--- quest 2 reward. Same codex reveal as the plain one, plus a first look
--- at every shelf not yet searched this run: codex / blank scroll / random
--- scroll (no SoU), uniform thirds - scripts/lib/bookshelf.lua.
---
local RPD  = require "scripts/lib/commonClasses"
local item = require "scripts/lib/item"

return item.init{
    desc = function()
        return {
            image     = 25,
            imageFile = "items.png",
            name      = "PolishedMonocle_Name",
            info      = "PolishedMonocle_Info",
            price     = 200,
            equipable = RPD.Slots.artifact,
        }
    end,
}
