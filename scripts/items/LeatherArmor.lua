---
--- LeatherArmor: data armor kind (was armor/LeatherArmor.java / common/armor).
---
local RPD    = require "scripts/lib/commonClasses"
local armor  = require "scripts/lib/armor"

return armor.init{
    desc = function()
        return {
            tier      = 2,
            image     = 1,
        }
    end,
}
