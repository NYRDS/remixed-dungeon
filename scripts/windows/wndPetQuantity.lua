---
-- This file is part of Remixed Pixel Dungeon.
--
-- The stack-transfer quantity picker (was the java WndPetQuantity, windows
-- r2 s2): item title + info over Give N / Take N buttons for the standard
-- quantities that fit the stack, plus Give all / Take all and Cancel. The
-- transfer itself (detach, space/owner checks, logs, refresh) is the java
-- PetInventoryManager:giveItemToPet / takeItemFromPet with the qty argument.
--

local RPD     = require "scripts/lib/commonClasses"
local window  = require "scripts/lib/window"

local wndPetQuantity = {}

local QUANTITIES = { 1, 5, 10, 50, 100, 500, 1000 }

function wndPetQuantity.show(item, hero, pet)
	local itemInPetInventory = pet:getBelongings().backpack.items:contains(item)
	                          or pet:getBelongings():isEquipped(item)

	local maxQty = item:quantity()

	local buttons = {}
	for _, qty in ipairs(QUANTITIES) do
		if maxQty >= qty then
			local n = qty
			buttons[#buttons + 1] = {
				button = {
					label   = RPD.format(itemInPetInventory and "PetInventory_TakeN" or "PetInventory_GiveN", n),
					onClick = function()
						wndPetQuantity.transfer(item, hero, pet, n, itemInPetInventory)
					end,
				},
			}
		end
	end

	if maxQty > 1 then
		buttons[#buttons + 1] = {
			button = {
				label   = RPD.textById(itemInPetInventory and "PetInventory_TakeAll" or "PetInventory_GiveAll"),
				onClick = function()
					wndPetQuantity.transfer(item, hero, pet, maxQty, itemInPetInventory)
				end,
			},
		}
	end

	buttons[#buttons + 1] = {
		button = { label = RPD.textById("WndTradeItem_Cancel"), onClick = function() end },
	}

	local rows = {
		{ icon = item, title = RPD.JavaUtils:capitalize(item:toString()),
		  color = RPD.TradeHelper:titleColor(item) },
		{ text = item:info() },
		{ v = buttons },
	}

	return window.show{
		id        = "wndPetQuantity",
		width     = RPD.WndHelper:getLimitedWidth(RPD.RemixedDungeon:landscape() and 160 or 120),
		gap       = 2,
		maxHeight = RPD.WndHelper:getAlmostFullscreenHeight(),
		rows      = rows,
	}
end

function wndPetQuantity.transfer(item, hero, pet, qty, itemInPetInventory)
	if itemInPetInventory then
		RPD.PetInventoryManager:takeItemFromPet(hero, pet, item, qty)
	else
		RPD.PetInventoryManager:giveItemToPet(hero, pet, item, qty)
	end
	-- the java one refreshed any open bag windows (WndBag.getInstance +
	-- heroBagInstance): the hero/java bag refresh lives in the manager now,
	-- the lua pet bag rebuilds here when it is open
	require "scripts.windows.wndPetBag".refresh(hero, pet)
end

return wndPetQuantity
