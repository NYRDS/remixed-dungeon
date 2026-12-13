---
--- AncientSpellBook: the gnoll shamans' stolen spell book (Librarian
--- quest 3, bd klsx). A codex - reading shows its story; the runes are
--- dwarven, which is what the Librarian needs it for.
---
local codex = require "scripts/lib/codex"

return codex.init{
    desc = function()
        return {
            price = 80,
            image = 5,
            text  = "AncientSpellBook_Story",
            name  = "AncientSpellBook_Name",
            info  = "AncientSpellBook_Info",
        }
    end,
}
