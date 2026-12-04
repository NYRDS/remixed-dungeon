---
--- ScrollOfWeaponUpgrade: the inventory-selection read - a safe weapon
--- upgrade that keeps the enchantment (was the java InventoryScroll
--- subclass).
---
local RPD    = require "scripts/lib/commonClasses"
local scroll = require "scripts/lib/scroll"

return scroll.init{
    desc = function()
        return {
            price          = 15,
            mode           = "UPGRADABLE_WEAPON",
            inventoryTitle = "ScrollOfWeaponUpgrade_InvTitle",
        }
    end,
    onItemSelected = function(self, item, selector)
        RPD.Scroll:uncurseAndFx(selector, item)
        item:upgrade(true)
        RPD.glogp(RPD.format("ScrollOfWeaponUpgrade_LooksBetter", item:name()))
        RPD.Badges:validateItemLevelAcquired(item)
        RPD.Scroll:upgradeFx(selector)
    end,
}
