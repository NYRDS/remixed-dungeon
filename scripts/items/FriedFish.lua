--
-- This file is part of Remixed Pixel Dungeon.
--

local RPD = require "scripts/lib/commonClasses"
local fish = require "scripts/lib/fish"

return fish.kind{
    id            = "FriedFish",
    image         = 13,
    price         = 30,
    defaultAction = "Food_ACEat",
    actions = function() return {RPD.Actions.eat} end,
    execute = function(self, item, hero, action)
        if action == RPD.Actions.eat then
            hero:eat(item,RPD.BuffFactory.HUNGER_STARVING,"FriedFish_Taste")
        end
    end,
    poison = function() return RPD.ItemFactory:itemByName("RottenFish") end
}
