---
--- BookOfTheRitual: the dwarven battle ritual, quest 4's prize (bd ltfr).
--- Fireproof, cursed, not equippable. Reading it kills a living hero -
--- Mike ruling 2026-12-13: a 10% survival roll for sp>4 magic classes =
--- survive at 1 HP, teleported to the surface (town). Lich heroes do not
--- die: the book returns to their necromancer (read: +1 str, consumed,
--- quest fails); a Lich wearing the Rat King Crown on the dwarven floor
--- becomes the Rat King - everyone else on the floor dies, quest fails.
---
local RPD  = require "scripts/lib/commonClasses"
local item = require "scripts/lib/item"

local QUEST_4  = "LibrarianQuest_4_Ritual"
local ROLL     = 0.10
local MIN_SP   = 3   -- the book refuses weaker minds
local SURVIVE_SP = 4

-- magic classes qualify for the survival roll
local MAGIC_CLASSES = { MAGE = true, PRIEST = true, NECROMANCER = true }

local function wearingCrown(hero)
    for _, slot in ipairs({ "ARTIFACT", "LEFT_ARTIFACT" }) do
        local worn = hero:getItemFromSlot(slot)
        if worn ~= nil and worn:valid() and worn:getEntityKind() == "RatKingCrown" then
            return true
        end
    end
    return false
end

local function markQuestFailed()
    local quest = require "scripts/lib/quest"
    local state = quest.state(QUEST_4)
    if state ~= nil then
        state.failed = true
        quest.state(QUEST_4, state)
        RPD.Journal:remove(RPD.textById("Journal_Librarian4"))
    end
end

return item.init{
    desc = function()
        return {
            image      = 6,
            imageFile  = "items/books.png",
            name       = "BookOfTheRitual_Name",
            info       = "BookOfTheRitual_Info",
            upgradable = false,
            identified = true,
            cursed     = true,
            price      = 500,
        }
    end,

    actions = function(self, item, hero)
        if hero:getSkillPoints() > MIN_SP then
            return { RPD.CommonActions.AC_READ }
        end
        return {}
    end,

    execute = function(self, item, hero, action)
        if action ~= RPD.CommonActions.AC_READ then
            return
        end
        if hero:hasBuff("Blindness") then
            RPD.GLog:w(RPD.textById("Codex_Blinded"), {})
            return
        end

        local quest = require "scripts/lib/quest"

        -- a Lich reads differently: no death, the book goes back to the
        -- necromancer (+1 str); the crown on the dwarven floor is worse
        if hero:getSubClass():name() == "LICH" then
            if RPD.Dungeon.depth == 20 and wearingCrown(hero) then
                -- RAT KING: everyone on the floor dies, the quest fails
                RPD.glogw(RPD.textById("BookOfTheRitual_RatKing"))
                RPD.playSound("snd_cursed")
                local mobs = RPD.Dungeon.level:getMobs()
                for _, mob in pairs(mobs) do
                    if mob ~= nil and mob:valid() and mob:hp() > 0 then
                        mob:damage(mob:hp(), mob)
                    end
                end
                markQuestFailed()
            else
                RPD.glogw(RPD.textById("BookOfTheRitual_Lich"))
                hero:STR(hero:STR() + 1)
                hero:showStatus(RPD.CharSprite.POSITIVE, "+ 1")
                markQuestFailed()
            end
            item:detach(hero:getBelongings().backpack)
            hero:spend(2)
            return
        end

        -- a living hero: 10% survival for sp>4 magic classes - survive at
        -- 1 HP, teleported to the surface (town)
        local cls = hero:getHeroClass():getEntityKind()
        local survives = hero:getSkillPoints() > SURVIVE_SP
            and MAGIC_CLASSES[cls]
            and math.random() < ROLL

        item:detach(hero:getBelongings().backpack)
        hero:spend(2)

        if survives then
            RPD.glogw(RPD.textById("BookOfTheRitual_Survived"))
            RPD.Sfx.SpellSprite:show(hero, RPD.Sfx.SpellSprite.MASTERY)
            hero:hp(1)
            RPD.PortalHelper:travelHero(hero, RPD.newPosition("town_2", 29, 23))
            return
        end

        RPD.playSound("snd_cursed")
        hero:damage(hero:hp(), hero)
    end,

    burn = function(self, item, cell)
        return nil
    end,
}
