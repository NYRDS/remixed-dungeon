---
--- Fleeing: retreat from the enemy while it is seen; humanoids get a
--- chance to drink/throw something on the way out. Damage taken triggers
--- the shared seekRevenge policy (was com.nyrds.pixeldungeon.ai.Fleeing.java).
---
local RPD = require "scripts/lib/commonClasses"
local ai = require "scripts/lib/ai"

local function tryUseItem(me)
    if me.isHumanoid and me:isHumanoid() then
        return RPD.MobItemAi:tryUseItem(me, RPD.MobItemAi.Context.FLEEING)
    end
    return false
end

return ai.init({
    act = function(self, ai, me)
        if tryUseItem(me) then
            return
        end

        me.enemySeen = me:isEnemyInFov()
        if me.enemySeen then
            me:setTarget(me:getEnemy():getPos())
        end

        me:doStepFrom(me:getTarget())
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
