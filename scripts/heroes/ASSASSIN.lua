---
--- Assassin subclass power (was HeroSubClass.attackProc): bonus damage on
--- unseen targets (java Random.Int(1, damage) is [1, damage), i.e. 1 when
--- damage is 1 - the guard keeps that).
---
local RPD = require "scripts/lib/commonClasses"
local hero = require "scripts/lib/hero"

return hero.init{
    attackProc = function(self, cls, attacker, defender, damage)
        if not defender.enemySeen then
            if damage > 1 then
                damage = damage + math.random(1, damage - 1)
            else
                damage = damage + 1
            end
            RPD.Sfx.Wound:hit(defender)
        end
        return damage
    end,
}
