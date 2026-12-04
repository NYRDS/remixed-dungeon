---
--- ElfArmor: class-armor data kind (was armor/ElfArmor.java). The special action id and
--- equip gate live in the desc; the special itself is the doSpecial hook (scripts/lib/classArmorSpecials.lua).
---
local armor  = require "scripts/lib/armor"
local classArmorSpecials = require "scripts/lib/classArmorSpecials"

return armor.classInit{
    desc = function()
        return {
            tier      = 6,
            image     = 17,
            upgradable = false,
            identified = true,
            price     = 0,
            specialAction = "ElfArmor_ACSpecial",
            gateClass = "ELF",
            hasHelmet = true,
        }
    end,
    doSpecial = function(self, item, user)
        classArmorSpecials.regrowth(item, user)
    end,
}
