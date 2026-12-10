---
-- This file is part of Remixed Pixel Dungeon.
--
-- One LIBRARY knowledge category (was the java WndLibraryCatalogue +
-- LibraryListItem, windows r2 s3): the known entries of a category as
-- tappable icon+header rows in a scroll zone; a tap opens the entry's info
-- window (Library:infoWindow routes to the lua infoItem/charWnd shapes).
-- Java side: WndLibrary (still java) routes here via ScriptedWindow.show.
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local wndLibraryCatalogue = {}

local WIDTH = 112

function wndLibraryCatalogue.show(category, catalogueName)
	local knownMap = RPD.Library:getKnowledgeMap(category)

	-- java Map -> lua list (the iterator walk; luajava maps are not
	-- lua-pairs-able)
	local entries = {}
	local it = knownMap:entrySet():iterator()
	while it:hasNext() do
		local e = it:next()
		entries[#entries + 1] = { id = e:getKey(), level = e:getValue() }
	end
	table.sort(entries, function(a, b)
		local ha = RPD.Library:infoHeader(category, a.id).header:lower()
		local hb = RPD.Library:infoHeader(category, b.id).header:lower()
		return ha < hb
	end)

	local scrollRows = {}
	for _, entry in ipairs(entries) do
		local header = RPD.Library:infoHeader(category, entry.id)
		if header.header ~= nil and header.header ~= "" then
			local id = entry.id
			scrollRows[#scrollRows + 1] = {
				icontext = {
					icon    = header.icon,
					text    = header.header,
					onClick = function()
						RPD.GameScene:show(RPD.Library:infoWindow(category, id))
					end,
				},
			}
		end
	end

	return window.show{
		id        = "wndLibraryCatalogue",
		width     = WIDTH,
		padX      = 2,
		gap       = 1,
		maxHeight = RPD.WndHelper:getFullscreenHeight() - 32,
		rows      = {
			{ text = catalogueName, size = "medium", color = 0xCC33FF, align = "center" },
			{ scroll = { rows = scrollRows, gap = 1 } },
		},
	}
end

return wndLibraryCatalogue
