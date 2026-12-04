---
--- IronKey: data key kind (was keys/IronKey.java). The levelId binding, depth status
--- and the iron-key HUD counter stay in the Key framework.
---
local key    = require "scripts/lib/key"

return key.init{
    desc = function()
        return {
            image     = 9,
        }
    end,
}
