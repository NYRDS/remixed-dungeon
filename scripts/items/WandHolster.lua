---
--- WandHolster: data bag kind (was bags/WandHolster.java). Containment stays in the Bag
--- framework; the kind string is the bag() hook target.
---
local weapon = require "scripts/lib/weapon"

return weapon.init{
	-- the Bag() kind-script loader reads the top-level image via
	-- LuaScript.runOptional, which only accepts functions
	image     = function() return 111 end, -- ItemSpriteSheet.WANDHOLSTER
    price     = function() return 50 end, -- legacy bags/WandHolster.java price

    desc = function()
        return {
            image     = 111,
        }
    end,
}
