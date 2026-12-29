---
-- This file is part of Remixed Pixel Dungeon.
--
-- The per-item alchemy dialog (was the java WndItemAlchemy): recipes that
-- use the tapped item as an ingredient, as sprite rows (inputs on the left,
-- outputs on the right, dimmed when missing from the hero's inventory).
-- Selecting a recipe shows its colored description and enables the
-- Transmute buttons; executing consumes the ingredients (upgraded carcasses
-- count their multiplier) and drops the outputs at the hero. Java side:
-- Item AC_ALCHEMY triggers ScriptedWindow.show("wndItemAlchemy", item, chr).
--
-- The window re-shows itself on selection/execution (the tradeItem
-- pattern): a scripted window is built once from its spec, so state changes
-- rebuild it - the selected recipe index is passed back in.
--

local RPD     = require "scripts/lib/commonClasses"
local alchemy = require "scripts/lib/alchemy"
local window  = require "scripts/lib/window"

local wndItemAlchemy = {}

-- "[green:name]" style markup, the java Text.color helper output.
-- inputs green (red for remains), outputs green / red remains / purple mobs,
-- lowercased - the java description builder
local function colored(kind)
	local name
	if alchemy.entityType(kind) == "mob" then
		name = RPD.MobFactory:mobByName(kind):name()
	else
		name = RPD.ItemFactory:itemByName(kind):name()
	end
	name = name:lower()
	local color = "green"
	if kind:lower():find("remains") then
		color = "red"
	elseif alchemy.entityType(kind) == "mob" then
		color = "purple"
	end
	return RPD.format("[{0}:{1}]", color, name)
end

local function description(recipe)
	local parts = {}
	for i, item in ipairs(recipe.input) do
		if i > 1 then
			parts[#parts + 1] = "+"
		end
		parts[#parts + 1] = colored(item.name)
		if item.count > 1 then
			parts[#parts] = RPD.format("{0} x{1}", parts[#parts], item.count)
		end
	end
	for i, item in ipairs(recipe.outputs) do
		parts[#parts + 1] = (i == 1) and "=" or "+"
		parts[#parts + 1] = colored(item.name)
		if item.count > 1 then
			parts[#parts] = RPD.format("{0} x{1}", parts[#parts], item.count)
		end
	end
	return RPD.format("WndItemAlchemy_Recipe", RPD.join(parts, " "))
end

-- a recipe as a tappable sprite row: input sprites bright when the hero owns
-- enough of them, output sprites always dim (the java RecipeListItem look)
local function spriteRow(recipe, inv)
	local entries = {}
	for _, item in ipairs(recipe.input) do
		entries[#entries + 1] = {
			item  = RPD.ItemFactory:itemByName(item.name),
			count = item.count,
			owned = (inv[item.name] or 0) > 0, -- java dimmed by possession, not sufficiency
		}
	end
	for _, item in ipairs(recipe.outputs) do
		if alchemy.entityType(item.name) == "mob" then
			entries[#entries + 1] = { mob = item.name, count = item.count, owned = false }
		else
			entries[#entries + 1] = { item = RPD.ItemFactory:itemByName(item.name), count = item.count, owned = false }
		end
	end
	return { sprites = entries, gap = -2 } -- the caller sets row.onClick
end

-- the multiplicity ladder stays enabled only while the inventory covers it
local function canExecute(recipe, inv, times)
	for _, item in ipairs(recipe.input) do
		if (inv[item.name] or 0) < item.count * times then
			return false
		end
	end
	return true
end

function wndItemAlchemy.show(baseItem, chr, selectedIdx)
	selectedIdx = selectedIdx or 0

	local width    = RPD.RemixedDungeon:landscape() and 150 or 110
	local inv      = alchemy.inventory(chr)
	local withItem = {}
	for _, recipe in ipairs(alchemy.withItem(baseItem:getEntityKind())) do
		if alchemy.hasIngredients(recipe, inv) then
			withItem[#withItem + 1] = recipe
		end
	end

	local rows = {}
	rows[#rows + 1] = {
		text     = RPD.format("WndItemAlchemy_Title", baseItem),
		size     = "title",
		color    = 0xCC33FF,
		maxWidth = width - 4,
	}
	if #withItem == 0 then
		rows[#rows + 1] = { text = RPD.textById("WndItemAlchemy_NoRecipes"), maxWidth = width - 4 }
	else
		local scrollRows = {}
		for i, recipe in ipairs(withItem) do
			local row = spriteRow(recipe, inv)
			row.onClick = function()
				if selectedIdx ~= i then
					wndItemAlchemy.show(baseItem, chr, i)
				end
			end
			scrollRows[#scrollRows + 1] = row
		end
		-- flexible scroll zone (no h): absorbs the maxHeight deficit in
		-- portrait, where the stacked action rows push content past the cap -
		-- a fixed-height zone just got the bottom buttons clipped instead
		rows[#rows + 1] = { scroll = { rows = scrollRows, gap = 1 } }
	end

	local selected = withItem[selectedIdx]
	if selected then
		rows[#rows + 1] = { text = description(selected), maxWidth = width - 8 }
	else
		rows[#rows + 1] = { text = RPD.textById("WndItemAlchemy_SelectRecipe"), maxWidth = width - 8 }
	end
	-- the wrapped description's last line sat flush on the button row (the
	-- box gap is 1px, the descenders hung under the buttons, bd xm5y)
	rows[#rows + 1] = { pad = 2 }

	-- consume + produce; re-show while any recipe for this item stays brewable
	local function transmute(times)
		if not selected or not alchemy.execute(chr, selected, times) then
			return
		end
		local left = alchemy.inventory(chr)
		for _, recipe in ipairs(alchemy.withItem(baseItem:getEntityKind())) do
			if alchemy.hasIngredients(recipe, left) then
				wndItemAlchemy.show(baseItem, chr, 0)
				return
			end
		end
	end

	local enabled = selected ~= nil
	local noop    = { input = {} }
	local actionButtons = {
		{ button = { label = RPD.textById("WndItemAlchemy_Transmute"),
		             onClick = function() transmute(1) end,
		             enabled = enabled, width = "auto" } },
		{ button = { label = "x5", onClick = function() transmute(5) end,
		             enabled = enabled and canExecute(selected or noop, inv, 5), width = "auto" } },
		{ button = { label = "x10", onClick = function() transmute(10) end,
		             enabled = enabled and canExecute(selected or noop, inv, 10), width = "auto" } },
		{ button = { label = "x50", onClick = function() transmute(50) end,
		             enabled = enabled and canExecute(selected or noop, inv, 50), width = "auto" } },
	}
	-- long-locale Transmute labels overflow the row and the HBox spreads the
	-- buttons into each other (the tilesKind wart) - stack them in portrait
	if RPD.RemixedDungeon:landscape() then
		rows[#rows + 1] = { h = actionButtons, align = "width", gap = 1 }
	else
		for _, ab in ipairs(actionButtons) do
			ab.button.width = width - 4 -- padX*2: full window width
			rows[#rows + 1] = ab
		end
	end

	-- content-sized: portrait stacks the 4 action buttons (~76px of rows),
	-- a fixed height left them sticking out of the window in every locale
	return window.show{
		id        = "wndItemAlchemy",
		width     = width,
		maxHeight = RPD.WndHelper:getFullscreenHeight() - 24,
		padX      = 2,
		gap       = 1,
		rows      = rows,
	}
end

return wndItemAlchemy
