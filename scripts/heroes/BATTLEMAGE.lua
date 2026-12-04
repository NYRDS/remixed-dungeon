---
--- Battlemage subclass power (was HeroSubClass.attackProc): wand hits
--- regenerate a charge (with the recharge sparkle) and add charge-count
--- bonus damage.
---
local RPD = require "scripts/lib/commonClasses"
local hero = require "scripts/lib/hero"

return hero.init{
    attackProc = function(self, cls, attacker, defender, damage)
        local wand = attacker:getActiveWeapon()
        if RPD.ItemUtils:isWand(wand) then
            if wand:curCharges() < wand:maxCharges() and damage > 0 then
                wand:curCharges(wand:curCharges() + 1)
                RPD.QuickSlot:refresh(attacker)
                RPD.Scroll:chargeFx(attacker)
            end
            damage = damage + wand:curCharges()
        end
        return damage
    end,
}
