---
--- RemoteControlled: the char is driven from outside (debug HTTP API).
--- No autonomy at all - executes the injected curAction if present, idles
--- otherwise. Reverts to the pre-remote AI after remoteRevertAfter idle
--- world turns (watchdog, 0 = never).
--- Spec: docs/superpowers/specs/2026-08-30-remote-controlled-chars-design.md
--- (was com.nyrds.pixeldungeon.ai.RemoteControlled.java)
---
local RPD = require "scripts/lib/commonClasses"
local ai = require "scripts/lib/ai"

return ai.init({
    act = function(self, ai, me)
        if not me.getKind then
            -- caveman: state is mob-only (getKind is Mob-only), but stay safe and cheap
            me:spend(1) -- Actor.TICK
            return
        end

        local action = me:getCurAction()
        if action == nil then
            -- idle: count quiet world turns, revert after the limit
            if me.remoteRevertAfter > 0 then
                me.remoteIdleTurns = me.remoteIdleTurns + 1
                if me.remoteIdleTurns >= me.remoteRevertAfter then
                    RPD.glog(RPD.format("%s reverts from remote control", me:getEntityKind()))
                    me:revertRemoteControl()
                    return
                end
            end
            me:spend(1)
            return
        end

        -- active command - it is activity, watchdog reset
        me.remoteIdleTurns = 0
        action:act(me)
        -- Mob.act handles the no-time-spent case (retries / spends TICK)
    end,

    status = function(self, ai, me)
        return "remote controlled"
    end,

    gotDamage = function(self, ai, me, src, dmg)
        -- caveman: no revenge, no chase. the driver decides everything.
    end,
})
