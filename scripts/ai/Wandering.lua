---
--- Wandering: roam toward the current target, scan for enemies at normal
--- attention, engage on sight; pets drift back to their owner when too far
--- (was com.nyrds.pixeldungeon.ai.Wandering.java).
---
local RPD = require "scripts/lib/commonClasses"
local ai = require "scripts/lib/ai"

return ai.init({
    act = function(self, ai, me)
        if RPD.MobAi:returnToOwnerIfTooFar(me, 2) then
            return
        end

        local enemy = RPD.MobAi:chooseEnemy(me, 1)
        me:setEnemy(enemy)

        if me.isHumanoid and me:isHumanoid()
                and RPD.MobItemAi:tryUseItem(me, RPD.MobItemAi.Context.IDLE) then
            return
        end

        if me:isEnemyInFov() then
            RPD.MobAi:huntEnemy(me)
        else

            me.enemySeen = false

            if not me:doStepTo(me:getTarget()) then
                me:setTarget(me:level():randomDestination())
            end
        end
    end,

    status = function(self, ai, me)
        return RPD.format("Mob_StaWanderingStatus", me:getName())
    end,

    gotDamage = function(self, ai, me, src, dmg)
        RPD.MobAi:seekRevenge(me, src)
    end,
})
