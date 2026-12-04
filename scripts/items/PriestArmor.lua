---
--- PriestArmor: class-armor data kind (was armor/PriestArmor.java). The special action id,
--- equip gate and visual flags live in the desc; the special itself is the
--- doSpecial hook below (shared implementation: classArmorSpecials.lua).
---
local RPD    = require "scripts/lib/commonClasses"
local armor  = require "scripts/lib/armor"
local classArmorSpecials = require "scripts/lib/classArmorSpecials"

return armor.classInit{
    desc = function()
        return {
            tier      = 6,
            image     = 34,
            upgradable = false,
            identified = true,
            price     = 0,
            specialAction = "PriestArmor_ACSpecial",
            gateClass = "PRIEST",
        }
    end,
    doSpecial = function(self, item, user)
        classArmorSpecials.blast(item, user)
    end,
}
