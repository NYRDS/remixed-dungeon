--
-- This file is part of Remixed Pixel Dungeon.
--

local RPD = require "scripts/lib/commonClasses"
local fish = require "scripts/lib/fish"

return fish.kind{
    id            = "RawFish",
    image         = 12,
    price         = 7,
    defaultAction = "Food_ACEat",
    actions = function() return {RPD.Actions.eat} end,
    execute = function(self, item, hero, action)
        if action == RPD.Actions.eat then
            RPD.affectBuff(hero, RPD.Buffs.Poison,2*math.random(1, hero:lvl()))
            hero:eat(item,RPD.BuffFactory.HUNGER_HUNGRY,"RawFish_Taste")
        end
    end,
    burn   = function() return RPD.ItemFactory:itemByName("FriedFish") end,
    freeze = function() return RPD.ItemFactory:itemByName("FrozenFish") end,
    poison = function() return RPD.ItemFactory:itemByName("RottenFish") end
}
