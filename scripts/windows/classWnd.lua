---
-- This file is part of Remixed Pixel Dungeon.
--
-- The class-info popup from StartScene (was the java WndClass): a Perks tab
-- with the class description and - when the mastery badge is unlocked (or
-- explicitly requested) - a Mastery tab with the subclass descriptions.
-- Tab strip below the content (the r6a spec tabs), pages inset by 4 like
-- the java tabs.
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local classWnd = {}

function classWnd.showEx(cl, mastery)
    -- the java WIDTH_P/L; the text wraps at WIDTH - 2*MARGIN
    local width = RPD.RemixedDungeon:landscape() and 160 or 112

    local tabs = {
        {
            title     = RPD.JavaUtils:capitalize(cl:title()),
            padTop    = 4, -- the java tab-page MARGIN
            padBottom = 4,
            rows      = {
                { text = cl:getDescription(), maxWidth = width - 8 },
            },
        },
    }

    if mastery then
        -- subclasses of this class (heroesDesc subClassOf data), descs
        -- joined by a blank line
        local subs = cl:getSubClasses()
        if subs:size() > 0 then
            local text = RPD.Char:getSubClassByName(subs:get(0)):desc()
            if subs:size() > 1 then
                text = RPD.format("{0}\n\n{1}", text, RPD.Char:getSubClassByName(subs:get(1)):desc())
            end
            tabs[2] = {
                title     = RPD.textById("WndClass_Mastery"),
                padTop    = 4,
                padBottom = 4,
                rows      = {
                    { text = text, highlight = true, maxWidth = width - 8 },
                },
            }
        end
    end

    return window.show{
        width    = "wrap", -- the java window hugs the page content (8 + desc)
        padX     = 4,      -- the page MARGIN
        tabWidth = 55,     -- the java TAB_WIDTH
        id       = "classWnd",
        tabs     = tabs,
    }
end

-- the java gate: the mastery tab shows when the class's mastery badge is
-- unlocked (plus the debug builds; tests use showEx directly)
function classWnd.show(cl)
    local mastery = RPD.Badges:isUnlocked(cl:masteryBadge()) or RPD.Util:isDebug()
    return classWnd.showEx(cl, mastery)
end

return classWnd
