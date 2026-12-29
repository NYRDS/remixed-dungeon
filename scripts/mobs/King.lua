--[[
  King (batch 17d-4, was actors/mobs/King.java).
  Dwarf king, City boss. While his army cap - which grows as he takes
  damage - allows more servants, he heads for the pedestals and raises
  undead city mobs there; the walk and the summoning live in the
  KingPedestal ai state (scripts/ai/KingPedestal). This script only
  decides when that state is worth entering, keeps the skeleton key and
  the armor kit in his belongings, and runs the boss yells.
]]
local RPD = require "scripts/lib/commonClasses"
local mob = require "scripts/lib/mob"
local kstate = require "scripts/ai/KingPedestal"

local QUEST_4 = "LibrarianQuest_4_Ritual"

-- bd ltfr: on the quest 4 fetch the beaten king may be spared - he yields
-- below 20% hp, offers the choice once, and a spared king turns into a
-- passive NPC who opens his personal archive right where he stands.
local function quest4FetchStage()
    local quest = require "scripts/lib/quest"
    local st = quest.state(QUEST_4)
    if st == nil or st.completed or st.failed then
        return false
    end
    return not st.spared
end

-- a free, object-free passable cell beside the king, then within 2 cells:
-- getEmptyCellNextTo alone comes up empty when the king yields in a doorway
-- or a corridor corner, and the archive was silently skipped
local function archiveCell(level, pos)
    local w = level:getWidth()
    for radius = 1, 2 do
        for dy = -radius, radius do
            for dx = -radius, radius do
                if math.max(math.abs(dx), math.abs(dy)) == radius then
                    local cell = pos + dx + dy * w
                    if cell >= 0 and cell < level:getLength()
                            and level:isPassable(cell)
                            and level:getTopLevelObject(cell) == nil
                            and RPD.Actor:findChar(cell) == nil then
                        return cell
                    end
                end
            end
        end
    end
    return -1
end

local function spareKing(self)
    local quest = require "scripts/lib/quest"
    local st = quest.state(QUEST_4)
    st.spared = true
    quest.state(QUEST_4, st)

    self:heal(self:ht(), self)
    self:setFraction(RPD.Fraction.NEUTRAL)
    RPD.setAi(self, "NpcDefault")

    -- the archive: one bookshelf beside the king
    local level = RPD.Dungeon.level
    local cell = archiveCell(level, self:getPos())
    if cell ~= -1 then
        level:putLevelObject("KingArchive", cell)
    end

    RPD.glogp(RPD.textById("King_Spared"))
    self:yell(RPD.textById("King_Info4"))
end

return mob.init{
    spawn = function(self, level)
        local bag = self:getBelongings()

        if not bag:getItem("SkeletonKey") then
            self:collect(RPD.item("SkeletonKey"))
        end

        if not bag:getItem("ArmorKit") then
            self:collect(RPD.item("ArmorKit"))
        end
    end,

    act = function(self)
        -- sleeping/passive king stays put; java also only retargeted to
        -- pedestals once he was up and moving (Wandering or Hunting)
        local tag = self:getState():getTag()
        if tag ~= "HUNTING" and tag ~= "WANDERING" then
            return
        end

        local data = mob.restoreData(self)
        data.targetPedestal = kstate.nearestPedestal(self, data)

        if kstate.canTryToSummon(self, data) then
            RPD.setAi(self, "KingPedestal")
        end
    end,

    -- the spare, as a script method: the spare dialog callback rides the
    -- same path (and /debug/mob_script can drive it headless). Script
    -- dispatch lands (module, mob, hero) - the mob is arg 1.
    spare = function(_, king)
        spareKing(king)
    end,

    damage = function(self, dmg, src)
        -- onDamage fires BEFORE the damage applies: the yield reads the
        -- post-hit hp
        if not quest4FetchStage() then
            return
        end
        local postHp = self:hp() - dmg
        if postHp <= 0 or postHp * 5 > self:ht() then
            return
        end

        local quest = require "scripts/lib/quest"
        local st = quest.state(QUEST_4)
        if st.offered then
            return
        end
        st.offered = true
        quest.state(QUEST_4, st)

        local npc = self
        RPD.chooseOption(function(index)
            if index == 0 then
                spareKing(npc)
            end
            -- index 1 (or closed dialog): the fight goes on
        end,
        npc:getName(),
        RPD.textById("King_SpareAsk"),
        RPD.textById("King_Spare_Yes"),
        RPD.textById("King_Spare_No"))
    end,

    die = function(self, cause)
        -- a king killed without the spare takes the book's whereabouts with
        -- him: the fetch can never complete, so the quest fails instead of
        -- hanging InProgress forever
        if quest4FetchStage() then
            local quest = require "scripts/lib/quest"
            local st = quest.state(QUEST_4)
            st.failed = true
            quest.state(QUEST_4, st)
            RPD.Journal:remove(RPD.textById("Journal_Librarian4"))
        end
        RPD.CharUtils:validateBossSlain("BOSS_SLAIN_4")
        self:yell(RPD.format("King_Info1", RPD.Nlg:formed(RPD.Dungeon.hero:getHeroClass():title())))
    end,

    notice = function(self)
        self:yell(RPD.textById("King_Info3"))
    end,
}
