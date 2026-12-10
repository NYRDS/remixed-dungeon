---
-- This file is part of Remixed Pixel Dungeon.
--
-- One pet-inventory item (was the java WndPetItem, windows r2 s2): the item
-- title bar + info over the pet-specific action buttons - Take/Give/Equip/
-- Unequip depending on which inventory holds the item. Actions run through
-- the java UseItem wrapper (PetInventoryManager:useItemAction, turn
-- bookkeeping included), then the open pet bag is rebuilt.
--
-- Deliberate deviation from the java window: the action buttons stack
-- full-width (the java VHBox wrapped short buttons two per row; 1-2 buttons
-- here, the stacked shape is the r5 tileskind precedent).
--

local RPD     = require "scripts/lib/commonClasses"
local window  = require "scripts/lib/window"

local wndPetItem = {}

local function refreshBagAfterAction(hero, pet, actionId)
	-- CommonActions.hideBagOnAction is false for every pet action - the java
	-- window refreshed the open bag instead of hiding it
	if RPD.CommonActions:hideBagOnAction(actionId) then
		return
	end
	require "scripts.windows.wndPetBag".refresh(hero, pet)
end

function wndPetItem.show(hero, pet, item)
	local itemInPetInventory = pet:getBelongings().backpack.items:contains(item)
	                          or pet:getBelongings():isEquipped(item)

	-- pet-specific actions (java addPetActions): equipped -> unequip,
	-- pet backpack -> take + equip, hero backpack -> give (unequipped only)
	local actions = {}
	if itemInPetInventory then
		if pet:getBelongings():isEquipped(item) then
			actions[#actions + 1] = { action = "EquipableItem_ACUnequip", actor = pet }
		else
			actions[#actions + 1] = { action = "PetInventory_ACTakeFromPet", actor = pet }
			-- java gate: the item maps to a pet slot and the slot is not blocked
			-- (STR requirements are checked again at equip time)
			if item.equipBadge ~= nil and item:equipBadge(pet:getBelongings()) ~= "" then
				actions[#actions + 1] = { action = "EquipableItem_ACEquip", actor = pet }
			end
		end
	else
		if not hero:getBelongings():isEquipped(item) then
			actions[#actions + 1] = { action = "PetInventory_ACGiveToPet", actor = hero }
		end
	end

	local buttons = {}
	for _, entry in ipairs(actions) do
		buttons[#buttons + 1] = {
			button = {
				label   = RPD.textById(entry.action),
				onClick = function()
					RPD.PetInventoryManager:useItemAction(item, entry.actor, entry.action)
					refreshBagAfterAction(hero, pet, entry.action)
				end,
			},
		}
	end

	local rows = {
		{ icon = item, title = RPD.JavaUtils:capitalize(item:toString()),
		  color = RPD.TradeHelper:titleColor(item) },
		{ text = item:info() },
		{ v = buttons },
	}

	-- the java debug line appended to the info (cooldown + owner kind)
	if RPD.Util:isDebug() then
		local cd = item:cooldown()
		if cd < RPD.Util.BIG_FLOAT / 2 then
			rows[2] = { text = string.format("%s\ncooldown %.1f\nowner %s", item:info(),
			                                cd, item:getOwner():getEntityKind()) }
		end
	end

	return window.show{
		id        = "wndPetItem",
		width     = RPD.WndHelper:getLimitedWidth(RPD.RemixedDungeon:landscape() and 160 or 120),
		gap       = 2,
		maxHeight = RPD.WndHelper:getAlmostFullscreenHeight(),
		rows      = rows,
	}
end

return wndPetItem
