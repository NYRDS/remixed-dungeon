---
--- ThiefFleeing: flee with the loot while the enemy is seen, rage into
--- Hunting when cornered (was com.nyrds.pixeldungeon.ai.ThiefFleeing.java).
--- Thieves/Bandits set this via RPD.setAi(me,"ThiefFleeing"); damage taken
--- while fleeing triggers the shared seekRevenge policy.
---
local RPD = require "scripts/lib/commonClasses"
local ai = require "scripts/lib/ai"

local hunting = RPD.MobAi:getStateByTag("Hunting")

return ai.init({
    act = function(self, ai, me)
        me.enemySeen = me:isEnemyInFov()
        if me.enemySeen then
            me:setTarget(me:getEnemy():getPos())
        end

        if not me:doStepFrom(me:getTarget()) then
            me:showStatus(RPD.CharSprite.NEGATIVE, RPD.Mob.TXT_RAGE)
            me:setState(hunting)
        end
    end,

    status = function(self, ai, me)
        local enemy = me:getEnemy()
        if enemy:valid() then
            return RPD.format("Mob_StaFleeingStatus2", me:getName(), enemy:getName_objective())
        end
        return RPD.format("Mob_StaFleeingStatus", me:getName())
    end,

    gotDamage = function(self, ai, me, src, dmg)
        RPD.MobAi:seekRevenge(me, src)
    end,
})
