---
--- ScrollHolder: data bag kind (was bags/ScrollHolder.java). Containment stays in the Bag
--- framework; the kind string is the bag() hook target.
---
local weapon = require "scripts/lib/weapon"

return weapon.init{
	-- the Bag() kind-script loader reads the top-level image via
	-- LuaScript.runOptional, which only accepts functions
	image     = function() return 104 end, -- ItemSpriteSheet.SCROLLHOLDER
    price     = function() return 50 end, -- legacy bags/ScrollHolder.java price

    desc = function()
        return {
            image     = 104,
        }
    end,
}
