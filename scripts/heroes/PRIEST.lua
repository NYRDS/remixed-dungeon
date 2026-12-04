---
--- Priest class powers (were HeroClass.java switch branches):
--- bonus damage vs undead/demon on hit, reduced damage taken from them.
---
local RPD = require "scripts/lib/commonClasses"
local hero = require "scripts/lib/hero"

return hero.init{
    attackProc = function(self, cls, attacker, defender, damage)
        if defender == nil then
            return damage
        end
        if not attacker:friendly(defender) then
            if defender.undead then
                return damage + math.max(1, math.floor(damage / 4))
            end
            if defender.demon then
                return damage + math.max(1, math.floor(damage / 8))
            end
        end
        return damage
    end,

    -- charGotDamage: the source being undead/demon reduces the damage taken
    damage = function(self, cls, damage, src, target)
        local ch = RPD.CharUtils:sourceChar(src)
        if ch.undead then
            return damage - math.floor(damage / 4)
        end
        if ch.demon then
            return damage - math.floor(damage / 8)
        end
        return damage
    end,
}
