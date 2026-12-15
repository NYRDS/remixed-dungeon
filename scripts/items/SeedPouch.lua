---
--- SeedPouch: data bag kind (was bags/SeedPouch.java). Containment stays in the Bag
--- framework; the kind string is the bag() hook target.
---
local weapon = require "scripts/lib/weapon"

return weapon.init{
	-- the Bag() kind-script loader reads the top-level image via
	-- LuaScript.runOptional, which only accepts functions
	image     = function() return 83 end, -- ItemSpriteSheet.SEEDPOUCH
    price     = function() return 50 end, -- legacy bags/SeedPouch.java price

    desc = function()
        return {
            image     = 83,
        }
    end,
}
