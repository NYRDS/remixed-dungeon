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

-- the hero the local client is playing (dc127471c deleted this by accident
-- when adding stepTo - every act was a nil-call error, silently swallowed by
-- MobAi.actGuarded). MP note (vlzi step 4): this must become the party's
-- controlled hero by id (game state), not Dungeon.hero - which client is
-- looking must never steer the simulation.
local function activeHero(me)
    local hero = RPD.Dungeon.hero
    if hero:valid() and hero:getId() ~= me:getId() and hero:isAlive() then
        return hero
    end
    return nil
end

-- NOT Char.doStepTo: it pays the step time itself and Hero.getCloser pays it
-- again (the player-hero convention), so a hero stepping through doStepTo
-- moved at half speed - one step per two turns. getCloser alone is the whole
-- step. A refused step costs nothing here: the act then changes no time and
-- the same state, so runAiStateAct idles the turn (TICK)
local function stepTo(me, cell)
    return me:level():cellValid(cell) and me:getCloser(cell) == true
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
            -- self-defense on the way back: an adjacent attacker is struck,
            -- but never chased beyond the leash (the chase is dropped)
            local enemy = me:getEnemy()
            if enemy:invalid() or not enemy:isAlive() or me:friendly(enemy) then
                enemy = RPD.MobAi:chooseEnemy(me, 1)
                me:setEnemy(enemy)
            end
            if enemy:valid() and me:canAttack(enemy) then
                me:doAttack(enemy)
                return
            end
            me:setEnemy(RPD.CharsList.DUMMY)
            stepTo(me, hero:getPos())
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
                if not stepTo(me, me:getTarget()) then
                    -- way to the enemy is blocked: fall back to the party
                    me:setEnemy(RPD.CharsList.DUMMY)
                    stepTo(me, hero:getPos())
                end
            end
            return
        end

        if dist > FOLLOW then
            stepTo(me, hero:getPos())
        end
        -- adjacent to the active hero and nothing in sight: idle turn
    end,

    status = function(self, ai, me)
        return RPD.format("Mob_StaHeroPartyStatus", me:getName())
    end,

    gotDamage = function(self, ai, me, src, dmg)
        -- Remember the attacker WITHOUT leaving the state: seekRevenge does
        -- setState(Hunting/Wandering), which ejects the hero from HeroParty
        -- forever (Wandering never returns). act() fights whatever enemy is
        -- set/in sight - this only seeds it. Non-char sources (gas, traps)
        -- have no isAlive; out-of-fov attackers are dropped by act() later.
        if src == nil or src == me then
            return
        end
        local ok, alive = pcall(function() return src:isAlive() end)
        if ok and alive and not me:friendly(src) then
            me:setEnemy(src)
        end
    end,
})
