---
--- WarriorArmor: class-armor data kind (was armor/WarriorArmor.java). The special action id and
--- equip gate live in the desc; the special itself is the doSpecial hook (scripts/lib/classArmorSpecials.lua).
---
local armor  = require "scripts/lib/armor"
local classArmorSpecials = require "scripts/lib/classArmorSpecials"

return armor.classInit(classArmorSpecials.leapArmor(5, "WARRIOR", false))
