---
--- ScaleArmor: data armor kind (was armor/ScaleArmor.java / common/armor).
---
local RPD    = require "scripts/lib/commonClasses"
local armor  = require "scripts/lib/armor"

return armor.init{
    desc = function()
        return {
            tier      = 4,
            image     = 3,
        }
    end,
}
