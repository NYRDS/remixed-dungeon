--[[
  Senior - monk elder, City boss floor trash (batch 17b, was
  actors/mobs/Senior.java). Monk stats with a heavier hit and a 1/10
  stun proc on top of the disarm. Kick anim on 3/10 attacks - same
  story as Monk: the java override sat on the hero-only
  actMeleeAttack path; here it rides doAttack and plays.
]]
local RPD = require "scripts/lib/commonClasses"
local mob = require "scripts/lib/mob"

local function kickAttack(self, enemy, chance)
    if enemy == nil or math.random() >= chance then
        return false
    end

    self:setEnemy(enemy)
    self:spend(self:attackDelay())
    self:getSprite():turnTo(self:getPos(), enemy:getPos())

    if RPD.Dungeon:realtime() then
        -- realtime keeps the legacy pacing: resolve on the extra-anim
        -- callback; an invisible target resolves without any anim
        if RPD.Dungeon:isCellVisible(enemy:getPos()) then
            RPD.CharUtils:extraAttack(self, "kick")
        else
            self:onAttackComplete()
        end
    else
        -- MP lockstep (bd cvrq): extraAttack resolves + releases in queue
        -- order regardless of visibility - the anim is cosmetics. The old
        -- invisible branch ended in onAttackComplete alone, which no longer
        -- releases the queue (S2) - a Senior kicking an unseen target parked
        -- forever.
        RPD.CharUtils:extraAttack(self, "kick")
    end
    return true
end

return mob.init{
    doAttack = function(self, enemy)
        return kickAttack(self, enemy, 0.3)
    end,
    attackProc = function(self, enemy, dmg)
        if enemy ~= nil then
            if math.random(10) == 1 then
                RPD.Buffs.Buff:prolong(enemy, "Stun", 1.1)
            end
            RPD.CharUtils:disarm(self, enemy)
        end
        return dmg
    end
}
