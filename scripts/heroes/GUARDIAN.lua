---
--- Guardian subclass power (was HeroSubClass.defenceProc): shield wielders
--- reflect a fraction of blocked damage scaled by skill level.
---
local RPD = require "scripts/lib/commonClasses"
local hero = require "scripts/lib/hero"

return hero.init{
    defenceProc = function(self, cls, defender, enemy, damage)
        local skillLevel = defender:skillLevel()
        local primary = defender:getItemFromSlot("WEAPON")
        local secondary = defender:getItemFromSlot("LEFT_HAND")

        if primary:getEntityKind():find("Shield") or secondary:getEntityKind():find("Shield") then
            enemy:damage(math.floor(RPD.Random:Float(1, skillLevel + 1) / (skillLevel + 3) * damage), defender)
        end

        return math.max(damage, 0)
    end,
}
