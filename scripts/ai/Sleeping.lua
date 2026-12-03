---
--- Sleeping: half-attention idle - scans at reduced attention, wakes into
--- Hunting on a spotted enemy; anesthesia keeps the mob under
--- (was com.nyrds.pixeldungeon.ai.Sleeping.java).
---
local RPD = require "scripts/lib/commonClasses"
local ai = require "scripts/lib/ai"

return ai.init({
    act = function(self, ai, me)
        if me:hasBuff("Anesthesia") then
            me:spend(RPD.Mob.TIME_TO_WAKE_UP)
            return
        end

        if RPD.MobAi:returnToOwnerIfTooFar(me, 3) then
            return
        end

        local enemy = RPD.MobAi:chooseEnemy(me, 0.5)
        me:setEnemy(enemy)

        if me:isEnemyInFov() then
            RPD.MobAi:huntEnemy(me)
            me:spend(RPD.Mob.TIME_TO_WAKE_UP)
        else
            me.enemySeen = false
        end
    end,

    gotDamage = function(self, ai, me, src, dmg)
        if not me:hasBuff("Anesthesia") then
            RPD.MobAi:seekRevenge(me, src)
        end
    end,

    status = function(self, ai, me)
        return RPD.format("Mob_StaSleepingStatus", me:getName())
    end,
})
