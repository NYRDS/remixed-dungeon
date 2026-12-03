---
--- Horrified: flee from the terror source while the Terror buff lasts;
--- terror damage recovery wakes the mob back up (was ai/Horrified.java).
---
local RPD = require "scripts/lib/commonClasses"
local ai = require "scripts/lib/ai"

return ai.init({
    act = function(self, ai, me)
        if not me:hasBuff("Terror") then
            me:showStatus(RPD.CharSprite.NEGATIVE, RPD.Mob.TXT_RAGE)
            me:setState(RPD.MobAi:getStateByTag("Hunting"))
            return
        end

        local terror = me:buff("Terror")
        local sourceOfFear = RPD.CharUtils:sourceChar(terror:getSource())
        if not sourceOfFear:valid() then
            sourceOfFear = me:getNearestEnemy()
        end

        me:doStepFrom(sourceOfFear:getPos())
    end,

    gotDamage = function(self, ai, me, src, dmg)
        RPD.CharUtils:terrorRecover(me)
    end,

    status = function(self, ai, me)
        if me:hasBuff("Terror") then
            local terror = me:buff("Terror")
            local src = RPD.CharUtils:sourceChar(terror:getSource())
            if src:valid() then
                return RPD.format("Mob_StaTerrorStatus2", me:getName(), src:getName_objective())
            end
        end

        return RPD.format("Mob_StaTerrorStatus", me:getName())
    end,
})
