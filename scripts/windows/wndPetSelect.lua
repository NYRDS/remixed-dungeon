---
-- This file is part of Remixed Pixel Dungeon.
--
-- The pet chooser (was the java WndPetSelect, windows r2 s2): one button per
-- pet ("Name HP: x/y"). With an item to give, selecting a pet transfers one
-- unit to it (java PetInventoryManager); without, it opens the pet bag. Java
-- side: PetInventoryManager.openPetSelect (the "Give to pet" item action and
-- the multi-pet toolbar path).
--

local RPD          = require "scripts/lib/commonClasses"
local window       = require "scripts/lib/window"
local petInventory = require "scripts/lib/petInventory"

local wndPetSelect = {}

function wndPetSelect.show(hero, itemToGive)
	local buttons = {}
	for _, pet in ipairs(petInventory.pets(hero)) do
		buttons[#buttons + 1] = {
			button = {
				label = petInventory.petButtonLabel(pet),
				onClick = function()
					if itemToGive ~= nil then
						RPD.PetInventoryManager:giveItemToPet(hero, pet, itemToGive)
					else
						require "scripts.windows.wndPetBag".show(hero, pet)
					end
				end,
			},
		}
	end

	return window.show{
		id    = "wndPetSelect",
		-- the java window was 120 wide, but its label-sized buttons overflowed
		-- it for long pet names (the label clipped both edges); a wider window
		-- keeps "Name HP: x/y" buttons intact
		width = RPD.WndHelper:getLimitedWidth(180),
		gap   = 2,
		rows  = {
			{ text = RPD.textById("WndPetSelect_Title"), size = "title", align = "center" },
			{ v = buttons },
		},
	}
end

return wndPetSelect
