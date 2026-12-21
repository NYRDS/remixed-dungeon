---
-- This file is part of Remixed Pixel Dungeon.
--
-- One item from the bag (was the java WndItem, windows r2 s4): the item
-- title bar (level tinted), description (+ the debug cooldown/owner line),
-- then one button per action the item offers its owner (withActions), filtered
-- by the owner's forbidden actions. An action runs through the java UseItem
-- wrapper (turn bookkeeping), closes the popup, then refreshes or hides the
-- open bag (java WndBag facade: updateItems / setLiveHidden) like the java
-- button did. Java side: the lua bag taps route here with actions; WndRanking
-- shows the info-only shape; MapItemAction shows actions for a heap item.
--

local RPD     = require "scripts/lib/commonClasses"
local window  = require "scripts/lib/window"
local StringsManager = luajava.bindClass("com.nyrds.platform.util.StringsManager")

local wndItem = {}

local function refreshBagAfterAction(action)
	if RPD.CommonActions:hideBagOnAction(action) then
		RPD.WndBag:setLiveHidden()
	else
		RPD.WndBag:updateItems()
	end
end

function wndItem.show(item, actor, withActions)
	local rows = {
		{ icon = item, title = RPD.JavaUtils:capitalize(item:toString()) },
		{ text = item:info() },
	}

	-- the item level tint (TradeHelper.titleColor: 0 = none - hardlight(0)
	-- would paint the title black, the java WndItem only tinted level != 0)
	local titleColor = RPD.TradeHelper:titleColor(item)
	if titleColor ~= 0 then
		rows[1].color = titleColor
	end

	-- the java debug line appended to the info (cooldown + owner kind)
	if RPD.Util:isDebug() then
		local cd = item:cooldown()
		if cd < RPD.Util.BIG_FLOAT / 2 then
			rows[2] = { text = string.format("%s\ncooldown %.1f\nowner %s", item:info(),
			                                cd, item:getOwner():getEntityKind()) }
		end
	end

	local buttons = {}
	if withActions and actor:isAlive() then
		-- the actions the item offers (java: item.actions(owner), a lua table
		-- via actions_l), minus the owner's class-forbidden ones
		local actions = item:actions_l(actor) -- a lua table (LuaUtils conversion)
		for i = 1, #actions do
			local action = actions[i]
			if not actor:getHeroClass():forbidden(action) then
				buttons[#buttons + 1] = {
					button = {
						label = StringsManager:maybeId(action),
						onClick = function()
							RPD.ItemUtils:useItemAction(item, actor, action)
							refreshBagAfterAction(action)
						end,
					},
				}
			end
		end
	end

	if #buttons > 0 then
		-- the java WndItem flows the action buttons side-by-side (VHBox rows
		-- that evenly fill the width): up to three per row. Portrait (a 120
		-- wide window) keeps two per row - thirds left ~30px per label and
		-- long-locale actions broke mid-word ("ВЫЛОЖ/ИТЬ", bd lsb9)
		local perRow = RPD.RemixedDungeon:landscape() and 3 or 2
		for i = 1, #buttons, perRow do
			local count = math.min(perRow, #buttons - i + 1)
			local widthKey
			if count == 1 then widthKey = nil -- full width (the default)
			elseif count == 2 then widthKey = "half"
			else widthKey = "thirds" end
			local rowButtons = {}
			for j = i, i + count - 1 do
				local b = buttons[j].button
				b.width = widthKey
				rowButtons[#rowButtons + 1] = { button = b }
			end
			rows[#rows + 1] = { h = rowButtons }
		end
	end

	return window.show{
		id        = "wndItem",
		width     = RPD.WndHelper:getLimitedWidth(RPD.RemixedDungeon:landscape() and 160 or 120),
		gap       = 2,
		maxHeight = RPD.WndHelper:getAlmostFullscreenHeight(),
		rows      = rows,
	}
end

return wndItem
