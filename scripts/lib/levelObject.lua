--
-- User: mike
-- Date: 28.05.2018
-- Time: 22:35
-- This file is part of Remixed Pixel Dungeon.
--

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


function object.defaultDesc()
    return {
    }
end

function object.objectDesc(self, thisItem)
    return kindMixin.mergeDesc(self, object.defaultDesc(thisItem), self:desc(thisItem))
end

function object.desc(self, item)
    return item.defaultDesc()
end

object.init = function(desc)
    setmetatable(desc, object)
    return desc
end

return object