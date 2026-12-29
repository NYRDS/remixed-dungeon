---
-- This file is part of Remixed Pixel Dungeon.
--
-- Shared helpers of the lua pet windows (was the java WndPetBag/WndPetSelect
-- family, windows r2 s2). Transfers and turn bookkeeping stay in the java
-- PetInventoryManager (giveItemToPet/takeItemFromPet/useItemAction); the
-- windows only render and route taps.
--

local RPD = require "scripts/lib/commonClasses"

local petInventory = {}

local PetInventoryManager = luajava.bindClass("com.nyrds.pixeldungeon.mechanics.PetInventoryManager")

function petInventory.pets(hero)
	-- java List -> lua table (luajava arrays index 1-based)
	local list = PetInventoryManager:getHeroPets(hero)
	local arr = list:toArray()
	local pets = {}
	for i = 1, list:size() do
		pets[i] = arr[i]
	end
	return pets
end

-- the pet bag title: "Name HP: cur/max" tinted by the HP state (the java one
-- tinted only the current-HP number; the whole line taking the color keeps
-- the same green/yellow/red signal, ScriptedWindow texts are single-color)
function petInventory.hpTitle(pet)
	local hp    = pet:hp()
	local maxHp = pet:ht()
	local color = 0x44FF44
	if hp < maxHp then
		color = hp > maxHp / 2 and 0xFFFF44 or 0xFF4444
	end
	-- ASCII-only capitalization: string.sub counts BYTES, sub(1, 1) of a
	-- Cyrillic/CJK name is half a code point and rendered as tofu boxes
	-- ("зомби" came out as 6 garbage glyphs). Non-ASCII mob names are
	-- capitalized by their translation already
	local name = pet:getName()
	if name:byte(1) ~= nil and name:byte(1) < 128 then
		name = RPD.format("{0}{1}", name:sub(1, 1):upper(), name:sub(2))
	end
	return {
		text  = RPD.format("{0} {1}", name, RPD.format("WndPetSelect_HP", hp, maxHp)),
		color = color,
	}
end

-- a select-button label: "Name HP: x/y" (java WndPetSelect.getPetDisplayName)
function petInventory.petButtonLabel(pet)
	return RPD.format("WndPetSelect_PetLabel", pet, pet:hp(), pet:ht())
end

-- the equippability badge of one grid cell (java EquipableItem.equipBadge):
-- an item that equips somewhere on this pet gets the green slot icon, one
-- that cannot equip right now the red warning; non-equipables stay bare
local function decorateBadge(cell, item, belongings)
	if item.equipBadge == nil then
		return
	end
	local badge = item:equipBadge(belongings)
	if badge ~= "" then
		cell.indicator      = badge
		cell.indicatorColor = item:equipBadgeOk(belongings) and 0x44FF44 or 0xFF4444
	end
end

-- one equipped-slot cell: the pet's item, or the empty-slot placeholder
-- (locked when the slot is blocked, else the slot's own placeholder icon)
function petInventory.equippedCell(item, slotName, placeholder, belongings)
	if item ~= nil and item:valid() then
		local cell = { item = item }
		decorateBadge(cell, item, belongings)
		return cell
	end
	if belongings:slotBlocked(slotName) then
		return { placeholder = "LOCKED" }
	end
	return { placeholder = placeholder }
end

-- the whole pet bag grid (java WndBag.placeItems + WndPetBag
-- clearAndReplaceItems): equipped items first, then the backpack (no gold),
-- empty-slot padding up to the bag's size + 5, and gold in the very last
-- grid position; a full bag overflows padding - those positions stay blank
function petInventory.gridCells(pet, cols)
	local belongings = pet:getBelongings()
	local cells      = {}

	cells[#cells + 1] = petInventory.equippedCell(belongings.weapon,       "WEAPON",        "RIGHT_HAND", belongings)
	cells[#cells + 1] = petInventory.equippedCell(belongings.armor,        "ARMOR",         "BODY",       belongings)
	cells[#cells + 1] = petInventory.equippedCell(belongings.leftHand,     "LEFT_HAND",     "LEFT_HAND",  belongings)
	cells[#cells + 1] = petInventory.equippedCell(belongings.ring1,        "ARTIFACT",      "ARTIFACT",   belongings)
	cells[#cells + 1] = petInventory.equippedCell(belongings.ring2,        "LEFT_ARTIFACT", "ARTIFACT",   belongings)

	local backpack = belongings.backpack
	local gold     = nil
	local count    = #cells

	for i = 0, backpack.items:size() - 1 do
		local item = backpack.items:get(i)
		if item:getEntityKind() == "Gold" then
			gold = item
		else
			local cell = { item = item }
			decorateBadge(cell, item, belongings)
			cells[#cells + 1] = cell
			count = count + 1
		end
	end

	-- empty-slot padding: the java margin is 5 (the equipped row)
	local backpackSize = backpack:getSize()
	while count - 5 < backpackSize do
		cells[#cells + 1] = { empty = true }
		count = count + 1
	end

	-- the java grid reserves every backpack row: pad to the full grid minus
	-- the gold slot, blanks when the padding was overflowed, gold last
	local rows = math.ceil((backpackSize + 4 + 1) / cols)
	local total = rows * cols
	while #cells < total - 1 do
		cells[#cells + 1] = { blank = true }
	end
	if gold ~= nil then
		cells[total] = { item = gold }
	else
		cells[total] = { empty = true }
	end

	return cells, rows
end

-- the bag window width: the java panel width (28px slots, 1px margins)
function petInventory.bagWidth(cols)
	return RPD.WndHelper:getLimitedWidth(28 * cols + (cols - 1))
end

return petInventory
