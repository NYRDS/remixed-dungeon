---
--- Table-driven factory for the fish item family (FriedFish/FrozenFish/
--- RawFish/RottenFish): items/food.png sprites with <id>_Name/_Info strings,
--- always stackable. The kind script passes its string id, sprite index,
--- optional price/defaultAction and its own hooks (actions/execute/onThrow/
--- burn/freeze/poison) - the fried/frozen/raw/rotten cross-references stay
--- in the kind scripts.
---
local item = require "scripts/lib/item"

local fish = {}

local HOOKS = { "actions", "execute", "onThrow", "burn", "freeze", "poison" }

function fish.kind(def)
    local desc = {
        image     = def.image,
        imageFile = "items/food.png",
        name      = def.id .. "_Name",
        info      = def.id .. "_Info",
        stackable = true,
    }
    if def.price then
        desc.price = def.price
    end
    if def.defaultAction then
        desc.defaultAction = def.defaultAction
    end

    local kind = {
        desc = function()
            return desc
        end,
    }
    for _, hook in ipairs(HOOKS) do
        if def[hook] then
            kind[hook] = def[hook]
        end
    end
    return item.init(kind)
end

return fish
