---
--- WitchdoctorArmor: class-armor data kind (was armor/WitchdoctorArmor.java). The special action id and
--- equip gate live in the desc; the special itself is the framework flag.
---
local armor  = require "scripts/lib/armor"

return armor.classInit{
    desc = function()
        return {
            tier      = 6,
            image     = 27,
            upgradable = false,
            identified = true,
            price     = 0,
            special   = "GnollArmor_ACSpecial",
            gateClass = "GNOLL",
            gnollSpecial = true,
            hasHelmet = true,
            coverHair = true,
            coverFacialHair = true,
        }
    end,
}
