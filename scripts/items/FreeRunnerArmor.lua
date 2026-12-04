---
--- FreeRunnerArmor: class-armor data kind (was armor/FreeRunnerArmor.java). The special action id and
--- equip gate live in the desc; the special itself is the framework flag.
---
local armor  = require "scripts/lib/armor"

return armor.classInit{
    desc = function()
        return {
            tier      = 6,
            image     = 9,
            upgradable = false,
            identified = true,
            price     = 0,
            special   = "RogueArmor_ACSpecial",
            gateClass = "FREERUNNER",
            teleporter = true,
            hasHelmet = true,
        }
    end,
}
