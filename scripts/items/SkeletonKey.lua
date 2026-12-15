---
--- SkeletonKey: data key kind (was keys/SkeletonKey.java). The levelId binding, depth status
--- and the iron-key HUD counter stay in the Key framework.
---
local key    = require "scripts/lib/key"

return key.init{
    image     = function() return 8 end, -- ItemSpriteSheet; initKey reads the top-level image

    desc = function()
        return {
            image     = 8,
        }
    end,
}
