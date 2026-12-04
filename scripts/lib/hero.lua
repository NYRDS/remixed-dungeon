---
--- Hero class/subclass script helper.
---
--- A heroesDesc kind (class or subclass) may ship scripts/heroes/<Kind>.lua
--- returning hero.init{ ... } with optional CharModifier hook overrides; any
--- hook left out falls through to the java default (data-backed kinds carry
--- no script at all when they need no powers - a missing FILE is fine).
---
--- Hooks receive (self, heroClass, ...) where heroClass is the java
--- HeroClass/HeroSubClass object:
---
---   drBonus(self, heroClass, chr)                    -> int
---   stealthBonus(self, heroClass, chr)               -> int
---   speedMultiplier(self, heroClass, chr)            -> float
---   hasteLevel(self, heroClass, chr)                 -> float
---   defenceSkillBonus(self, heroClass, chr)          -> int
---   attackSkillBonus(self, heroClass, chr)           -> int
---   defenceProc(self, heroClass, defender, enemy, damage)   -> damage
---   attackProc(self, heroClass, attacker, defender, damage) -> damage
---   damage(self, heroClass, damage, src, target)            -> damage  (charGotDamage)
---   afterDamage(self, heroClass, damage, src, target)       (observation only)
---   regenerationBonus(self, heroClass, chr)          -> int
---   manaRegenerationBonus(self, heroClass, chr)      -> int
---   charAct(self, heroClass, chr)
---   spellCasted(self, heroClass, caster, spell)
---   dewBonus(self, heroClass, chr)                   -> int
---
local hero = {}

hero.init = function(hooks)
    return hooks
end

return hero
