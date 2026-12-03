---
--- KillOrder: "kill it" pet order - chase the designated enemy regardless
--- of vision, hand back to Hunting once the job is done or impossible
--- (was com.nyrds.pixeldungeon.ai.KillOrder.java).
---
local RPD = require "scripts/lib/commonClasses"
local ai = require "scripts/lib/ai"

local hunting = RPD.MobAi:getStateByTag("Hunting")

return ai.init({
    act = function(self, ai, me)
        local enemy = me:getEnemy()

        if enemy:invalid() or not enemy:isAlive() then
            me:setState(hunting)
        end

        me.enemySeen = true

        if me:canAttack(enemy) then
            me:doAttack(enemy)
        else
            if me.enemySeen then
                me:setTarget(enemy:getPos())
            end

            if not me:doStepTo(me:getTarget()) then
                me:setState(hunting)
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
