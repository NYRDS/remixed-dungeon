---
--- Shared wrapper for data armors: the armor / class-armor families of
--- EquipableItem (kind-parameterized java) read the desc table once per
--- kind and dispatch the optional hooks.
--- self = the per-kind script table, item = the armor instance.
---
--- Armor desc -> { tier, image, imageFile, hasHelmet, hasCollar, coverHair,
---     coverFacialHair, drBonus, visualName, price, upgradable, identified,
---     noAsh, STR, DR, special, gateClass, gateSub }
--- hooks (all optional): defenceProc, effectiveDr, visualName, afterEquip,
---     beforeUnequip, charDied, saveData/loadData/loadLegacy
---
--- Class-armor desc adds: special (action id), STR, DR and the special
--- dispatch flags (mageSpecial/huntressSpecial/elfSpecial/gnollSpecial/
--- priestSpecial/leaper/teleporter) routed to the java bridges; a doSpecial
--- hook overrides them all.
---

local item = require "scripts/lib/item"

local armor = {}

armor.__index = armor
setmetatable(armor, item)

armor.desc = function(self)
    return {}
end

-- init wraps the kind's desc so every desc call carries the family key:
-- family = "armor" | "classArmor" (java dispatch reads it from the desc;
-- a missing family is a kind-authoring error and logs).
armor.init = function(desc)
    return armor.wrap(desc, "armor")
end

armor.classInit = function(desc)
    return armor.wrap(desc, "classArmor")
end

armor.wrap = function(desc, family)
    local kindDesc = desc.desc
    desc.desc = function(self, ...)
        local d = kindDesc and kindDesc(self, ...) or {}
        d.family = family
        return d
    end
    setmetatable(desc, armor)
    return desc
end

return armor
