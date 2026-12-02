---
-- This file is part of Remixed Pixel Dungeon.
--
-- The badge award popup (was the java WndBadge): the 2x banner icon centered
-- on top, the yellow description centered under it. width="wrap" - the
-- window hugs the content (the java one did: 46x49 on THIS_IS_SPARTA).
-- The shimmer is a one-shot java BadgeBanner effect, kept java-side and
-- started through BadgeHelper right before the window shows.
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local badge = {}

function badge.show(b)
    local icon = RPD.BadgeHelper:icon(b)
    local wnd = window.build{
        id     = "badge",
        width  = "wrap",
        padX   = 4, -- the java MARGIN around the wrapped content
        padTop = 4, -- vertical MARGINs; the trailing gap doubles as the bottom one
        gap    = 4,
        rows   = {
            { h = { { icon = icon } }, align = "center" },
            { h = { { text = b.description, color = 0xFFFF00, maxWidth = 112 } }, align = "center" },
        },
    }
    RPD.BadgeHelper:highlight(icon, b)
    RPD.GameScene:show(wnd)
    return wnd
end

return badge
