---
-- This file is part of Remixed Pixel Dungeon.
--
-- One buff description (was the java WndBuffInfo, windows r2 s3): the large
-- buff icon + name over the description text. Java side: CharUtils
-- :showBuffInfo and the BuffIndicator tap route here via ScriptedWindow.show.
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local wndBuffInfo = {}

local WIDTH = 100

function wndBuffInfo.show(buff)
	local rows = {}
	local icon = RPD.CharUtils:buffIcon(buff)
	if icon ~= nil then
		rows[#rows + 1] = { icon = icon, title = buff:name() }
	else
		rows[#rows + 1] = { text = buff:name(), size = "title" }
	end
	rows[#rows + 1] = { text = buff:desc() }

	return window.show{
		id    = "wndBuffInfo",
		width = WIDTH,
		gap   = 2,
		rows  = rows,
	}
end

return wndBuffInfo
