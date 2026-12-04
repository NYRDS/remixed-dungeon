---
--- Witchdoctor subclass power (was HeroSubClass.spellCasted): every cast
--- raises a ManaShield scaled by the skill level.
---
local RPD = require "scripts/lib/commonClasses"
local hero = require "scripts/lib/hero"

return hero.init{
    spellCasted = function(self, cls, caster, spell)
        RPD.affectBuff(caster, "ManaShield", caster:skillLevel())
    end,
}
