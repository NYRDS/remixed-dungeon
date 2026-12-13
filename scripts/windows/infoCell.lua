---
-- This file is part of Remixed Pixel Dungeon.
--
-- The cell-examine popup (was the java WndInfoCell): a tile/object icon and
-- name on top, the description in a scroll zone. The java window had no
-- height cap - long descriptions (tile + object + blobs, or the debug cell
-- dump) grew past the screen; here the window caps at 120 like every info
-- popup and the text scrolls. The data (title/desc/icon) assembles java-side
-- in CellInfoHelper - level data, not dialog logic.
--

local RPD       = require "scripts/lib/commonClasses"
local window    = require "scripts/lib/window"
local bookshelf = require "scripts/lib/bookshelf"

local infoCell = {}

function infoCell.show(cell)
    -- a worn monocle rolls on bookshelf examinations (find = log line +
    -- pickup animation); the window itself always shows
    bookshelf.examine(RPD.Dungeon.hero, cell)

    local level = RPD.Dungeon.level
    return window.show{
        width     = 120,
        id        = "infoCell",
        gap       = 2,
        padBottom = -2, -- the java window ends at the text (no bottom slack)
        maxHeight = 120,
        rows      = {
            { icon = RPD.CellInfoHelper:icon(level, cell), title = RPD.CellInfoHelper:title(level, cell) },
            { scroll = { rows = { { text = RPD.CellInfoHelper:desc(level, cell), maxWidth = 120 } } } },
        },
    }
end

return infoCell
