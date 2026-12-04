---
--- MailArmor: data armor kind (was armor/MailArmor.java / common/armor).
---
local RPD    = require "scripts/lib/commonClasses"
local armor  = require "scripts/lib/armor"

return armor.init{
    desc = function()
        return {
            tier      = 3,
            image     = 2,
        }
    end,
}
