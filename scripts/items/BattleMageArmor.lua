---
--- BattleMageArmor: class-armor data kind (was armor/BattleMageArmor.java). The special action id and
--- equip gate live in the desc; the special itself is the doSpecial hook (scripts/lib/classArmorSpecials.lua).
---
local armor = require "scripts/lib/armor"
local classArmorSpecials = require "scripts/lib/classArmorSpecials"

return armor.classInit{
    desc = function()
        return {
            tier      = 6,
            image     = 12,
            upgradable = false,
            identified = true,
            price     = 0,
            specialAction = "MageArmor_ACSpecial",
            gateClass = "BATTLEMAGE",
            hasCollar = true,
        }
    end,
    doSpecial = function(self, item, user)
        classArmorSpecials.mage(item, user)
    end,
}
