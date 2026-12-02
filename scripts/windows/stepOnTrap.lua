---
-- User: mike
-- Date: 01.12.2026
-- This file is part of Remixed Pixel Dungeon.
--
-- The "you are stepping on a visible trap" question (was the java
-- WndStepOnTrap): Yes confirms the step and the hero walks in, No just
-- dismisses. Java side: TrapHelper.heroTriggerTrap -> this show().
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local stepOnTrap = {}

function stepOnTrap.show(hero)
    return window.options{
        id      = "stepOnTrap",
        title   = RPD.textById("TrapWnd_Title"),
        message = RPD.textById("TrapWnd_Step"),
        options = {
            RPD.textById("Chasm_Yes"),
            RPD.textById("Chasm_No"),
        },
        onSelect = function(index)
            if index == 1 then
                RPD.TrapHelper.stepConfirmed = true
                hero:resume()
            end
        end,
    }
end

return stepOnTrap
