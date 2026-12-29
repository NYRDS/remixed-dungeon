---
-- This file is part of Remixed Pixel Dungeon.
--
-- The item / heap info popup (was the java WndInfoItem over
-- elements/GenericInfo.makeInfo): a titled item-sprite title bar plus the
-- description in a scroll zone, window capped at 120 (the java MAX_HEIGHT).
-- The geometry matches the java window: gap=2 padBottom=2 with the box
-- trailing gap reproduces titlebar.bottom + txtH + 3*GAP (120x68 on the
-- unclipped sword info, verified against the java twin in r6a).
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local infoItem = {}

local TITLE_COLOR = 0xCC33FF

local function showInfo(spriteSource, title, titleColor, desc)
    return window.show{
        width     = 120,
        id        = "infoItem",
        gap       = 2,
        padBottom = 2,
        maxHeight = 120,
        rows      = {
            { icon = spriteSource, title = RPD.JavaUtils:capitalize(title), color = titleColor },
            { scroll = { rows = { { text = desc, maxWidth = 120 } } } },
        },
    }
end

-- java WndInfoItem.itemDescColor: TITLE_COLOR unless a known level tints
-- the label (ItemSlot.UPGRADED / DEGRADED) - TradeHelper:titleColor carries
-- the same rule and returns 0 for the plain case
local function descColor(item)
    local color = RPD.TradeHelper:titleColor(item)
    if color == 0 then
        color = TITLE_COLOR
    end
    return color
end

function infoItem.show(item)
    return showInfo(item, item:toString(), descColor(item), item:info())
end

-- the heap shapes of the java ctor: a plain heap shows its top item, the
-- special heaps have fixed titles (chest/tomb/skeleton/crystal/locked)
function infoItem.showHeap(heap)
    local t = heap.type
    if t == RPD.Heap.Type.HEAP then
        return infoItem.show(heap:peek())
    end

    local title, info
    if t == RPD.Heap.Type.CHEST or t == RPD.Heap.Type.MIMIC then
        title = RPD.textById("WndInfoItem_Chest")
        info  = RPD.textById("WndInfoItem_WontKnow")
    elseif t == RPD.Heap.Type.TOMB then
        title = RPD.textById("WndInfoItem_Tomb")
        info  = RPD.textById("WndInfoItem_Owner")
    elseif t == RPD.Heap.Type.SKELETON then
        title = RPD.textById("WndInfoItem_Skeleton")
        info  = RPD.textById("WndInfoItem_Remains")
    elseif t == RPD.Heap.Type.CRYSTAL_CHEST then
        title = RPD.textById("WndInfoItem_CrystalChest")
        -- the item entity: en asks {0:indef} for its a/an, the other locales
        -- render the plain name
        info  = RPD.format("WndInfoItem_Inside", heap:peek())
    else
        title = RPD.textById("WndInfoItem_LockedChest")
        info  = RPD.format("{0} {1}", RPD.textById("WndInfoItem_WontKnow"), RPD.textById("WndInfoItem_NeedKey"))
    end

    return showInfo(heap, title, TITLE_COLOR, info)
end

return infoItem
