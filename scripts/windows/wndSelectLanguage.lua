---
-- This file is part of Remixed Pixel Dungeon.
--
-- The language picker (was the java WndSelectLanguage, windows r2 s6): the
-- translate-help texts (the link row opens the translation site), then the
-- language buttons flowed in 2/3 columns. The caller passes its title and
-- the onSelect hook.
-- Built-in-only (bd r163): mods cannot shadow it.
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local Game           = luajava.bindClass("com.nyrds.platform.game.Game")
local RemixedDungeon = luajava.bindClass("com.nyrds.platform.game.RemixedDungeon")
local WndHelper      = luajava.bindClass("com.nyrds.pixeldungeon.windows.WndHelper")

local wndSelectLanguage = {}

local GAP = 2

function wndSelectLanguage.show(title, options, onSelect)
    local t = function(id) return RPD.textById(id) end

    local WIDTH = WndHelper:getFullscreenWidth()
    local columns = RemixedDungeon:landscape() and 3 or 2
    local BUTTON_WIDTH = math.floor((WIDTH - 4 * GAP) / columns)

    local link = t("WndSelectLanguage_LinkToTranslationSite")

    local rows = {
        { text = title, size = "title", color = 0xCC33FF },
        { text = t("WndSelectLanguage_ImproveTranslation") },
        { icontext = { text = link, color = 0xCC33FF, onClick = function()
            Game:openUrl(link, t("WndSelectLanguage_TranslationLink"))
        end } },
    }

    -- the language buttons, columns per row (the java flow)
    local i = 1
    while i <= #options do
        local cells = {}
        for j = 0, columns - 1 do
            local index = i + j
            if index > #options then
                break
            end
            cells[#cells + 1] = { button = {
                label = options[index],
                width = BUTTON_WIDTH,
                onClick = function() if onSelect then onSelect(index) end end,
            } }
        end
        rows[#rows + 1] = { h = cells, gap = GAP }
        i = i + columns
    end

    return window.show{
        width = WIDTH,
        id    = "wndSelectLanguage",
        rows  = rows,
    }
end

return wndSelectLanguage
