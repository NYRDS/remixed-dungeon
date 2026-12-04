---
--- DoctorArmor: class-armor data kind (was armor/DoctorArmor.java). The special action id,
--- equip gate and visual flags live in the desc; the special itself is the
--- doSpecial hook below.
---
local RPD    = require "scripts/lib/commonClasses"
local armor  = require "scripts/lib/armor"

return armor.classInit{
    desc = function()
        return {
            tier      = 6,
            image     = 31,
            upgradable = false,
            identified = true,
            price     = 0,
            specialAction = "DoctorSpecial",
            gateClass = "DOCTOR",
            hasHelmet = true,
            hasCollar = true,
            coverHair = true,
            coverFacialHair = true,
        }
    end,
    visualName = function(self, item)
        -- custom sprite sheet (was DoctorArmor.getVisualName)
        return "PlagueDoctorArmor"
    end,
    doSpecial = function(self, item, user)
        -- miasma cloud centered on the doctor (was DoctorArmor.doSpecial)
        RPD.placeBlob(RPD.Blobs.MiasmaGas, user:getPos(), 100)
        RPD.Sfx.CellEmitter:center(user:getPos()):burst(RPD.Sfx.Speck:factory(RPD.Sfx.Speck.MIASMA), 10)
        user:doOperate(RPD.Actor.TICK)
    end,
    afterEquip = function(self, item, hero)
        -- the built-in beaked mask is the real one: permanent gas immunity
        RPD.permanentBuff(hero, "GasesImmunity")
    end,

    beforeUnequip = function(self, item, hero)
        -- immunity lives while either source is worn (mask or this armor)
        local mask = hero:getItemFromSlot(RPD.Slots.artifact)
        if mask == nil or not mask:valid() or mask:getEntityKind() ~= "PlagueDoctorMask" then
            RPD.removeBuff(hero, "GasesImmunity")
        end
    end,
}
