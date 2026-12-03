---
--- Hunting: close in and attack the current enemy; keeps the leash to the
--- owner for pets, lets humanoids use items mid-fight, drops to Wandering
--- when the chase is lost (was com.nyrds.pixeldungeon.ai.Hunting.java).
---
local RPD = require "scripts/lib/commonClasses"
local ai = require "scripts/lib/ai"

local wandering = RPD.MobAi:getStateByTag("Wandering")

return ai.init({
    act = function(self, ai, me)
        if RPD.MobAi:returnToOwnerIfTooFar(me, 6) then
            return
        end

        local enemy = me:getEnemy()

        if enemy:invalid() then
            enemy = RPD.MobAi:chooseEnemy(me, 1)
            me:setEnemy(enemy)
        end

        if me:friendly(enemy) then
            me:setState(wandering)
            return
        end

        if me.isHumanoid and me:isHumanoid()
                and RPD.MobItemAi:tryUseItem(me, RPD.MobItemAi.Context.COMBAT) then
            return
        end

        me.enemySeen = me:isEnemyInFov()

        if me.enemySeen and me:canAttack(enemy) then
            me:doAttack(enemy)
        else
            if me.enemySeen then
                me:setTarget(enemy:getPos())
            end

            if not me:doStepTo(me:getTarget()) then
                me:setTarget(me:level():randomDestination())
                me:setState(wandering)
            end
        end
    end,

    status = function(self, ai, me)
        if me:getEnemy():valid() then
            return RPD.format("Mob_StaHuntingStatus2", me:getName(), me:getEnemy():getName_objective())
        end
        return RPD.format("Mob_StaHuntingStatus", me:getName())
    end,

    gotDamage = function(self, ai, me, src, dmg)
        if not me:isEnemyInFov() then
            RPD.MobAi:seekRevenge(me, src)
        end
    end,
})
