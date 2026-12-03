---
--- Passive: stands still, ignores the world; damage taken triggers the
--- shared seekRevenge policy (was com.nyrds.pixeldungeon.ai.Passive.java).
---
local RPD = require "scripts/lib/commonClasses"
local ai = require "scripts/lib/ai"

return ai.init({
    act = function(self, ai, me)
        me.enemySeen = false
        me:spend(1) -- Actor.TICK
    end,

    status = function(self, ai, me)
        return RPD.format("Mob_StaPassiveStatus", me:getName())
    end,

    gotDamage = function(self, ai, me, src, dmg)
        RPD.MobAi:seekRevenge(me, src)
    end,
})
