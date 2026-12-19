---
-- This file is part of Remixed Pixel Dungeon.
--
-- The bag window (was the java WndBag + ItemButton + BagTab, windows r2 s4):
-- title, the hero's bag tabs (sprite tabs, one grid per bag), the item grid
-- with the mode filter, equip-slot placeholders, empty-slot padding and the
-- gold slot. Tapping routes to the java listener when one is attached (the
-- selection modes), else opens the item popup; long press binds a quickslot
-- when no listener is attached. Java side: the WndBag shell holds the Mode
-- enum + Listener interface (Remixed RPG createProxies/binds both) and the
-- live-bag state (refresh, the missile-equip dimming); every java opener
-- routes through WndBag.select/selectLastBag.
--
-- Deliberate deviations from the java window:
-- - the window body scrolls (the java one sized a fixed grid viewport);
--   the cell math (28px slots, 4/6 columns, reserved rows) is the same
--

local RPD         = require "scripts/lib/commonClasses"
local window      = require "scripts/lib/window"
local Icons       = luajava.bindClass("com.watabou.pixeldungeon.ui.Icons")

local wndBag = {}

local SLOT   = 28 -- the java WndBag.SLOT_SIZE
local MARGIN = 1

-- the java bag-grid row reserve: BACKPACK_SIZE (18) + 4 equipped + 1
local GRID_ROWS_BASE = 23

-- the java BagTab icons
local function bagTabIcon(bag)
	local kind = bag:getEntityKind()
	if kind == "SeedPouch" then return Icons:get(Icons.SEED_POUCH) end
	if kind == "ScrollHolder" then return Icons:get(Icons.SCROLL_HOLDER) end
	if kind == "WandHolster" then return Icons:get(Icons.WAND_HOLSTER) end
	if kind == "PotionBelt" then return Icons:get(Icons.POTIONS_BELT) end
	if kind == "Keyring" then return Icons:get(Icons.KEYRING) end
	if kind == "Quiver" then return Icons:get(Icons.QUIVER) end
	return Icons:get(Icons.BACKPACK)
end

local function isHero(chr)
	return chr:getHeroClass():name() ~= "NONE"
end

-- the equip-slot cell (java placeEquipped): the item, or the empty-slot
-- placeholder - LOCKED when the slot is blocked, else the slot's own icon
local function equippedCell(item, slotName, placeholder, belongings, mode, entityNames)
	if item ~= nil and item:getEntityKind() ~= "DummyItem" and item:valid() then
		return { item = item, enabled = RPD.WndBag:modeEnables(item, mode, entityNames) }
	end
	if belongings:slotBlocked(slotName) then
		return { placeholder = "LOCKED" }
	end
	return { placeholder = placeholder }
end

