--[[
    mob lua migration batch 16b: replaces java LibrarianNPC.
    Library questline (bd chain v09l..ltfr, Mike rulings 2026-12-13): the
    whole chain is per-run state in lib/quest game storage - the same script
    serves both library levels (Library.json + TownLibrary.json), so chain
    progress never rides on the mob instance.
]]

local RPD   = require "scripts/lib/commonClasses"
local mob   = require "scripts/lib/mob"
local quest = require "scripts/lib/quest"

local QUEST_1 = "LibrarianQuest_1_Purification"

local PURITY_NEEDED = 3

-- turn the requested quantity in from a stack (split it when the hero has
-- more than needed)
local function takeItems(item, qty)
    local have = item:quantity()
    if qty >= have then
        item:removeItem()
    else
        item:quantity(have - qty)
    end
end

return mob.init({
    interact = function(self, chr)
        local st = quest.state(QUEST_1)

        if st == nil then
            RPD.showQuestWindow(self, "LibrarianQuest_1_Prologue")
            quest.give(QUEST_1, chr)
            RPD.Journal:add(RPD.textById("Journal_Librarian"))
            return
        end

        if not quest.isCompleted(QUEST_1) then
            local purity = chr:checkItem("PotionOfPurity")

            if purity ~= nil and purity:quantity() >= PURITY_NEEDED then
                takeItems(purity, PURITY_NEEDED)
                chr:collectAnimated(RPD.item("BlankScroll", 2))
                chr:collectAnimated(RPD.item("Stylus", 1))
                RPD.showQuestWindow(self, "LibrarianQuest_1_Epilogue")
                quest.complete(QUEST_1)
                RPD.Journal:remove(RPD.textById("Journal_Librarian"))
            else
                RPD.showQuestWindow(self, "LibrarianQuest_1_InProgress")
            end
            return
        end

        -- quest 1 done; the next stages of the chain take over here
        RPD.showQuestWindow(self, "LibrarianNPC_Message_Instruction")
    end
})
