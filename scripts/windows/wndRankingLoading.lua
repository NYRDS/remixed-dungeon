---
-- This file is part of Remixed Pixel Dungeon.
--
-- The ranking-window loading placeholder (windows r2 s6): a bare text
-- window shown while the java shell loads the ranked save in its background
-- thread (the java busy spinner - the lua side has no animation primitive,
-- the load takes about a second).
-- Built-in-only (bd r163): mods cannot shadow it.
--

local window = require "scripts/lib/window"

local wndRankingLoading = {}

function wndRankingLoading.show()
    return window.show{
        width = 112,
        id    = "wndRankingLoading",
        rows  = {
            { text = "...", align = "center" },
        },
    }
end

return wndRankingLoading
