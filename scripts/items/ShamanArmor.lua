---
--- ShamanArmor: class-armor data kind (was armor/ShamanArmor.java). The special action id and
--- equip gate live in the desc; the special itself is the framework flag.
---
local armor  = require "scripts/lib/armor"

return armor.classInit{
    desc = function()
        return {
            tier      = 6,
            image     = 19,
            upgradable = false,
            identified = true,
            price     = 0,
            special   = "ElfArmor_ACSpecial",
            gateClass = "SHAMAN",
            elfSpecial = true,
            hasHelmet = true,
            coverHair = true,
        }
    end,
}
