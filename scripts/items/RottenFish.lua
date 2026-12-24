--
-- This file is part of Remixed Pixel Dungeon.
--

local RPD = require "scripts/lib/commonClasses"
local fish = require "scripts/lib/fish"

return fish.kind{
    id    = "RottenFish",
    image = 15,
    actions = function() return {RPD.Actions.eat} end,
    execute = function(self, item, hero, action)
        if action == RPD.Actions.eat then
            RPD.affectBuff(hero,RPD.Buffs.Poison,2*math.random(1, hero:lvl()))
            hero:eat(item,RPD.BuffFactory.HUNGER_HUNGRY / 4,"RottenFish_Taste")
        end
    end
}
