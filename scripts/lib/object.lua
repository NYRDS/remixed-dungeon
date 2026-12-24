---
--- This file is part of Remixed Pixel Dungeon.
--- Created by mike.
--- DateTime: 9/25/21 7:35 PM
---


local RPD = require "scripts/lib/commonClasses"
local util = require "scripts/lib/util"

local object = {}

object.__index = object

-- shared per-kind data quartet + desc overlay (scripts/lib/kindMixin.lua)
local kindMixin = require "scripts/lib/kindMixin"

object.saveData = kindMixin.saveData
object.loadData = kindMixin.loadData
object.storeData = kindMixin.storeData
object.restoreData = kindMixin.restoreData

function object.actions(self, object, hero)
    return {}
end

function object.burn(self, object, cell)
    return object
end

function object.freeze(self, object, cell)
    return object
end

function object.interact(self, object, char)
    return object
end


function object.defaultDesc()
    return {
        image         = 0,
        imageFile     = "levelObjects/objects.png",
        name          = "smth",
        info          = "smth",
    }
end

function object.objectDesc(self,thisobject)
    return kindMixin.mergeDesc(self, object.defaultDesc(thisobject), self:desc(thisobject))
end

function object.desc(self, object)
    return object.defaultDesc()
end

object.init = function(desc)
    setmetatable(desc, object)
    return desc
end

return object