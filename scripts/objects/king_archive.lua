---
--- KingArchive: the spared Dwarf King's personal archive (bd ltfr). The
--- King spawns one beside himself when spared; examining it yields the
--- Book of the Ritual (once per run).
---

local RPD     = require "scripts/lib/commonClasses"
local object  = require "scripts/lib/object"

return object.init{
    interactive = function(self, object)
        return true
    end,

    interact = function(self, object, hero)
        local quest    = require "scripts/lib/quest"
        local storage  = require "scripts/lib/storage"

        if quest.isCompleted("LibrarianQuest_4_Ritual")
                or (quest.state("LibrarianQuest_4_Ritual") or {}).failed then
            RPD.glogp(RPD.textById("KingArchive_Emptied"))
            return false
        end

        if storage.gameGet("king_archive_taken") then
            RPD.glogp(RPD.textById("KingArchive_Emptied"))
            return false
        end

        storage.gamePut("king_archive_taken", true)
        hero:collectAnimated(RPD.item("BookOfTheRitual", 1))
        RPD.glogp(RPD.textById("KingArchive_Looted"))
        RPD.playSound("snd_unlock")
        return false
    end,

    stepOn = function(self, object, hero)
        return false
    end
}
