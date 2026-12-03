---
--- RunningAmok: amok buff behavior - attack the nearest char, friend or
--- foe, until the buff is gone (was com.nyrds.pixeldungeon.ai.RunningAmok.java).
---
local RPD = require "scripts/lib/commonClasses"
local ai = require "scripts/lib/ai"

local wandering = RPD.MobAi:getStateByTag("Wandering")

return ai.init({
    act = function(self, ai, me)
        if not me:hasBuff("Amok") then
            me:setState(wandering)
            return
        end

        me:setEnemy(RPD.MobAi:chooseNearestChar(me))

        me.enemySeen = me:isEnemyInFov()

        if me.enemySeen then
            me:setTarget(me:getEnemy():getPos())
        else
            me:setTarget(me:level():randomDestination())
        end

        if me:canAttack(me:getEnemy()) then
            me:doAttack(me:getEnemy())
        else
            me:doStepTo(me:getTarget())
        end
    end,

    -- amok hits everything, no revenge on top
    gotDamage = function(self, ai, me, src, dmg)
    end,

    status = function(self, ai, me)
        return RPD.format("Mob_StaAmokStatus", me:getName())
    end,
})
