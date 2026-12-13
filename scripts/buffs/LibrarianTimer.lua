---
--- LibrarianTimer: per-turn quest 4 fuse (bd ltfr). Attached at the quest
--- 3 turn-in; ticks game storage once per hero turn so the Librarian's
--- next request only ripens ~100 turns later.
---
local RPD  = require "scripts/lib/commonClasses"
local buff = require "scripts/lib/buff"

local FUSE = 100

return buff.init{
    desc  = function ()
        return {
            icon = -1, -- no indicator icon
            name = "LibrarianTimer_Name",
            info = "LibrarianTimer_Info",
        }
    end,

    act = function(self, buff)
        local storage = require "scripts/lib/storage"
        local ticks = (storage.gameGet("librarian_q4_timer") or 0) + 1
        storage.gamePut("librarian_q4_timer", ticks)
        if ticks >= FUSE then
            buff:deactivateActor()
        else
            buff:spend(1)
        end
    end
}
