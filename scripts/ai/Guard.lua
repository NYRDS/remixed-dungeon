---
--- Guard: "stay there" order - hold the post cell, scan for enemies,
--- engage only within LEASH steps of the post, return when the fight
--- leaves the leash. Post cell rides me.getTarget() (states are shared
--- singletons). Damage from chars within the leash redirects the guard's
--- attention (was com.nyrds.pixeldungeon.ai.Guard.java).
---
local RPD = require "scripts/lib/commonClasses"
local ai = require "scripts/lib/ai"

local LEASH = 2

local function post(me)
    local level = me:level()
    local target = me:getTarget()
    if level:cellValid(target) then
        return target
    end
    return me:getPos()
end

return ai.init({
    act = function(self, ai, me)
        local level = me:level()
        local postCell = post(me)

        local enemy = me:getEnemy()
        if enemy:invalid() or not enemy:isAlive() or me:friendly(enemy) then
            enemy = RPD.CharsList.DUMMY
            me:setEnemy(enemy)
        end

        me.enemySeen = enemy:valid() and me:isEnemyInFov()

        if not enemy:valid() then
            enemy = RPD.MobAi:chooseEnemy(me, 1)
            me:setEnemy(enemy)
            me.enemySeen = enemy:valid() and me:isEnemyInFov()
        end

        if me.isHumanoid and me:isHumanoid()
                and RPD.MobItemAi:tryUseItem(me, RPD.MobItemAi.Context.COMBAT) then
            return
        end

        -- fight what we can hit even if the hero can't see it; otherwise only
        -- engage enemies visible to the hero (pets share the hero's FoV)
        if enemy:valid() and (me.enemySeen or me:canAttack(enemy))
                and level:distance(me:getPos(), postCell) <= LEASH
                and level:distance(enemy:getPos(), postCell) <= LEASH then
            if me:canAttack(enemy) then
                me:doAttack(enemy)
            else
                me:doStepTo(enemy:getPos())
            end
            return
        end

        if me:getPos() ~= postCell then
            me:doStepTo(postCell)
            return
        end

        me:spend(1) -- Actor.TICK
    end,

    status = function(self, ai, me)
        return RPD.format("Mob_StaGuardStatus", me:getName())
    end,

    gotDamage = function(self, ai, me, src, dmg)
        -- DoT ticks, gas, traps (non-char src): keep guarding
        local attacker = RPD.CharUtils:sourceChar(src)
        if not attacker:valid() then
            return
        end

        if not me:friendly(attacker)
                and me:level():distance(attacker:getPos(), post(me)) <= LEASH then
            me:setEnemy(attacker)
        end
    end,
})
