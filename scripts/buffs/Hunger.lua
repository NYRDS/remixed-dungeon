---
--- Hunger: the last framework-registered buff, now a plain script buff kind
--- (was actors/buffs/Hunger.java). The model (thresholds, tick damage,
--- satiety ring interplay, class modifiers) lives here for hunger-model mods;
--- java reads it through CustomBuff's satisfy/isHungry/isStarving/
--- getHungerLevel bridge. Thresholds are BuffFactory.HUNGER_HUNGRY/
--- HUNGER_STARVING so java and lua share one source.
---
local RPD = require "scripts/lib/commonClasses"
local buff = require "scripts/lib/buff"

local STEP     = 10
local HUNGRY   = RPD.BuffFactory.HUNGER_HUNGRY
local STARVING = RPD.BuffFactory.HUNGER_STARVING

-- hungerLevel rides the module instance's data table (saveData/loadData
-- serpent-persist it); the `buff` param is the java CustomBuff object and
-- carries no lua fields, so the data must go through `self`
local function hungerLevel(self)
    return (self.data and self.data.hungerLevel) or 0
end

local function setHungerLevel(self, level)
    self.data = self.data or {}
    self.data.hungerLevel = math.max(0, math.min(level, STARVING))
end

return buff.init{
    desc = function()
        return {
            icon          = 0, -- dynamic: none below HUNGRY, then HUNGER/STARVATION
            name          = "HungerBuff_Name1",
            info          = "HungerBuff_Info1",
            data          = { hungerLevel = 0 },
        }
    end,

    -- java Hunger.attachTo: never stack a second hunger on the same char
    attachTo = function(self, buff, target)
        return not target:hasBuff("Hunger")
    end,

    icon = function(self, buff)
        local lvl = hungerLevel(self)
        if lvl < HUNGRY then
            return RPD.BuffIndicator.NONE
        elseif lvl < STARVING then
            return RPD.BuffIndicator.HUNGER
        end
        return RPD.BuffIndicator.STARVATION
    end,

    name = function(self, buff)
        if hungerLevel(self) < STARVING then
            return "HungerBuff_Name1"
        end
        return "HungerBuff_Name2"
    end,

    info = function(self, buff)
        if hungerLevel(self) < STARVING then
            return "HungerBuff_Info1"
        end
        return "HungerBuff_Info2"
    end,

    satisfy = function(self, buff, energy)
        setHungerLevel(self, hungerLevel(self) - energy)
        buff.target:buffsUpdated()
    end,

    isHungry = function(self, buff)
        return hungerLevel(self) >= HUNGRY
    end,

    isStarving = function(self, buff)
        return hungerLevel(self) >= STARVING
    end,

    getHungerLevel = function(self, buff)
        return hungerLevel(self)
    end,

    act = function(self, buff)
        local target = buff.target
        if not target:isAlive() then
            buff:deactivateActor()
            return
        end

        local difficulty = RPD.GameLoop:getDifficulty()

        if not target:level():isSafe() and hungerLevel(self) >= STARVING then

            if RPD.Random:Float() < 0.3 and (target:hp() > 1 or not target.paralysed) then

                if target == RPD.Dungeon.hero then
                    local vars = RPD.StringsManager:getVars("Hunger_Starving")
                    RPD.glogn(vars[target:getGender() + 1])
                end

                if difficulty >= 3 then
                    target:damage(math.max(target:effectiveSTR() - 10, 1), buff)
                else
                    target:damage(1, buff)
                end
            end

            if difficulty >= 3 then
                if RPD.Random:Float() < 0.01 then
                    RPD.Buffs.Buff:prolong(target, "Weakness",
                        RPD.CharUtils:durationFactor(target) * 40)
                end

                if RPD.Random:Float() < 0.01 then
                    RPD.Buffs.Buff:prolong(target, "Vertigo",
                        RPD.CharUtils:durationFactor(target) * 10)
                end
            end

        else

            local bonus = target:buffLevel("artifactBuffSatiety")

            local delta = math.max(STEP - bonus, 1)

            delta = delta * RPD.GameLoop:getDifficultyFactor() / 1.5

            if target:level():isSafe() then
                delta = 0
            end

            local newLevel = hungerLevel(self) + delta

            if target == RPD.Dungeon.hero then
                local statusUpdated = false
                if newLevel >= STARVING then
                    local vars = RPD.StringsManager:getVars("Hunger_Starving")
                    RPD.glogn(vars[target:getGender() + 1])
                    statusUpdated = true
                elseif newLevel >= HUNGRY and hungerLevel(self) < HUNGRY then
                    local vars = RPD.StringsManager:getVars("Hunger_Hungry")
                    RPD.glogw(vars[target:getGender() + 1])
                    statusUpdated = true
                end

                setHungerLevel(self, newLevel)

                if statusUpdated then
                    target:buffsUpdated()
                end
            end

        end

        local step = STEP
        if target:getHeroClass():getEntityKind() == "ROGUE" then
            step = STEP * 1.2
        end
        if target:hasBuff("Shadows") then
            step = step * 1.5
        end
        if RPD.Dungeon:realtime() then
            step = step * 10
        end

        buff:spend(step)
    end,

    onHeroDeath = function(self, buff)
        RPD.Badges:validateDeathFromHunger()
        RPD.Dungeon:fail(RPD.JavaUtils:format(
            RPD.ResultDescriptions:getDescription(RPD.ResultReason.HUNGER), { RPD.Dungeon.depth }))
        RPD.glogn(RPD.textById("Hunger_Death"))
    end,
}
