---
--- ScrollOfIdentify: the inventory-selection read - identify the picked
--- item (was the java InventoryScroll subclass; the flow lives in the
--- scroll family machinery, the desc picks the mode + title).
---
local RPD    = require "scripts/lib/commonClasses"
local scroll = require "scripts/lib/scroll"

return scroll.init{
    desc = function()
        return {
            price          = 30,
            mode           = "UNIDENTIFED",
            inventoryTitle = "ScrollOfIdentify_InvTitle",
        }
    end,
    onItemSelected = function(self, item, selector)
        RPD.Scroll:identifyItem(selector, item)
    end,
}