-- one bag's grid cells (java WndBag.placeItems): equipped first (heroes),
-- backpack items (no gold), empty-slot padding (margin 5), gold last.
-- viewer = the Char the strength-requirement tint reads against (the shop
-- buy lists display the SELLER's items but must read against the buying
-- hero, bd bug1) - nil evaluates against the item's owner, as before
local function bagCells(owner, bag, mode, entityNames, viewer)
	local cells  = {}
	local hero   = isHero(owner)
	local belongings = owner:getBelongings()
	local count  = 0
	local gold   = nil

	if hero then
		cells[#cells + 1] = equippedCell(belongings.weapon,   "WEAPON",        "RIGHT_HAND", belongings, mode, entityNames)
		cells[#cells + 1] = equippedCell(belongings.armor,    "ARMOR",         "BODY",       belongings, mode, entityNames)
		cells[#cells + 1] = equippedCell(belongings.leftHand, "LEFT_HAND",     "LEFT_HAND",  belongings, mode, entityNames)
		cells[#cells + 1] = equippedCell(belongings.ring1,    "ARTIFACT",      "ARTIFACT",   belongings, mode, entityNames)
		cells[#cells + 1] = equippedCell(belongings.ring2,    "LEFT_ARTIFACT", "ARTIFACT",   belongings, mode, entityNames)
		count = 5
	end

	local items = bag.items
	local arr = items:toArray()
	for i = 1, items:size() do
		local item = arr[i]
		-- Gold's entityKind falls back to "Item" (no kind/family), so the
		-- string check alone never matches; the gold texture path identifies it
		if item:getEntityKind() == "Gold" or item:imageFile() == "items/gold.png" then
			gold = item
		else
			cells[#cells + 1] = { item = item, enabled = RPD.WndBag:modeEnables(item, mode, entityNames), viewer = viewer }
			count = count + 1
		end
	end

	-- empty-slot padding: the java margin is 5 (the equipped row)
	while count - 5 < bag:getSize() do
		cells[#cells + 1] = { empty = true }
		count = count + 1
	end

	-- the java grid reserves every backpack row: pad to the full grid minus
	-- the gold slot, blanks when the padding was overflowed, gold last
	local cols = RPD.RemixedDungeon:landscape() and 6 or 4
	local rows = math.ceil(GRID_ROWS_BASE / cols)
	local total = rows * cols
	while #cells < total - 1 do
		cells[#cells + 1] = { blank = true }
	end
	if gold ~= nil then
		cells[total] = { item = gold }
	else
		cells[total] = { empty = true }
	end

	return cells, cols, rows
end

function wndBag.show(owner, bag, listener, mode, title, entityNames)
	local cols = RPD.RemixedDungeon:landscape() and 6 or 4
	local width = RPD.WndHelper:getLimitedWidth(SLOT * cols + MARGIN * (cols - 1))
	local hero = isHero(owner)

	-- the tap routing (java ItemButton.onClick): a listener gets the item and
	-- the bag hides first outside the shop modes (the shop keeps it open
	-- under the trade dialog); no listener opens the item popup - the bag
	-- itself never closes here
	local function cellTap(cells, index)
		local cell = cells[index]
		local item = cell and cell.item
		if item == nil or not item:valid() or cell.enabled == false then
			return
		end
		if listener ~= nil then
			if RPD.WndBag:hideOnSelect(mode) then
				RPD.WndBag:setLiveHidden()
			end
			listener:onSelect(item, item:getOwner())
		else
			require "scripts.windows.wndItem".show(item, item:getOwner(), true)
		end
	end

	local function cellLong(cells, index)
		-- the java ItemButton.onLongClick: quickslot binding, no listener only
		if listener ~= nil then
			return
		end
		local cell = cells[index]
		local item = cell and cell.item
		if item ~= nil and item:valid() then
			-- the java one hid the bag first: it covers the quickslot bar the
			-- "select a slot" prompt points at, and its outside-tap blocker
			-- would eat the slot tap (bd r2hp)
			if RPD.WndBag:hideOnSelect(mode) then
				RPD.WndBag:setLiveHidden()
			end
			RPD.QuickSlot:selectSlotFor(item:quickSlotContent())
		end
	end

	-- the buy list displays the SELLER's items: the strength-requirement tint
	-- must read against the buying hero, not the item's owner (bd bug1).
	-- Declared BEFORE gridFor/pageFor - a local declared after the closure
	-- that references it compiles as a GLOBAL lookup and stays nil forever
	local viewer = nil
	if mode == RPD.BackpackMode.FOR_BUY then
		viewer = RPD.Dungeon.hero
	end

	-- each grid captures ITS OWN cells (the tab pages must not share state)
	local function gridFor(pageCells, pageCols, pageRows)
		return { grid = {
			cells      = pageCells,
			cols       = pageCols,
			rows       = pageRows,
			alchemy    = RPD.WndBag:modeShowsAlchemy(mode),
			onCell     = function(index) cellTap(pageCells, index) end,
			onCellLong = function(index) cellLong(pageCells, index) end,
		} }
	end

	local function pageFor(b)
		local pageCells, pageCols, pageRows = bagCells(owner, b, mode, entityNames, viewer)
		local pageTitle = title ~= nil and title or RPD.JavaUtils:capitalize(b:name())
		return {
			title = pageTitle,
			icon  = bagTabIcon(b),
			rows  = { gridFor(pageCells, pageCols, pageRows) },
		}
	end

	local spec = {
		id        = "wndBag",
		width     = width,
		gap       = 2,
		maxHeight = RPD.WndHelper:getAlmostFullscreenHeight(),
	}

	-- the java window title (violet, top center): the passed title or the
	-- selected bag's name; the FOR_BUY gold subtitle follows it
	local titleRow = {
		text = title ~= nil and title or RPD.JavaUtils:capitalize(bag:name()),
		size = "title", align = "center", color = 0xCC33FF, -- Window.TITLE_COLOR
	}

	if hero then
		-- one tab per bag (java: backpack + the six containers)
		local belongings = owner:getBelongings()
		local bagNames = { "PotionBelt", "SeedPouch", "ScrollHolder", "WandHolster", "Keyring", "Quiver" }
		local pages = { pageFor(belongings.backpack) }
		for _, name in ipairs(bagNames) do
			local sub = belongings:getItem(name)
			if sub ~= nil then
				pages[#pages + 1] = pageFor(sub)
			end
		end
		spec.tabs = pages
		spec.rows = { titleRow }
		-- the shop gold subtitle (java placeItems FOR_BUY branch)
		if mode == RPD.BackpackMode.FOR_BUY then
			spec.rows[2] = {
				text = RPD.format("WndBag_BuySubtitle", RPD.Dungeon.hero:gold()),
				size = "title", align = "center",
			}
		end
	else
		-- a mob's bag (the take-from-pet picker): no tabs
		local pageCells, pageCols, pageRows = bagCells(owner, bag, mode, entityNames, viewer)
		local pageRowsSpec = { titleRow }
		if mode == RPD.BackpackMode.FOR_BUY then
			pageRowsSpec[2] = {
				text = RPD.format("WndBag_BuySubtitle", RPD.Dungeon.hero:gold()),
				size = "title", align = "center",
			}
		end
		pageRowsSpec[#pageRowsSpec + 1] = gridFor(pageCells, pageCols, pageRows)
		spec.rows = pageRowsSpec
	end

	local wndRef
	spec.onHide = function()
		RPD.WndBag:clearLiveBag(wndRef)
	end

	local wnd = window.build(spec)
	wndRef = wnd
	RPD.GameScene:show(wnd)

	-- register for the java-side refresh/dim (WndBag.updateItems/setItemsActive)
	RPD.WndBag:setLiveBag(wnd, owner, bag, listener, mode, title, entityNames)

	return wnd
end

return wndBag
