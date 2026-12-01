---
-- User: mike
-- Date: 01.12.2026
-- This file is part of Remixed Pixel Dungeon.
--
-- Weapon balance choice for the Weightstone data kind (was the java
-- WndBalance): speed or accuracy, plus cancel. A weapon already balanced
-- one way is not offered the same way again.
---

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local weightBalance = {}

local WIDTH          = 120
local GAP            = 2
local TIME_TO_APPLY  = 2

local function apply(stone, weapon, forSpeed)
    local owner = stone:getOwner()
    stone:detach(owner:getBelongings().backpack)

    RPD.ItemUtils:imbueWeapon(weapon, forSpeed)
    RPD.glogp(RPD.format(forSpeed and "Weightstone_Fast" or "Weightstone_Accurate", weapon:name()))

    owner:doOperate(TIME_TO_APPLY)
    RPD.playSound("snd_miss") -- Assets.SND_MISS
end

function weightBalance.show(weapon, stone)
    local imbue = weapon.imbue:name()
    local function offer(label, forSpeed)
        if imbue == (forSpeed and "SPEED" or "ACCURACY") then
            return
        end
        return {
            h       = { { button = { label = RPD.textById(label),
                                     onClick = function() apply(stone, weapon, forSpeed) end } } },
        }
    end

    local rows = {
        -- the java window kept the title bar at the window edge, inset text and buttons
        { icon = weapon, title = RPD.JavaUtils:capitalize(weapon:toString()), dx = -GAP },
        { text = RPD.format("Weightstone_WndChoice", weapon:name()) },
    }
    -- offer() returns nothing for an already-chosen way
    for _, row in ipairs({ offer("Weightstone_WndSpeed", true), offer("Weightstone_WndAccuracy", false) }) do
        if row then
            rows[#rows + 1] = row
        end
    end
    rows[#rows + 1] = {
        h = { { button = { label = RPD.textById("Weightstone_WndCancel"), onClick = function() end } } },
    }

    return window.show{
        width     = WIDTH,
        padX      = GAP,
        gap       = GAP,
        rows      = rows,
    }
end

return weightBalance
