---
-- This file is part of Remixed Pixel Dungeon.
--
-- One spell description (was the java WndSpellInfo, windows r2 s3): the
-- spell icon + name, description, mana cost and the target-icon cast button.
-- The cast runs through java SpellHelper:castSpell (hero.nextAction(new
-- UseSpell(spell))). Java side: SpellHelper:onSpellTap routes here.
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"
local Icons  = luajava.bindClass("com.watabou.pixeldungeon.ui.Icons")

local wndSpellInfo = {}

local WIDTH = 100

function wndSpellInfo.show(spell, hero)
	local rows = {
		{ icon = spell:image(), title = spell:name() },
		{ text = spell:desc() },
		{ text = RPD.format("{0}{1}", RPD.textById("Mana_Cost"), spell:spellCost()) },
		{
			imageButton = {
				icon     = Icons:get(Icons.BTN_TARGET),
				onClick  = function()
					-- the java window hid itself and its owner before the
					-- targeting started; left open they covered the crosshair
					-- and swallowed the arrows and Enter
					local registry = _G.ScriptedWindows or {}
					for _, id in ipairs({ "wndSpellInfo", "wndHeroSpells" }) do
						local w = registry[id]
						if w ~= nil then
							w:hide()
						end
					end
					RPD.SpellHelper:castSpell(hero, spell)
				end,
			},
		},
	}

	return window.show{
		id    = "wndSpellInfo",
		width = WIDTH,
		gap   = 2,
		rows  = rows,
	}
end

return wndSpellInfo
