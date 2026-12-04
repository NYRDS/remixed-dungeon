---
--- GladiatorArmor: class-armor data kind (was armor/GladiatorArmor.java). The special action id and
--- equip gate live in the desc; the special itself is the doSpecial hook (scripts/lib/classArmorSpecials.lua).
---
local armor  = require "scripts/lib/armor"
local classArmorSpecials = require "scripts/lib/classArmorSpecials"

return armor.classInit{
    desc = function()
        return {
            tier      = 6,
            image     = 7,
            upgradable = false,
            identified = true,
            price     = 0,
            specialAction = "WarriorArmor_ACSpecial",
            gateClass = "GLADIATOR",
            hasHelmet = true,
            coverHair = true,
            name      = "WarriorArmor_Name",
        }
    end,
    doSpecial = function(self, item, user)
        classArmorSpecials.leap(item, user)
    end,
    cellSelected = function(self, item, user, action, cell)
        if cell == nil then
            return
        end
        classArmorSpecials.leapTo(item, user, cell)
    end,
    leapLanded = function(self, item, user, dest, origin)
        classArmorSpecials.leapShock(user, origin)
    end,
}
