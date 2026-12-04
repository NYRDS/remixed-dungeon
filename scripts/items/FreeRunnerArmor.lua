---
--- FreeRunnerArmor: class-armor data kind (was armor/FreeRunnerArmor.java). The special action id and
--- equip gate live in the desc; the special itself is the doSpecial hook (scripts/lib/classArmorSpecials.lua).
---
local armor  = require "scripts/lib/armor"
local classArmorSpecials = require "scripts/lib/classArmorSpecials"

return armor.classInit{
    desc = function()
        return {
            tier      = 6,
            image     = 9,
            upgradable = false,
            identified = true,
            price     = 0,
            specialAction = "RogueArmor_ACSpecial",
            gateClass = "FREERUNNER",
            hasHelmet = true,
        }
    end,
    doSpecial = function(self, item, user)
        classArmorSpecials.blink(item, user)
    end,
    cellSelected = function(self, item, user, action, cell)
        if cell == nil then
            return
        end
        classArmorSpecials.blinkTo(item, user, cell)
    end,
}
