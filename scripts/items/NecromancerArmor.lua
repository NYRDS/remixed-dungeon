---
--- NecromancerArmor: class-armor data kind (was armor/NecromancerArmor.java). The special action id,
--- equip gate and visual flags live in the desc; the special itself is the
--- doSpecial hook below (all other class armors: classArmorSpecials.lua).
---
local RPD     = require "scripts/lib/commonClasses"
local NecrotismDuration = 3 -- Necrotism.duration constant
local serpent = require "scripts/lib/serpent"
local armor  = require "scripts/lib/armor"

return armor.classInit{
    desc = function()
        return {
            tier      = 6,
            image     = 22,
            upgradable = false,
            identified = true,
            price     = 0,
            specialAction = "Necrotism_ACSpecial",
            gateClass = "NECROMANCER",
            hasHelmet = true,
        }
    end,
    doSpecial = function(self, item, user)
        -- Necrotism self-buff, one charge (was NecromancerArmor.doSpecial)
        user:doOperate(RPD.Actor.TICK)
        local necro = RPD.affectBuff(user, "Necrotism")
        if necro ~= nil then
            necro:level(1)
            necro:loadScriptData(serpent.dump({ left = NecrotismDuration + 1 }))
        end
        user:getSprite():burst(0x6935a5, 3)
        RPD.playSound("snd_read")
    end,
}
