---
--- PotionBelt: data bag kind (was bags/PotionBelt.java). Containment stays in the Bag
--- framework; the kind string is the bag() hook target.
---
local weapon = require "scripts/lib/weapon"

return weapon.init{
	-- the Bag() kind-script loader reads the top-level image via
	-- LuaScript.runOptional, which only accepts functions
	image     = function() return 124 end, -- ItemSpriteSheet.POTIONBELT
    price     = function() return 50 end, -- legacy bags/PotionBelt.java price

    desc = function()
        return {
            image     = 124,
        }
    end,
}
