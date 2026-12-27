--
-- User: mike
-- Date: 20.11.2017
-- Time: 0:11
-- This file is part of Remixed Pixel Dungeon.
--

local RPD = require "scripts/lib/commonClasses"

local trap = require "scripts/lib/trap"

return trap.init(function(cell, char, data)
    local hero = RPD.Dungeon.hero
    local belongings = hero:getBelongings()
    local level = RPD.Dungeon.level

    local notRemoveClass = data or " "

    local items = { "weapon", "armor", "leftHand", "ring1", "ring2" }

    local function removeItemFromHero(item)
        -- tostring(item) carries the java class name without the TeaVM
        -- reflection map (getClass is not exposed there - nil-call on web)
        if item and not ( string.len(notRemoveClass) > 0 and string.match(tostring(item), notRemoveClass) ) then
            item:removeItemFrom(hero)
            local cellToDrop = level:getEmptyCellNextTo(cell)

            if not level:cellValid(cellToDrop) then
                cellToDrop = cell
            end

            -- spriteless platforms (headless test bot) have no heap sprite -
            -- the item-drop bounce is purely visual, skip it there
            local heap = level:drop(item, cellToDrop)
            if heap ~= nil and heap.sprite ~= nil then
                heap.sprite:drop(cell)
            end
        end
    end

    for _, slot in pairs(items) do
        local item = belongings[slot]
        removeItemFromHero(item)
    end

    local itemsToRemove = {}

    for i = 0, belongings.backpack.items:size()-1 do
       table.insert(itemsToRemove,belongings.backpack.items:get(i))
    end

    for _,item in pairs(itemsToRemove) do
        removeItemFromHero(item)
    end
end)

