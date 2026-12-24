--
-- This file is part of Remixed Pixel Dungeon.
--

local RPD = require "scripts/lib/commonClasses"
local fish = require "scripts/lib/fish"

return fish.kind{
    id    = "FrozenFish",
    image = 14,
    price = 15,
    onThrow = function(self, item, cell, thrower)
        local level = RPD.Dungeon.level

        if level.water[cell] then
            local mob = RPD.MobFactory:mobByName("Piranha")
            mob:setPos(cell)
            level:spawnMob(mob)
        else
            item:dropTo(cell)
        end
    end,
    burn   = function() return RPD.ItemFactory:itemByName("FriedFish") end,
}
