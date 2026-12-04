---
--- ScrollOfUpgrade: the inventory-selection read - enchant an upgradeable
--- item (was the java InventoryScroll subclass).
---
local RPD    = require "scripts/lib/commonClasses"
local scroll = require "scripts/lib/scroll"

return scroll.init{
    desc = function()
        return {
            price          = 15,
            mode           = "UPGRADEABLE",
            inventoryTitle = "ScrollOfUpgrade_InvTitle",
        }
    end,
    onItemSelected = function(self, item, selector)
        RPD.Scroll:uncurseAndFx(selector, item)
        item:upgrade()
        RPD.glogp(RPD.format("ScrollOfUpgrade_LooksBetter", item:name()))
        RPD.Badges:validateItemLevelAcquired(item)
        RPD.Scroll:upgradeFx(selector)
    end,
}
