---
--- Berserker subclass power (was HeroSubClass.afterDamage): Fury below 40%
--- hp. Runs after hp() was actually reduced (the old charGotDamage site
--- missed the crossing hit - beta.13 report).
---
local RPD = require "scripts/lib/commonClasses"
local hero = require "scripts/lib/hero"

return hero.init{
    afterDamage = function(self, cls, damage, src, target)
        if target:hp() > 0 and target:hp() <= target:ht() * 0.4 then
            if not target:hasBuff("Fury") then
                RPD.Buffs.Buff:affect(target, "Fury")
            end
        end
    end,
}
