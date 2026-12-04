---
--- GothicArmor: data armor kind (was armor/GothicArmor.java / common/armor).
---
local RPD    = require "scripts/lib/commonClasses"
local armor  = require "scripts/lib/armor"

return armor.init{
    desc = function()
        return {
            tier      = 6,
            image     = 20,
        }
    end,
}
