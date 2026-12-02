---
-- This file is part of Remixed Pixel Dungeon.
--
-- The item catalog (was the java WndCatalogus): Potions/Scrolls tabs, each
-- page = the "Catalogues" title + a scroll zone with one row per item
-- (known: item sprite + name, tappable -> the infoItem popup; unknown: the
-- plain sprite + gray trueName, not tappable - the java CatalogusListItem
-- rule; known first, then unknown). The window is explicitly sized like the
-- java one (full height minus the tab strip) and the scroll zone takes what
-- is left. The java title text is the static "Catalogues" string - the
-- per-category format arg it passes is dropped by Utils.format.
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local catalogus = {}

local function makeRow(kind)
    local item = RPD.item(kind)
    local identified = item:isIdentified()
    local row = {
        icontext = {
            icon = identified and RPD.ItemSprite:new(item) or RPD.ItemSprite:new(),
            text = identified and item:name() or item:trueName(),
        },
    }
    if identified then
        row.icontext.onClick = function()
            require "scripts.windows.infoItem".show(item)
        end
    else
        row.icontext.color = 0xCCCCCC
    end
    return row
end

-- known first, then unknown (the java updateList order)
local function buildPage(tabTitle, kinds)
    local rows = {
        { text = RPD.textById("WndCatalogus_Title"), size = "title", color = 0xCC33FF, maxWidth = 120 },
        { scroll = { rows = {} } },
    }
    local zone = rows[2].scroll.rows
    for i = 0, kinds:size() - 1 do
        zone[#zone + 1] = makeRow(kinds:get(i))
    end
    return {
        title     = tabTitle,
        padTop    = 2,
        padBottom = 2,
        rows      = rows,
    }
end

function catalogus.show()
    return window.show{
        width  = 120,
        id     = "catalogus",
        height = RPD.WndHelper:getFullscreenHeight() - 25 - 4, -- the java: minus tabHeight + MARGIN
        padX   = 2,
        gap    = 2,
        tabs   = {
            buildPage(RPD.textById("WndCatalogus_Potions"), RPD.ItemFactory:catalogKinds("Potion")),
            buildPage(RPD.textById("WndCatalogus_Scrolls"), RPD.ItemFactory:catalogKinds("Scroll")),
        },
    }
end

return catalogus
