---
-- User: mike
-- Date: 01.12.2026
-- This file is part of Remixed Pixel Dungeon.
--
-- The buy/sell dialog (was the java WndTradeItem): item title bar (level
-- tinted), description, then one button per tradable quantity plus "all" and
-- cancel. Java side: TradeHelper.show (the Buy/SellItemSelector triggers);
-- prices, transactions and the bag refresh live in TradeHelper, the dialog
-- structure and enable states are this module.
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local tradeItem = {}

-- the java tradeQuantity ladder
local QUANTITIES = { 1, 5, 10, 50, 100, 500, 1000 }

local function tradeButton(label, onClick, enabled)
    return { button = { label = label, onClick = onClick, enabled = enabled ~= false } }
end

local function doBuy(item, shop, n)
    -- true = whole stack bought, the shop restocks; false = partial, re-show
    if RPD.TradeHelper:buy(item, shop, n) then
        RPD.TradeHelper:restock(shop)
        -- post-transaction refresh: the dialog's onHide refresh ran BEFORE
        -- this click's transaction (the button hides first) - the bag would
        -- keep showing the just-bought stack and miss the restock
        RPD.TradeHelper:refreshBag()
    else
        tradeItem.show(item, shop, true)
        RPD.TradeHelper:refreshBag() -- the re-shown window replaced this one
    end
end

local function doSell(item, shop, n)
    -- 0 = partial stack, re-show; 1 = whole stack gone; 2 = cannot unequip
    local sold = RPD.TradeHelper:sell(item, shop, n)
    if sold == 0 then
        tradeItem.show(item, shop, false)
        RPD.TradeHelper:refreshBag()
    elseif sold == 1 then
        -- the sold stack must leave the bag (the dialog's onHide refresh ran
        -- before this click's transaction - the button hides first)
        RPD.TradeHelper:refreshBag()
    end
end

local function quantityButtons(item, shop, buying)
    local buttons = {}
    local gold    = RPD.TradeHelper:gold()
    local qty     = item:quantity()

    -- per-unit price of the whole stack, truncated per stack unit like the java one
    local allPrice = buying and RPD.TradeHelper:buyPrice(item, shop)
                            or  RPD.TradeHelper:sellPrice(item, shop)

    if qty == 1 then
        local price  = allPrice
        local label  = buying and RPD.format("WndTradeItem_Buy", price)
                              or  RPD.format("WndTradeItem_Sell", price)
        buttons[#buttons + 1] = tradeButton(label, function()
            if buying then doBuy(item, shop, 1) else doSell(item, shop, 1) end
        end, not buying or price <= gold)
    else
        for _, n in ipairs(QUANTITIES) do
            if qty > n then
                -- java int division: (priceAll / qty) * n
                local priceN = math.floor(allPrice / qty) * n
                if not buying or priceN > 0 then
                    local label = buying and RPD.format("WndTradeItem_BuyN", n, priceN)
                                          or  RPD.format("WndTradeItem_SellN", n, priceN)
                    buttons[#buttons + 1] = tradeButton(label, function()
                        if buying then doBuy(item, shop, n) else doSell(item, shop, n) end
                    end, not buying or priceN <= gold)
                end
            end
        end
        local label = buying and RPD.format("WndTradeItem_BuyAll", allPrice)
                              or  RPD.format("WndTradeItem_SellAll", allPrice)
        buttons[#buttons + 1] = tradeButton(label, function()
            if buying then doBuy(item, shop, qty) else doSell(item, shop, qty) end
        end, not buying or allPrice <= gold)
    end

    -- cancel: the window is already hidden when this runs; the bag refresh
    -- lives in the window's onHide, matching the java hide() override
    buttons[#buttons + 1] = tradeButton(RPD.textById("WndTradeItem_Cancel"), function()
    end)

    return buttons
end

function tradeItem.show(item, shop, buying)
    local titleColor = RPD.TradeHelper:titleColor(item)
    local title = buying and RPD.TradeHelper:buyTitle(item, shop)
                         or  RPD.TradeHelper:sellTitle(item)

    local rows = {
        { icon = item, title = title },
        { text = item:info() },
        { v = quantityButtons(item, shop, buying) },
    }
    if titleColor ~= 0 then
        rows[1].color = titleColor
    end

    return window.show{
        width     = 120,
        gap       = 2,
        padBottom = -2, -- the box counts a trailing gap; the java window ended at the last button
        onHide    = function() RPD.TradeHelper:refreshBag() end, -- was WndTradeItem.hide()
        rows      = rows,
    }
end

return tradeItem
