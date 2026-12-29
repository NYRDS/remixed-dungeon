---
-- This file is part of Remixed Pixel Dungeon.
--
-- The brewable-now list (was the java WndRecipeChecker): recipes whose
-- ingredients the hero currently carries, as text rows. Java side: the
-- in-game menu and the alchemy codex trigger
-- ScriptedWindow.show("wndRecipeChecker").
--

local RPD     = require "scripts/lib/commonClasses"
local alchemy = require "scripts/lib/alchemy"
local window  = require "scripts/lib/window"

local wndRecipeChecker = {}

-- the java checker matched on the raw CLASS simple name, not the entity
-- kind - items migrated to data kinds make getEntityKind the canonical
-- name, so the matching goes through the alchemy inventory directly
local function displayName(kind)
	if alchemy.entityType(kind) == "mob" then
		local mob = RPD.MobFactory:mobByName(kind)
		if mob ~= nil then return mob:name() end
	else
		local item = RPD.ItemFactory:itemByName(kind)
		if item ~= nil then return item:name() end
	end
	return kind
end

local function recipeLine(recipe)
	local inputs = {}
	for i, item in ipairs(recipe.input) do
		inputs[i] = RPD.format("{0}x {1}", item.count, displayName(item.name))
	end
	local outputs = {}
	for i, item in ipairs(recipe.outputs) do
		outputs[i] = RPD.format("{0}x {1}", item.count, displayName(item.name))
	end
	return RPD.join(inputs, ", "), RPD.format("→ {0}", RPD.join(outputs, ", "))
end

function wndRecipeChecker.show(chr)
	local available = alchemy.available(alchemy.inventory(chr))

	local rows = {}
	if #available == 0 then
		rows[#rows + 1] = { text = RPD.textById("WndRecipeChecker_NoRecipes"), maxWidth = 116 }
	else
		local scrollRows = {}
		for _, recipe in ipairs(available) do
			local input, output = recipeLine(recipe)
			scrollRows[#scrollRows + 1] = {
				v = {
					{ text = input,  size = "regular", maxWidth = 100 },
					{ text = output, size = "regular", color = 0x4CAF50, maxWidth = 100 },
				},
			}
		end
		-- no fixed h: the flexible zone absorbs the maxHeight deficit (the
		-- 150px zone ran the window past a short landscape canvas)
		rows[#rows + 1] = { scroll = { rows = scrollRows, gap = 2 } }
	end

	return window.show{
		id        = "wndRecipeChecker",
		width     = RPD.WndHelper:getLimitedWidth(124), -- the portrait canvas is ~134 wide
		padX      = 2,
		gap       = 2,
		maxHeight = RPD.WndHelper:getAlmostFullscreenHeight(),
		rows      = {
			{ text = RPD.textById("WndRecipeChecker_Title"), size = "title", color = 0xCC33FF },
			-- not nested in a v box: the flexible zone must belong to the
			-- window body to take the cap
			rows[1],
		},
	}
end

return wndRecipeChecker
