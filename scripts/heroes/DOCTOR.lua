---
--- Plague Doctor class power (was HeroClass.attackSkillBonus): -5 accuracy
--- unless wielding a BoneSaw, with a 5% chance per attack-check to complain.
---
local RPD = require "scripts/lib/commonClasses"
local hero = require "scripts/lib/hero"

return hero.init{
    attackSkillBonus = function(self, cls, chr)
        if chr:getActiveWeapon():getEntityKind() ~= "BoneSaw"
                and chr:getSecondaryWeapon():getEntityKind() ~= "BoneSaw" then
            if math.random() < 0.05 then
                local badWeapon = chr:getActiveWeapon()
                if not badWeapon:valid() then
                    badWeapon = chr:getSecondaryWeapon()
                end
                if badWeapon:valid() then
                    chr:yell(RPD.format("Accuracy_DecreasedDoctor", badWeapon:name()))
                else
                    chr:yell(RPD.textById("Accuracy_DecreasedDoctorBareHands"))
                end
            end
            return -5
        end
        return 0
    end,
}
