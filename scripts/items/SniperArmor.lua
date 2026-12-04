---
--- SniperArmor: class-armor data kind (was armor/SniperArmor.java). The special action id and
--- equip gate live in the desc; the special itself is the doSpecial hook (scripts/lib/classArmorSpecials.lua).
---
local armor  = require "scripts/lib/armor"
local classArmorSpecials = require "scripts/lib/classArmorSpecials"

return armor.classInit{
    desc = function()
        return {
            tier      = 6,
            image     = 15,
            upgradable = false,
            identified = true,
            price     = 0,
            specialAction = "HuntressArmor_ACSpecial",
            gateClass = "SNIPER",
            hasHelmet = true,
        }
    end,
    doSpecial = function(self, item, user)
        classArmorSpecials.volley(item, user)
    end,
}
