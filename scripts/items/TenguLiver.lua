--
-- User: mike
-- Date: 26.05.2018
-- Time: 21:32
-- This file is part of Remixed Pixel Dungeon.
--

local RPD = require "scripts/lib/commonClasses"

local item = require "scripts/lib/item"
local chooseWay = require "scripts/lib/chooseWay"

return item.init{
    desc  = function ()
        return {
            image     = 1,
            imageFile = "items/mastery_items.png",
            name      = "TenguLiver_Name",
            info      = "TenguLiver_Info",
            defaultAction = "Food_ACEat",
            price         = 0
        }
    end,

    actions = function() return {RPD.Actions.eat} end,

    execute = function(self, item, hero, action)
        if action == RPD.Actions.eat then
            local ways = hero:getHeroClass():getSubClasses()
            chooseWay.show(hero, item, hero:getSubClassByName(ways:get(0)), hero:getSubClassByName(ways:get(1)))
        end
    end,

    onPickUp = function(self, item, chr)
        RPD.Badges:validateMastery(chr:getHeroClass())
    end
}
