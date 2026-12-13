---
-- This file is part of Remixed Pixel Dungeon.
--
-- One LIBRARY knowledge category (was the java WndLibraryCatalogue +
-- LibraryListItem, windows r2 s3; grid layout 2026-12-13): the known entries
-- of a category as icon cells in a scroll zone, grouped by root family for
-- items (potions/scrolls/food, everything else in "other") - the Shattered
-- catalogue shape. A cell tap opens the entry's info window (Library:
-- infoWindow routes to the lua infoItem/charWnd shapes); the keyboard cell
-- cursor walks the grids for free (cells + gridRow/gridCol).
-- Java side: WndLibrary (still java) routes here via ScriptedWindow.show.
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local wndLibraryCatalogue = {}

local WIDTH = 112
local COLS  = 3

-- item family groups in display order; a kind whose desc declares one of
-- these "family" keys lands in its group, everything else goes to "other"
local FAMILY_GROUPS = {
    { family = "potion", labelId = "WndLibrary_Group_Potions" },
    { family = "scroll", labelId = "WndLibrary_Group_Scrolls" },
    { family = "food",   labelId = "WndLibrary_Group_Food" },
}

local function showInfoWindow(category, id)
    RPD.GameScene:show(RPD.Library:infoWindow(category, id))
end

-- knowledge entries -> { id, icon, header } in header (display name) order
local function knownEntries(category)
    local knownMap = RPD.Library:getKnowledgeMap(category)

    -- java Map -> lua list (the iterator walk; luajava maps are not
    -- lua-pairs-able)
    local entries = {}
    local it = knownMap:entrySet():iterator()
    while it:hasNext() do
        local e = it:next()
        entries[#entries + 1] = { id = e:getKey(), level = e:getValue() }
    end
    table.sort(entries, function(a, b)
        local ha = RPD.Library:infoHeader(category, a.id).header:lower()
        local hb = RPD.Library:infoHeader(category, b.id).header:lower()
        return ha < hb
    end)

    local out = {}
    for _, entry in ipairs(entries) do
        local header = RPD.Library:infoHeader(category, entry.id)
        if header.header ~= nil and header.header ~= "" then
            out[#out + 1] = { id = entry.id, icon = header.icon, header = header.header }
        end
    end
    return out
end

-- one catalogue grid: icon cells, the tap opens that cell's info window
local function makeGrid(category, items)
    local cells = {}
    for _, entry in ipairs(items) do
        cells[#cells + 1] = { icon = entry.icon }
    end
    return {
        grid = {
            cells  = cells,
            cols   = COLS,
            onCell = function(cellIndex)
                showInfoWindow(category, items[cellIndex].id)
            end,
        },
    }
end

-- item knowledge grouped by root family (potions/scrolls/food/other)
local function groupedItemRows(category, entries)
    local buckets   = {}
    local other     = {}
    local groupById = {}

    for _, group in ipairs(FAMILY_GROUPS) do
        buckets[group.family] = {}
        groupById[group.family] = group
    end

    for _, entry in ipairs(entries) do
        local family = RPD.ItemFactory:itemByName(entry.id):getFamily()
        if buckets[family] then
            table.insert(buckets[family], entry)
        else
            table.insert(other, entry)
        end
    end

    local rows = {}
    for _, group in ipairs(FAMILY_GROUPS) do
        local items = buckets[group.family]
        if #items > 0 then
            rows[#rows + 1] = { text = RPD.textById(group.labelId), color = 0xCC33FF }
            rows[#rows + 1] = makeGrid(category, items)
        end
    end
    if #other > 0 then
        rows[#rows + 1] = { text = RPD.textById("WndLibrary_Group_Other"), color = 0xCC33FF }
        rows[#rows + 1] = makeGrid(category, other)
    end
    return rows
end

function wndLibraryCatalogue.show(category, catalogueName)
    local entries = knownEntries(category)

    local rows = {
        { text = catalogueName, size = "medium", color = 0xCC33FF, align = "center" },
    }

    if #entries > 0 then
        local body
        if category == "item" then
            body = groupedItemRows(category, entries)
        else
            body = { makeGrid(category, entries) }
        end
        rows[#rows + 1] = { scroll = { rows = body, gap = 1 } }
    else
        rows[#rows + 1] = { text = RPD.textById("WndLibrary_Catalogue_Empty"), color = 0x999999 }
    end

    return window.show{
        id        = "wndLibraryCatalogue",
        width     = WIDTH,
        padX      = 2,
        gap       = 1,
        maxHeight = RPD.WndHelper:getFullscreenHeight() - 32,
        rows      = rows,
    }
end

return wndLibraryCatalogue
