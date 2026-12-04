---
--- WitchdoctorArmor: class-armor data kind (was armor/WitchdoctorArmor.java). The special action id and
--- equip gate live in the desc; the special itself is the doSpecial hook (scripts/lib/classArmorSpecials.lua).
---
local armor  = require "scripts/lib/armor"
local classArmorSpecials = require "scripts/lib/classArmorSpecials"

return armor.classInit{
    desc = function()
        return {
            tier      = 6,
            image     = 27,
            upgradable = false,
            identified = true,
            price     = 0,
            specialAction = "GnollArmor_ACSpecial",
            gateClass = "GNOLL",
            hasHelmet = true,
            coverHair = true,
            coverFacialHair = true,
        }
    end,
    doSpecial = function(self, item, user)
        classArmorSpecials.domination(item, user)
    end,
}
