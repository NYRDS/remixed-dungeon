---
-- This file is part of Remixed Pixel Dungeon.
--
-- The hero spellbook (was the java WndHeroSpells + SpellButton, windows r2
-- s3): skill level + mastery icon title, then the castable spells as icon
-- buttons with cooldown shading, spread per row like the java VHBox. A tap
-- routes through java SpellHelper:onSpellTap - the quickslot selection flow
-- hands the spell to the java listener, plain tapping opens wndSpellInfo.
-- Long tap = quickslot binding (java SpellButton.onLongClick) is dropped:
-- the spec has no long-press; the quickslot long-press entry point
-- (GameScene.selectSpell) covers the binding flow. Java side:
-- Toolbar (browse) and GameScene.selectSpell (quickslot) route here.
--

local RPD         = require "scripts/lib/commonClasses"
local window      = require "scripts/lib/window"
local Icons       = luajava.bindClass("com.watabou.pixeldungeon.ui.Icons")

local wndHeroSpells = {}

local WIDTH = 120

function wndHeroSpells.show(hero, listener)
	local affinity = hero:getHeroClass():getMagicAffinity()

	local rows = {
		{ text = RPD.format("{0}: {1}", RPD.textById("WndHero_SkillLevel"), hero:skillLevel()),
		  size = "title", color = 0xCC33FF, align = "center" },
		{ icon = RPD.SpellHelper:masteryIcon(affinity),
		  title = RPD.SpellHelper:getMasteryTitleByAffinity(affinity) },
	}

	-- spells the hero may use at the current skill level, rows of icon
	-- buttons spread edge to edge (the java VHBox Width-align rows)
	local spells = {}
	local spellNames = RPD.SpellFactory:getSpellsByAffinity(affinity)
	for i = 0, spellNames:size() - 1 do
		local spell = RPD.SpellFactory:getSpellByName(spellNames:get(i))
		if spell:level() <= hero:skillLevel() then
			spells[#spells + 1] = spell
		end
	end

	local perRow = 5
	for start = 1, #spells, perRow do
		local rowButtons = {}
		for i = start, math.min(start + perRow - 1, #spells) do
			local spell = spells[i]
			rowButtons[#rowButtons + 1] = {
				imageButton = {
					icon     = spell:image(),
					cooldown = spell:getCooldownFactor(hero),
					onClick  = function()
						RPD.SpellHelper:onSpellTap(spell, hero, listener)
					end,
				},
			}
		end
		rows[#rows + 1] = { h = rowButtons, align = "width" }
	end

	return window.show{
		id    = "wndHeroSpells",
		width = WIDTH,
		gap   = 4,
		rows  = rows,
	}
end

return wndHeroSpells
