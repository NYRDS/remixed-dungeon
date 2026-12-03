---
--- ControlledAi: a pet being steered by its owner - executes the injected
--- Move/Attack action, parks back into Sleeping when the owner releases
--- control or the order completes (was com.nyrds.pixeldungeon.ai.ControlledAi.java).
---
local RPD = require "scripts/lib/commonClasses"
local ai = require "scripts/lib/ai"

return ai.init({
    act = function(self, ai, me)
        local owner = me:getOwner()
        local curAction = me:getCurAction()

        if curAction ~= nil then

            local dst = curAction.dst

            if dst == owner:getPos() then
                owner:setControlTarget(owner)
                RPD.Dungeon:observe()
                me:setState(RPD.MobAi:getStateByTag("Sleeping"))
                return
            end

            local actionClass = curAction:getClass():getSimpleName()

            if actionClass == "Move" then
                if me:getPos() ~= dst then
                    if me:doStepTo(dst) then
                        RPD.Dungeon:observe()
                    else
                        me:setCurAction(nil)
                    end
                    return
                end

            elseif actionClass == "Attack" then
                local target = curAction.target

                if not target:isAlive() then
                    me:setCurAction(nil)
                    return
                end

                if me:canAttack(target) then
                    me:doAttack(target)
                    me:setCurAction(nil)
                else
                    me:setTarget(me:getEnemy():getPos())
                    if not me:doStepTo(me:getTarget()) then
                        me:setCurAction(nil)
                    end

                end
                return
            end
        end

        me:spend(1) -- Actor.TICK
        me:setCurAction(nil)
    end,

    gotDamage = function(self, ai, me, src, dmg)
    end,

    onDie = function(self, ai, me)
        local owner = me:getOwner()
        owner:setControlTarget(owner)
        RPD.Dungeon:observe()
    end,

    status = function(self, ai, me)
        return RPD.format("Mob_StaControlledStatus", me:name())
    end,
})
