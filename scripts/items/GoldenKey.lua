---
--- GoldenKey: data key kind (was keys/GoldenKey.java). The levelId binding, depth status
--- and the iron-key HUD counter stay in the Key framework.
---
local key    = require "scripts/lib/key"

return key.init{
    image     = function() return 10 end, -- ItemSpriteSheet; initKey reads the top-level image

    desc = function()
        return {
            image     = 10,
        }
    end,
}
