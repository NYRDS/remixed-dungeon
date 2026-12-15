---
--- BlankScroll: reading it does nothing (the scroll goes back), burns to
--- nothing, always identified, sells for 10 (was the java subclass).
---
local RPD    = require "scripts/lib/commonClasses"
local scroll = require "scripts/lib/scroll"

return scroll.init{
    image     = function() return 125 end, -- ItemSpriteSheet.SCROLL_BLANK; initScroll reads the top-level image

    desc = function()
        return {
            price = 10,
            image = 125, -- ItemSpriteSheet.SCROLL_BLANK
        }
    end,
    doRead = function(self, item, reader)
        item:collect(reader:getBelongings().backpack)
        reader:doOperate(RPD.Actor.TICK)
        RPD.glogi(RPD.textById("BlankScroll_ReallyBlank"))
    end,
}
