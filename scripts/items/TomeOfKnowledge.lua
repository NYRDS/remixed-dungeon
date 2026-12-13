---
--- TomeOfKnowledge: +1 skill point AND +1 max skill points on read (Mike
--- ruling 2026-12-13, bd klsx: armor specials cost maxSp/2 - a bare point
--- above maxSp is dead weight, the questline reward must not be one).
--- Order matters: raise the cap first, then accumulate into it.
---
local RPD  = require "scripts/lib/commonClasses"
local item = require "scripts/lib/item"

return item.init{
    desc = function()
        return {
            image      = 1,
            imageFile  = "items/books.png",
            name       = "TomeOfKnowledge_Name",
            info       = "TomeOfKnowledge_Info",
            stackable  = true,
            upgradable = false,
            identified = true,
            price      = 100,
        }
    end,

    actions = function(self, item, hero)
        return { RPD.CommonActions.AC_READ }
    end,

    execute = function(self, item, hero, action)
        if action == RPD.CommonActions.AC_READ then
            if hero:hasBuff("Blindness") then
                RPD.GLog:w(RPD.textById("Codex_Blinded"), {})
                return
            end
            item:detach(hero:getBelongings().backpack)
            RPD.Sfx.SpellSprite:show(hero, RPD.Sfx.SpellSprite.MASTERY)
            hero:getSprite():emitter():burst(RPD.Sfx.Speck:factory(RPD.Sfx.Speck.MAGIC), 8)
            hero:showStatus(RPD.CharSprite.BLUE, "+ 1")
            RPD.playSound("snd_read")
            hero:spend(2)
            hero:setMaxSkillPoints(hero:getSkillPointsMax() + 1)
            hero:accumulateSkillPoints(1)
        end
    end,

    burn = function(self, item, cell)
        return nil
    end,
}
