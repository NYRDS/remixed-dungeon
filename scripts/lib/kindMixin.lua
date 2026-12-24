---
--- Shared per-kind save-data and desc-merge machinery of the kind-script
--- libs (item/levelObject/object/plant/buff): the data quartet over
--- self.data and the desc-overlay used by the *Desc constructors. Each lib
--- assigns these onto its own table and keeps its own defaultDesc/init.
--- (mob.lua keeps its own storeData/restoreData - they back onto the
--- knownMobs weak-key cache, not self.data; weapon.lua inherits item.lua's
--- via setmetatable.)
---
local RPD = require "scripts/lib/commonClasses"

local kindMixin = {}

function kindMixin.saveData(self)
    return RPD.saveEncode(self.data or {})
end

function kindMixin.loadData(self, _, str)
    local data = RPD.saveDecode(str)
    self.data = data or {}
end

function kindMixin.storeData(self, data)
    self.data = data or {}
end

function kindMixin.restoreData(self)
    return self.data or {}
end

--- *Desc body shared by item.itemDesc / object.objectDesc /
--- levelObject.objectDesc: overlay the kind's desc() onto a fresh defaults
--- table, mark artifacts, and capture desc.data as the instance data.
function kindMixin.mergeDesc(self, defaults, own)
    if own.isArtifact then
        own.equipable = "artifact"
    end

    self.data = own.data or {}

    for k, v in pairs(own) do
        defaults[k] = v
    end

    return defaults
end

return kindMixin
