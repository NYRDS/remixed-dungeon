---
-- User: mike
-- Date: 01.12.2026
-- This file is part of Remixed Pixel Dungeon.
--
-- The "there is a chasm/pit in the target cell" question (was the java
-- WndChasmJump): Yes confirms the jump and the hero falls in, No dismisses.
-- Java side: Chasm.heroJump -> this show().
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local chasmJump = {}

function chasmJump.show(hero)
    return window.options{
        id      = "chasmJump",
        title   = RPD.textById("Chasm_Chasm"),
        message = RPD.textById("Chasm_Jump"),
        options = {
            RPD.textById("Chasm_Yes"),
            RPD.textById("Chasm_No"),
        },
        onSelect = function(index)
            if index == 1 then
                RPD.Chasm.jumpConfirmed = true
                hero:resume()
            end
        end,
    }
end

return chasmJump
