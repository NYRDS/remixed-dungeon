---
--- MoveOrder: "go there" pet order - walk to the target cell; damage taken
--- triggers the shared seekRevenge policy (was ai/MoveOrder.java).
---
local RPD = require "scripts/lib/commonClasses"
local ai = require "scripts/lib/ai"

return ai.init({
    act = function(self, ai, me)
        me:doStepTo(me:getTarget())
    end,

    status = function(self, ai, me)
        return RPD.format("Mob_StaWanderingStatus", me:getName())
    end,

    gotDamage = function(self, ai, me, src, dmg)
        RPD.MobAi:seekRevenge(me, src)
    end,
})
