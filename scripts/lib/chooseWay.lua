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
        desc = RPD.format("{0}\n\n{1}", desc, way2:desc())
    end
    if way1:name() == "LICH" then
        desc = RPD.format("{0}\n\n{1}\n\n{2}",
                RPD.textById("BlackSkullOfMastery_Title"),
                desc,
                RPD.textById("BlackSkullOfMastery_RemainHumanDesc"))
    end
    return RPD.format("{0}\n\n{1}", desc, RPD.textById("WndChooseWay_Message"))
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
    local function choose(way)
        return function()
            RPD.MasteryItem:choose(chr, item, way)
        end
    end

    -- two half-width ways on one row, full-width cancel under them (the
    -- geometry of the java WndChooseWay)
    local ways = { { button = { label = RPD.JavaUtils:capitalize(way1:title()), width = "half", onClick = choose(way1) } } }
    if way1:name() == "LICH" then
        table.insert(ways, { button = {
            label = RPD.JavaUtils:capitalize(RPD.textById("BlackSkullOfMastery_Necromancer")),
            width = "half",
            onClick = remainNecromancer,
        } })
    else
        table.insert(ways, { button = { label = RPD.JavaUtils:capitalize(way2:title()), width = "half", onClick = choose(way2) } })
    end

    return window.show{
        gap  = 2,
        padBottom = -2, -- no gap under the cancel button
        rows = {
            { icon = item, title = item:name() },
            { text = wayDesc(way1, way2), highlight = true },
            { h = ways, gap = 2 },
            { button = { label = RPD.textById("WndChooseWay_Cancel"), onClick = function() end } },
        },
    }
end

return chooseWay
