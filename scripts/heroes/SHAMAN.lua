---
--- Shaman subclass powers (was HeroSubClass.attackProc/dewBonus): wand hits
--- have a 1-in-4 chance to also zap the target's cell, plus one extra dew
--- charge.
---
local RPD = require "scripts/lib/commonClasses"
local hero = require "scripts/lib/hero"

return hero.init{
    attackProc = function(self, cls, attacker, defender, damage)
        local wand = attacker:getActiveWeapon()
        if RPD.ItemUtils:isWand(wand) and wand:affectTarget() then
            if math.random(4) == 1 then
                wand:zapCell(attacker, defender:getPos())
            end
        end
        return damage
    end,

    dewBonus = function(self, cls, chr)
        return 1
    end,
}
