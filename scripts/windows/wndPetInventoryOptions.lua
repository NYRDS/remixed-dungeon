---
-- This file is part of Remixed Pixel Dungeon.
--
-- The pet inventory entry menu (was the java WndPetInventoryOptions, windows
-- r2 s2): Give to Pet / Take from Pet / Manage. The give/take pickers stay
-- java WndBags (PetInventoryManager:showGiveWnd/showTakeWnd) until the WndBag
-- keystone slice; Manage opens the lua pet bag. Java side:
-- PetInventoryManager.openPetInventoryOptions (the CharUtils pet-inventory
-- action and the single-pet toolbar path).
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local wndPetInventoryOptions = {}

function wndPetInventoryOptions.show(hero, pet)
	return window.options{
		id      = "wndPetInventoryOptions",
		title   = RPD.JavaUtils:capitalize(pet:getName()),
		message = RPD.textById("PetInventory_Title"),
		options = {
			RPD.textById("PetInventory_GiveToPet"),
			RPD.textById("PetInventory_TakeFromPet"),
			RPD.textById("PetInventory_ViewManage"),
		},
		onSelect = function(index) -- 1-based
			if index == 1 then
				RPD.PetInventoryManager:showGiveWnd(hero, pet)
			elseif index == 2 then
				RPD.PetInventoryManager:showTakeWnd(hero, pet)
			else
				require "scripts.windows.wndPetBag".show(hero, pet)
			end
		end,
	}
end

return wndPetInventoryOptions
