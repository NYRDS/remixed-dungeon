---
--- PlateArmor: data armor kind (was armor/PlateArmor.java / common/armor).
---
local RPD    = require "scripts/lib/commonClasses"
local armor  = require "scripts/lib/armor"

return armor.init{
    desc = function()
        return {
            tier      = 5,
            image     = 4,
        }
    end,
}
