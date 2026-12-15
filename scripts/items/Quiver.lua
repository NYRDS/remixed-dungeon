---
--- Quiver: data bag kind (was bags/Quiver.java). Containment stays in the Bag
--- framework; the kind string is the bag() hook target.
---
local weapon = require "scripts/lib/weapon"

return weapon.init{
	-- the Bag() kind-script loader reads the top-level image via
	-- LuaScript.runOptional, which only accepts functions
	image     = function() return 137 end, -- ItemSpriteSheet.QUIVER
    price     = function() return 50 end, -- legacy bags/Quiver.java price

    desc = function()
        return {
            image     = 137,
        }
    end,
}
