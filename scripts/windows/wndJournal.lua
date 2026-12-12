---
-- This file is part of Remixed Pixel Dungeon.
--
-- The journal (was the java WndJournal, windows r2 s3): two tabs - the
-- visited levels (feature name + depth number + depth icon, the current
-- depth highlighted) and the logbook (colored multiline entries, scrolled to
-- the latest). Java side: charWnd's Journal button and the StatsTab route
-- here via ScriptedWindow.show.
--

local RPD     = require "scripts/lib/commonClasses"
local window  = require "scripts/lib/window"
local Icons   = luajava.bindClass("com.watabou.pixeldungeon.ui.Icons")
local Journal = luajava.bindClass("com.watabou.pixeldungeon.Journal")
local Logbook = luajava.bindClass("com.watabou.pixeldungeon.Logbook")

local wndJournal = {}

local WIDTH = 120

local function levelsTab()
	local records = Journal.records
	local list = {}
	for i = 1, records:size() do
		list[i] = records:toArray()[i]
	end
	-- java compareTo: another.depth - depth (deepest first)
	table.sort(list, function(a, b) return a.depth > b.depth end)

	local rows = {}
	for i = 1, #list do
		local rec = list[i]
		local current = rec.depth == RPD.Dungeon.depth
		rows[#rows + 1] = {
			icontext = {
				text      = RPD.StringsManager:maybeId(rec.feature),
				textRight = tostring(rec.depth),
				icon      = Icons:get(Icons.DEPTH), -- a fresh Image per row (a Gizmo has one parent)
				iconSide  = "right",
				color     = current and 0xCC33FF or 0xFFFFFF,
			},
		}
	end
		-- both tabs scroll (the java twin scrolled the logbook to the
		-- latest entry): without the zone a long locale's page outgrows the
		-- maxHeight-capped window and its bottom rows are cut
		return { title = RPD.textById("WndJournal_Levels"),
		         rows = { { scroll = { rows = rows } } } }
end

local function logbookTab()
	local entries = Logbook.logbookEntries

	local rows = {}
	local arr = entries:toArray()
	for i = 1, entries:size() do
		local rec = arr[i]
		rows[#rows + 1] = { text = rec.text, color = rec.color, maxWidth = WIDTH }
	end
	return { title = RPD.textById("WndJournal_Logbook"),
	         rows = { { scroll = { rows = rows } } } }
end

function wndJournal.show()
	local levels = levelsTab()
	local logbook = logbookTab()

	return window.show{
		id        = "wndJournal",
		width     = WIDTH,
		padX      = 2,
		maxHeight = RPD.WndHelper:getFullscreenHeight() - 24,
		rows      = {
			{ text = RPD.textById("WndJournal_Title"), size = "title", color = 0xCC33FF, align = "center" },
		},
		tabs      = { levels, logbook },
	}
end

return wndJournal
