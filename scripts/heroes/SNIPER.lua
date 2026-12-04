---
--- Sniper subclass power (was HeroSubClass.attackProc): ranged hits mark
--- the target (SnipersMark, lasts one attack delay).
---
local RPD = require "scripts/lib/commonClasses"
local hero = require "scripts/lib/hero"

return hero.init{
    attackProc = function(self, cls, attacker, defender, damage)
        if attacker.rangedWeapon:valid() then
            RPD.Buffs.Buff:prolong(defender, "SnipersMark", attacker:attackDelay() * 1.1)
        end
        return damage
    end,
}
