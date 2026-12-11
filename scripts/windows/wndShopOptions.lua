---
-- This file is part of Remixed Pixel Dungeon.
--
-- The shopkeeper options dialog (was the java WndShopOptions, windows r2 s6):
-- sell / buy prompts; the bag windows open through the WndBag shell statics
-- (the item selectors are java - luajava cannot coerce the Char subclass
-- into their constructors).
-- The java class died; commonClasses' showTradeWindow/showBuyWindow/
-- showSellWindow route here via ScriptedWindow.show.
-- Built-in-only (bd r163): mods cannot shadow it (mods may still CALL it).
--

local RPD        = require "scripts/lib/commonClasses"
local window     = require "scripts/lib/window"

local Utils      = luajava.bindClass("com.watabou.pixeldungeon.utils.Utils")
local WndBag     = luajava.bindClass("com.watabou.pixeldungeon.windows.WndBag")

local wndShopOptions = {}

function wndShopOptions.show(shopkeeper, client)
    local t = function(id) return RPD.textById(id) end
    return window.show{
        width = 120,
        padX  = 2,
        gap   = 2,
        id    = "wndShopOptions",
        rows  = {
            { text = Utils:capitalize(shopkeeper:getName()), size = "title", color = 0xCC33FF },
            { text = t("Shopkeeper_text") },
            { button = { label = t("Shopkeeper_SellPrompt"), onClick = function()
                WndBag:selectShopSell(shopkeeper, client)
            end } },
            { button = { label = t("Shopkeeper_BuyPrompt"), onClick = function()
                WndBag:selectShopBuy(shopkeeper, client)
            end } },
        },
    }
end

function wndShopOptions.showBuyWnd(shopkeeper, client)
    WndBag:selectShopBuy(shopkeeper, client)
end

function wndShopOptions.showSellWnd(shopkeeper, client)
    WndBag:selectShopSell(shopkeeper, client)
end

return wndShopOptions
