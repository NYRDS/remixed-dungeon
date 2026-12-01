---
-- User: mike
-- Date: 01.12.2026
-- This file is part of Remixed Pixel Dungeon.
--
-- The mastery "choose your way" dialog, built through the lua window
-- bridge (replaced the java WndChooseWay). The completion (detach, fx, subclass
-- set, LICH penalty) stays MasteryItem.choose - it is the hero-engine
-- entry point; "remain necromancer" swaps the tome for a BlackSkull.
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local chooseWay = {}

local function wayDesc(way1, way2)
    local desc = way1:desc()
    if way2 then
        desc = desc .. "\n\n" .. way2:desc()
    end
    if way1:name() == "LICH" then
        desc = RPD.textById("BlackSkullOfMastery_Title") .. "\n\n"
            .. desc .. "\n\n" .. RPD.textById("BlackSkullOfMastery_RemainHumanDesc")
    end
    return desc .. "\n\n" .. RPD.textById("WndChooseWay_Message")
end

local function remainNecromancer()
    local hero  = RPD.Dungeon.hero
    local tome  = hero:getBelongings():getItem("BlackSkullOfMastery")
    if not tome then
        return
    end
    tome:removeItemFrom(hero)
    RPD.item("BlackSkull"):doDrop(hero)
end

-- way2 is optional (single-way callers: the necromancer tome)
function chooseWay.show(chr, item, way1, way2)
    local buttons = {
        {
            label = RPD.JavaUtils:capitalize(way1:title()),
            onClick = function()
                RPD.MasteryItem:choose(chr, item, way1)
            end,
        },
    }

    if way1:name() == "LICH" then
        table.insert(buttons, { label = RPD.JavaUtils:capitalize(RPD.textById("BlackSkullOfMastery_Necromancer")), onClick = remainNecromancer })
    else
        table.insert(buttons, {
            label = RPD.JavaUtils:capitalize(way2:title()),
            onClick = function()
                RPD.MasteryItem:choose(chr, item, way2)
            end,
        })
    end

    table.insert(buttons, { label = RPD.textById("WndChooseWay_Cancel"), full = true })

    return window.show{
        title     = item:name(),
        icon      = item,
        text      = wayDesc(way1, way2),
        highlight = true,
        buttons   = buttons,
    }
end

return chooseWay
