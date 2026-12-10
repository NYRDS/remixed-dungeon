---
-- This file is part of Remixed Pixel Dungeon.
--
-- The pet inventory manager (was the java WndPetBag, windows r2 s2): the
-- pet's equipped slots + backpack as a bag grid over an HP-tinted title.
-- Tapping an item opens the quantity picker (stacks) or the pet item popup
-- (single items); the bag itself stays open behind the popup. Transfers and
-- turn bookkeeping: java PetInventoryManager. Java side:
-- PetInventoryManager.openPetInventoryOptions ("View/Manage") and
-- WndPetSelect route here via ScriptedWindow.show.
--
-- Deliberate deviations from the java window:
-- - the title line takes the HP color whole (the java one tinted only the
--   current-HP number; ScriptedWindow texts are single-color)
-- - placeholder/empty grid cells are not tappable (the java one opened the
--   pet item popup for placeholder items too; those carried no actions)
--

local RPD          = require "scripts/lib/commonClasses"
local window       = require "scripts/lib/window"
local petInventory = require "scripts/lib/petInventory"

local wndPetBag = {}

function wndPetBag.show(hero, pet)
	local cols          = RPD.RemixedDungeon:landscape() and 6 or 4
	local cells, rows   = petInventory.gridCells(pet, cols)
	local title         = petInventory.hpTitle(pet)

	local onCell = function(index)
		local cell = cells[index]
		local item = cell and cell.item
		if item ~= nil and item:valid() then
			if item:quantity() > 1 then
				require "scripts.windows.wndPetQuantity".show(item, hero, pet)
			else
				require "scripts.windows.wndPetItem".show(hero, pet, item)
			end
		end
	end

	local wnd = window.show{
		id        = "wndPetBag",
		width     = petInventory.bagWidth(cols),
		gap       = 2,
		maxHeight = RPD.WndHelper:getAlmostFullscreenHeight(),
		rows      = {
			{ text = title.text, size = "title", color = title.color, align = "center" },
			{ scroll = { rows = { { grid = { cells = cells, cols = cols, rows = rows,
			                                onCell = onCell } } } } },
		},
	}

	return wnd
end

-- the java bag rebuilt in place on every change (updateItems); the scripted
-- windows rebuild instead: hide the open bag (and any leftover pet popups -
-- the new bag must not end up under a stale one) and show a fresh one.
-- Called from the pet item/quantity popups after their action ran.
function wndPetBag.refresh(hero, pet)
	local registry = _G.ScriptedWindows or {}
	for _, id in ipairs({ "wndPetItem", "wndPetQuantity", "wndPetBag" }) do
		local w = registry[id]
		if w ~= nil then
			w:hide()
		end
	end
	wndPetBag.show(hero, pet)
end

return wndPetBag
