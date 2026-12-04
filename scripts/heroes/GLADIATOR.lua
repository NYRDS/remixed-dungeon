---
--- Gladiator subclass power (was HeroSubClass.attackProc): combo counter on
--- melee weapon hits (the count rides the combo buff level, java-side).
---
local RPD = require "scripts/lib/commonClasses"
local hero = require "scripts/lib/hero"

return hero.init{
    attackProc = function(self, cls, attacker, defender, damage)
        if RPD.ItemUtils:isMeleeWeapon(attacker:getActiveWeapon()) then
            damage = damage + RPD.CharUtils:comboHit(attacker, damage)
        end
        return damage
    end,
}
