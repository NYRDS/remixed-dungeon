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
local QUEST_2 = "LibrarianQuest_2_Codices"
local QUEST_3 = "LibrarianQuest_3_Spellbook"
local QUEST_4 = "LibrarianQuest_4_Ritual"

local PURITY_NEEDED    = 3
local CODEX_NEEDED     = 3
local SPELLBOOK_NEEDED = 1
local FUSE_TURNS       = 100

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

-- total quantity of a kind across backpack entries - checkItem answers the
-- FIRST entry only, and non-stackable kinds (Codex) sit as separate entries
local function countItems(chr, kind)
    local bp = chr:getBelongings().backpack
    local total = 0
    local it = bp:iterator()
    while it:hasNext() do
        local item = it:next()
        if item:getEntityKind() == kind then
            total = total + item:quantity()
        end
    end
    return total
end

-- take qty of a kind across entries (snapshot first: removing while the
-- bag iterator is open risks a ConcurrentModificationException)
local function takeItemsByKind(chr, kind, qty)
    local bp = chr:getBelongings().backpack
    local found = {}
    local it = bp:iterator()
    while it:hasNext() do
        local item = it:next()
        if item:getEntityKind() == kind and item:quantity() > 0 then
            found[#found + 1] = item
        end
    end
    for _, item in ipairs(found) do
        if qty <= 0 then
            break
        end
        local have = item:quantity()
        local take = math.min(qty, have)
        takeItems(item, take)
        qty = qty - take
    end
end

-- a monocle in the backpack or on either artifact slot (the quest cannot
-- soft-lock: the Librarian hands out replacements, see quest2InProgress)
local function hasMonocle(chr)
    if chr:checkItem("Monocle"):quantity() > 0
            or chr:checkItem("PolishedMonocle"):quantity() > 0 then
        return true
    end
    for _, slot in ipairs({ "ARTIFACT", "LEFT_ARTIFACT" }) do
        local worn = chr:getItemFromSlot(slot)
        if worn ~= nil and worn:valid() then
            local kind = worn:getEntityKind()
            if kind == "Monocle" or kind == "PolishedMonocle" then
                return true
            end
        end
    end
    return false
end

-- quest 4 (bd ltfr): the Book of the Ritual from the Dwarf King archive;
-- gated on DM-300 and ~100 turns after the quest 3 delivery
local function quest4(self, chr)
    local st = quest.state(QUEST_4)

    if st == nil then
        local storage = require "scripts/lib/storage"
        local timer = storage.gameGet("librarian_q4_timer") or 0
        if not RPD.checkBadge("BOSS_SLAIN_3") or timer < FUSE_TURNS then
            RPD.showQuestWindow(self, "LibrarianQuest_4_Waiting")
            return
        end
        RPD.showQuestWindow(self, "LibrarianQuest_4_Prologue")
        quest.give(QUEST_4, chr)
        RPD.Journal:add(RPD.textById("Journal_Librarian4"))
        return
    end

    if st.retired then
        RPD.showQuestWindow(self, "LibrarianQuest_4_Retired")
        return
    end

    if st.failed then
        RPD.showQuestWindow(self, "LibrarianQuest_4_Failed")
        return
    end

    if not quest.isCompleted(QUEST_4) then
        if countItems(chr, "BookOfTheRitual") >= 1 then
            takeItemsByKind(chr, "BookOfTheRitual", 1)
            chr:collectAnimated(RPD.item("ScrollOfWeaponUpgrade", 1))
            chr:collectAnimated(RPD.item("TomeOfKnowledge", 1))
            RPD.showQuestWindow(self, "LibrarianQuest_4_Epilogue")
            quest.complete(QUEST_4)
            RPD.Journal:remove(RPD.textById("Journal_Librarian4"))
        else
            RPD.showQuestWindow(self, "LibrarianQuest_4_InProgress")
        end
        return
    end

    -- the whole chain is done
    RPD.showQuestWindow(self, "LibrarianNPC_Message_Instruction")
end

-- quest 3: the gnoll shamans' spell book, for the Tome + the upper floor
local function quest3(self, chr)
    local st = quest.state(QUEST_3)

    if st == nil then
        RPD.showQuestWindow(self, "LibrarianQuest_3_Prologue")
        quest.give(QUEST_3, chr)
        RPD.Journal:add(RPD.textById("Journal_Librarian3"))
        return
    end

    if not quest.isCompleted(QUEST_3) then
        if countItems(chr, "AncientSpellBook") >= SPELLBOOK_NEEDED then
            takeItemsByKind(chr, "AncientSpellBook", SPELLBOOK_NEEDED)
            chr:collectAnimated(RPD.item("TomeOfKnowledge", 1))
            RPD.showQuestWindow(self, "LibrarianQuest_3_Epilogue")
            quest.complete(QUEST_3)
            RPD.Journal:remove(RPD.textById("Journal_Librarian3"))
            -- quest 4 ripens ~100 turns after this delivery (bd ltfr)
            RPD.permanentBuff(chr, "LibrarianTimer")
        else
            RPD.showQuestWindow(self, "LibrarianQuest_3_InProgress")
        end
        return
    end

    -- quest 3 done; quest 4 (bd ltfr) takes over here
    quest4(self, chr)
end

-- quest 2: the Monocle handout, then 3 codices for the Polished Monocle
local function quest2(self, chr)
    local st = quest.state(QUEST_2)

    if st == nil then
        RPD.showQuestWindow(self, "LibrarianQuest_2_Prologue")
        quest.give(QUEST_2, chr)
        chr:collectAnimated(RPD.item("Monocle", 1))
        RPD.Journal:add(RPD.textById("Journal_Librarian2"))
        return
    end

    if not quest.isCompleted(QUEST_2) then
        if not hasMonocle(chr) then
            -- lost the lens (chasm, sold, whatever) - the hunt must go on
            chr:collectAnimated(RPD.item("Monocle", 1))
        end

        local codexCount = countItems(chr, "Codex")

        if codexCount >= CODEX_NEEDED then
            takeItemsByKind(chr, "Codex", CODEX_NEEDED)
            chr:collectAnimated(RPD.item("PolishedMonocle", 1))
            RPD.showQuestWindow(self, "LibrarianQuest_2_Epilogue")
            quest.complete(QUEST_2)
            RPD.Journal:remove(RPD.textById("Journal_Librarian2"))
        else
            RPD.showQuestWindow(self, "LibrarianQuest_2_InProgress")
        end
        return
    end

    -- quest 2 done; quest 3 (bd klsx) takes over here
    quest3(self, chr)
end

-- quest 1: 3 x PotionOfPurity for 2 x BlankScroll + Stylus
local function quest1(self, chr)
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

    quest2(self, chr)
end

return mob.init({
    interact = function(self, chr)
        quest1(self, chr)
    end
})
