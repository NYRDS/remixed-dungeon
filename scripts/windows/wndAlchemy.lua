---
-- This file is part of Remixed Pixel Dungeon.
--
-- The alchemy codex (was the java WndAlchemy): every known recipe in a
-- scrollable sprite list over the procedural transmutation-circle FX.
-- Selecting a recipe tints its row bright and seeds the circle; Execute
-- brews it (the java Execute button was a TODO stub - this one works, the
-- machinery lives in scripts/lib/alchemy.lua). Java side: the in-game menu
-- (WndInGameMenu) triggers ScriptedWindow.show("wndAlchemy").
--

local RPD     = require "scripts/lib/commonClasses"
local alchemy = require "scripts/lib/alchemy"
local window  = require "scripts/lib/window"

local RemixedDungeon = luajava.bindClass("com.nyrds.platform.game.RemixedDungeon")

local wndAlchemy = {}

-- a recipe as a tappable sprite row: sprites bright when the hero owns
-- enough (all bright when this row is the selected one), dim otherwise
local function spriteRow(recipe, inv, selected)
	local entries = {}
	for _, item in ipairs(recipe.input) do
		entries[#entries + 1] = {
			item  = RPD.ItemFactory:itemByName(item.name),
			count = item.count,
			owned = selected or (inv[item.name] or 0) > 0,
		}
	end
	for _, item in ipairs(recipe.outputs) do
		if alchemy.entityType(item.name) == "mob" then
			entries[#entries + 1] = { mob = item.name, count = item.count, owned = selected }
		else
			entries[#entries + 1] = { item = RPD.ItemFactory:itemByName(item.name), count = item.count, owned = selected }
		end
	end
	return { sprites = entries, gap = -2 }
end

-- selection re-shows the window (the tradeItem pattern): the rebuilt spec
-- carries the new selection highlight and the circle reseeds itself
function wndAlchemy.show(chr, selectedIdx)
	selectedIdx = selectedIdx or 0

	-- the java codex was fullscreen-sized (uiCamera +- 20px margins)
	local width = RPD.WndHelper:getFullscreenWidth()
	local inv   = alchemy.inventory(chr)
	local all   = alchemy.recipes()

	local rows = {}
	if #all == 0 then
		rows[#rows + 1] = { text = RPD.textById("WndItemAlchemy_NoRecipes") }
	else
		local scrollRows = {}
		for i, recipe in ipairs(all) do
			local row = spriteRow(recipe, inv, selectedIdx == i)
			row.onClick = function()
				wndAlchemy.show(chr, (selectedIdx == i) and 0 or i)
			end
			scrollRows[#scrollRows + 1] = row
		end
		rows[#rows + 1] = { scroll = { rows = scrollRows, gap = 1 } }
	end

	local selected = all[selectedIdx]

	-- the three action buttons side-by-side only fit landscape; in portrait
	-- (and long locales) the auto widths overflow and the HBox draws them on
	-- top of each other (the tilesKind wart) - stack them full-width there
	local actionButtons = {
		{ button = { label = "Execute Recipe", width = "auto", enabled = selected ~= nil,
		             onClick = function()
		                 if alchemy.execute(chr, selected, 1) then
		                     wndAlchemy.show(chr, 0)
		                 end
		             end } },
		{ button = { label = "Check Available", width = "auto",
		             onClick = function() require "scripts.windows.wndRecipeChecker".show(chr) end } },
		{ button = { label = "Close", width = "auto",
		             onClick = function() end } },
	}
	if RemixedDungeon:landscape() then
		rows[#rows + 1] = { h = actionButtons, align = "width" }
	else
		for _, ab in ipairs(actionButtons) do
			ab.button.width = width - 4 -- padX*2: full window width
			rows[#rows + 1] = ab
		end
	end

	local wnd = window.show{
		id        = "wndAlchemy",
		width     = width,
		padX      = 2,
		gap       = 2,
		maxHeight = RPD.WndHelper:getAlmostFullscreenHeight(),
		rows      = {
			{ text = "Alchemy Recipes", size = "title", color = 0xFFFF44 },
			{ v = rows },
		},
	}

	-- the FX behind the list (java: a TransmutationCircle at alpha .3,
	-- scale .4, centered, seeded with the selected recipe)
	local inputs, outputs = {}, {}
	if selected then
		for _, item in ipairs(selected.input) do
			inputs[#inputs + 1] = item.name
		end
		for _, item in ipairs(selected.outputs) do
			outputs[#outputs + 1] = item.name
		end
	end
	wnd:setCircle{ inputs = inputs, outputs = outputs }

	return wnd
end

return wndAlchemy
