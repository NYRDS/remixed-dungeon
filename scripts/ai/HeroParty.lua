---
--- HeroParty: aiMode party hero (Hero.setAiMode) - fight hostiles in sight
--- like Hunting does, otherwise stay close to the active hero. The chase is
--- leashed: further than LEASH steps from the active hero the fight is
--- dropped and the hero returns to the party.
---
local RPD = require "scripts/lib/commonClasses"
local ai = require "scripts/lib/ai"

local LEASH = 4   -- max chase distance from the active hero
local FOLLOW = 2  -- start following when further than this

local function activeHero(me)
    local hero = RPD.Dungeon.hero
    if hero:valid() and hero:getId() ~= me:getId() and hero:isAlive() then
        return hero
    end
    return nil
end

return ai.init({
    act = function(self, ai, me)
        local hero = activeHero(me)
        if hero == nil then
            return -- alone or the party is gone: idle turn
        end

        local level = me:level()
        local dist = level:distance(me:getPos(), hero:getPos())

        if dist > LEASH then
            me:setEnemy(RPD.CharsList.DUMMY)
            me:doStepTo(hero:getPos())
            return
        end

        local enemy = me:getEnemy()
        if enemy:invalid() or not enemy:isAlive() or me:friendly(enemy) then
            enemy = RPD.MobAi:chooseEnemy(me, 1)
            me:setEnemy(enemy)
        end

        me.enemySeen = enemy:valid() and me:isEnemyInFov()

        if me.enemySeen then
            if me:canAttack(enemy) then
                me:doAttack(enemy)
            else
                me:setTarget(enemy:getPos())
                if not me:doStepTo(me:getTarget()) then
                    -- way to the enemy is blocked: fall back to the party
                    me:setEnemy(RPD.CharsList.DUMMY)
                    me:doStepTo(hero:getPos())
                end
            end
            return
        end

        if dist > FOLLOW then
            me:doStepTo(hero:getPos())
        end
        -- adjacent to the active hero and nothing in sight: idle turn
    end,

    status = function(self, ai, me)
        return RPD.format("Mob_StaHeroPartyStatus", me:getName())
    end,

    gotDamage = function(self, ai, me, src, dmg)
        if not me:isEnemyInFov() then
            RPD.MobAi:seekRevenge(me, src)
        end
    end,
})
