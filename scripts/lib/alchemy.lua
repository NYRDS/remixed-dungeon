---
-- This file is part of Remixed Pixel Dungeon.
--
-- The alchemy model (was the java AlchemyRecipes + AlchemyRecipe/InputItem/
-- OutputItem pods). Recipes are data: scripts/alchemy_recipes.json (authored
-- core recipes) and scripts/alchemy_resurrection.json (mob resurrection,
-- 5x carcass + N VileEssence -> mob, N generated once from the real mob stats
-- and committed as explicit data). Mods add recipes at load time through
-- RPD.AlchemyRecipes.registerRecipeFromLua - the java contract (name/count
-- tables, single string or {name,count} output list) is kept.
--
-- Mobs from mods that carry no static entry get their resurrection recipe
-- generated on first use from the same formula the committed table was
-- produced with (max(3, (exp + ht/10) / 3)), so mod mobs keep resurrecting.
--
-- Threading: the query functions are safe from any thread (the engine lock
-- serializes lua). The mutating ones (execute/craft) run on the caller's
-- thread - window callbacks are already on the UI thread, the debug craft
-- endpoint wraps the call in GameLoop.pushUiTaskAndWait.
--

local json = require "scripts/lib/json"

-- RPD resolves lazily: commonClasses.lua builds this module into its RPD
-- table (RPD.AlchemyRecipes) while still executing, so a top-level require
-- of it from here would be a require cycle
local RPD
local function R()
	if not RPD then
		RPD = require "scripts/lib/commonClasses"
	end
	return RPD
end

local alchemy = {}

local CARCASS_OF = "Carcass of "

-- registered recipes, ordered: authored json first, then resurrection data,
-- then mod registrations (the java load order - list windows show them so)
local recipes = nil

-- kinds exempt from resurrection (NPCs are filtered by name elsewhere):
-- summons/specials/shop furniture that must not come back as pets
local NON_RESURRECTABLE = {
	MirrorImage = true, Wraith = true, Skeleton = true, FetidRat = true,
	SuspiciousRat = true, PseudoRat = true, Ghost = true, Undead = true,
	Shopkeeper = true, TownShopkeeper = true, Sheep = true, Mimic = true,
	MimicPie = true, MimicAmulet = true, Statue = true, ArmoredStatue = true,
	GoldenStatue = true,
}

-- a recipe {input={{name,count}..}, outputs={{name,count}..}} keyed for
-- exact matching (carcass inputs normalized to the mob kind first)
local function inputKey(input)
	local names = {}
	for _, item in ipairs(input) do
		local name = item.name
		if name:sub(1, #CARCASS_OF) == CARCASS_OF then
			name = name:sub(#CARCASS_OF + 1)
		end
		names[#names + 1] = name .. " x" .. item.count
	end
	table.sort(names)
	return table.concat(names, "|")
end

-- accepts the registerRecipeFromLua shapes: "Kind" or {name=...,count=...}
-- (a bare string means count 1)
local function asItemEntry(entry)
	if type(entry) == "string" then
		return { name = entry, count = 1 }
	end
	if type(entry) == "table" and entry.name then
		return { name = entry.name, count = entry.count or 1 }
	end
	return nil
end

-- "item" | "mob" | "carcass" (carcass = mob kind in input disguise)
function alchemy.entityType(name)
	if name:sub(1, #CARCASS_OF) == CARCASS_OF and R().MobFactory:hasMob(name:sub(#CARCASS_OF + 1)) then
		return "carcass"
	end
	if R().ItemFactory:isValidItemClass(name) then
		return "item"
	end
	if R().MobFactory:hasMob(name) then
		return "mob"
	end
	return "item" -- backward-compatible default
end

local function entityValid(name)
	local kind = alchemy.entityType(name)
	if kind == "carcass" then
		return true
	end
	if kind == "item" then
		return R().ItemFactory:isValidItemClass(name) and R().ItemFactory:itemByName(name):valid()
	end
	return kind == "mob"
end

-- validate + append (java AlchemyRecipes.addRecipe contract: false on any
-- invalid entry, no partial registration)
-- the java class was sometimes colon-called from mod lua (obj:fn passes
-- the module table as the first argument) - shift the args back in that case
local function shiftSelf(first, ...)
	if first == alchemy then
		return ...
	end
	return first, ...
end

function alchemy.addRecipe(input, outputs)
	input, outputs = shiftSelf(input, outputs)
	local inList, outList = {}, {}
	for _, entry in ipairs(input) do
		local item = asItemEntry(entry)
		if not item or not entityValid(item.name) then
			return false
		end
		inList[#inList + 1] = item
	end
	if #inList == 0 then
		return false
	end
	for _, entry in ipairs(outputs) do
		local item = asItemEntry(entry)
		if not item or not entityValid(item.name) then
			return false
		end
		outList[#outList + 1] = item
	end
	if #outList == 0 then
		return false
	end

	recipes[#recipes + 1] = { input = inList, outputs = outList }
	return true
end

-- mod contract (java registerRecipeFromLua): output may be a single string
function alchemy.registerRecipeFromLua(input, output)
	input, output = shiftSelf(input, output)
	if type(output) == "string" then
		output = { output }
	end
	return alchemy.addRecipe(input, output)
end

function alchemy.clearRecipes()
	recipes = {}
end

local function appendResurrection(mobName, essence)
	alchemy.addRecipe(
		{ { name = CARCASS_OF .. mobName, count = 5 }, { name = "VileEssence", count = essence } },
		{ { name = mobName, count = 1 } })
end

-- mods register before the first query (their scripts run at load), so this
-- runs once after all sources are in: authored json, committed resurrection
-- table, then live generation for kinds neither file covers (mod mobs)
local function ensureLoaded()
	if recipes then
		return
	end
	recipes = {}

	local ok, coreJson = pcall(loadResource, "scripts/alchemy_recipes.json")
	if ok and coreJson then
		local data = json.decode(coreJson)
		for _, recipe in ipairs(data.recipes or {}) do
			alchemy.addRecipe(recipe.input or {}, recipe.outputs or {})
		end
	end

	local resOk, resJson = pcall(loadResource, "scripts/alchemy_resurrection.json")
	local resData = resOk and resJson and json.decode(resJson) or {}
	local covered = {}
	for _, recipe in ipairs(recipes) do
		for _, item in ipairs(recipe.outputs) do
			covered[item.name] = true
		end
	end
	for _, entry in ipairs(resData.resurrection_recipes or {}) do
		covered[entry.mob] = true
		appendResurrection(entry.mob, entry.essence)
	end

	-- mod-added kinds: same formula the committed table was generated with
	local it = R().MobFactory:getAllMobNames():iterator()
	while it:hasNext() do
		local name = it:next()
		if covered[name] or NON_RESURRECTABLE[name] or name:match("NPC$") then
			-- already data, or not resurrectable
		else
			local fine, mob = pcall(function() return R().MobFactory:mobByName(name) end)
			local essence = 5
			if fine and mob then
				local exp = mob.expForKill
				if not exp or exp < 1 then exp = 1 end
				local hpF = math.floor(mob:ht() / 10)
				if hpF < 1 then hpF = 1 end
				local req = math.floor((exp + hpF) / 3)
				essence = req > 3 and req or 3
			elseif name:find("King") or name:find("Boss") or name:find("Yog") then
				essence = 20
			elseif name:find("Elemental") or name:find("Golem") or name:find("Scorpio") or name:find("Tengu") then
				essence = 10
			end
			appendResurrection(name, essence)
		end
	end
end

function alchemy.recipes()
	ensureLoaded()
	return recipes
end

function alchemy.count()
	return #alchemy.recipes()
end

-- exact-match lookup (counts respected, carcasses normalized) - the java
-- getOutputForInput; returns the outputs table or nil
function alchemy.getOutputForInput(input)
	ensureLoaded()
	local key = inputKey(input)
	for _, recipe in ipairs(recipes) do
		if inputKey(recipe.input) == key then
			return recipe.outputs
		end
	end
	return nil
end

function alchemy.hasRecipe(input)
	return alchemy.getOutputForInput(input) ~= nil
end

-- debug get_recipe/craft lookup: order-independent NAME match, first hit
function alchemy.forIngredientNames(names)
	ensureLoaded()
	local wanted = {}
	for _, name in ipairs(names) do
		wanted[name] = true
	end
	for _, recipe in ipairs(recipes) do
		if #recipe.input == #names then
			local match = true
			for _, item in ipairs(recipe.input) do
				if not wanted[item.name] then
					match = false
					break
				end
			end
			if match then
				return recipe
			end
		end
	end
	return nil
end

function alchemy.withItem(kind)
	ensureLoaded()
	local found = {}
	for _, recipe in ipairs(recipes) do
		for _, item in ipairs(recipe.input) do
			if item.name == kind then
				found[#found + 1] = recipe
				break
			end
		end
	end
	return found
end

-- the alchemy inventory: kind -> total units, carcass stacks count their
-- upgradeMultiplier (an upgraded carcass is worth more units)
function alchemy.inventory(chr)
	local inv = {}
	local it = chr:getBelongings():iterator()
	while it:hasNext() do
		local item = it:next()
		local kind = item:getEntityKind()
		local units = item:quantity()
		-- carcass stacks count their upgradeMultiplier (an upgraded carcass
		-- is worth more units); carcasses are always CustomItem script kinds
		if R().ItemFactory:isCarcass(item) then
			units = units * item:runScriptInt("upgradeMultiplier", 1)
		end
		inv[kind] = (inv[kind] or 0) + units
	end
	return inv
end

function alchemy.hasIngredients(recipe, inv)
	for _, item in ipairs(recipe.input) do
		if (inv[item.name] or 0) < item.count then
			return false
		end
	end
	return true
end

function alchemy.available(inv)
	local found = {}
	for _, recipe in ipairs(alchemy.recipes()) do
		if alchemy.hasIngredients(recipe, inv) then
			found[#found + 1] = recipe
		end
	end
	return found
end

-- engine hook for the java side (Item.actions, ItemButton indicator): can
-- this hero brew anything with this item kind right now?
function alchemy.itemCanBrew(chr, kind)
	local inv = alchemy.inventory(chr)
	for _, recipe in ipairs(alchemy.withItem(kind)) do
		if alchemy.hasIngredients(recipe, inv) then
			return true
		end
	end
	return false
end

local function carcassMultiplier(item)
	-- carcasses are always CustomItem script kinds (ItemFactory.makeCarcass)
	if R().ItemFactory:isCarcass(item) then
		return item:runScriptInt("upgradeMultiplier", 1)
	end
	return 1
end

-- remove count*times units of one ingredient from the hero (upgraded
-- carcasses count their multiplier), returns remaining units needed
local function detachIngredient(chr, name, needed)
	local toRemove = {}
	local removed = 0
	local it = chr:getBelongings():iterator()
	while it:hasNext() do
		local item = it:next()
		if removed < needed and item:getEntityKind() == name then
			local multiplier = carcassMultiplier(item)
			local fromStack = math.ceil((needed - removed) / multiplier)
			if fromStack > item:quantity() then
				fromStack = item:quantity()
			end
			if fromStack >= item:quantity() then
				toRemove[#toRemove + 1] = item
				removed = removed + item:quantity() * multiplier
			else
				item:quantity(item:quantity() - fromStack)
				removed = removed + fromStack * multiplier
			end
		end
	end
	-- java List<Item> from a lua table (luajava bridge)
	local list = luajava.newInstance("java.util.ArrayList")
	for _, item in ipairs(toRemove) do
		list:add(item)
	end
	chr:detachItemList(list)
	return needed - removed
end

-- the java WndItemAlchemy.executeSelectedRecipe body: consume inputs, drop
-- item outputs at the hero, spawn mob outputs as pets (carcass if no room)
-- returns false when an ingredient could not be consumed
function alchemy.execute(chr, recipe, times)
	for _, item in ipairs(recipe.input) do
		local left = detachIngredient(chr, item.name, item.count * times)
		if left > 0 then
			return false
		end
	end

	local level = chr:level()
	local pos = chr:getPos()

	for _, item in ipairs(recipe.outputs) do
		local name = item.name
		local count = item.count * times
		local kind = alchemy.entityType(name)
		if kind == "item" or kind == "carcass" then
			for _ = 1, count do
				level:animatedDrop(R().ItemFactory:itemByName(name), pos)
			end
		elseif kind == "mob" then
			for _ = 1, count do
				local mob = R().MobFactory:mobByName(name)
				local mobPos = level:getEmptyCellNextTo(pos)
				if level:cellValid(mobPos) then
					mob:setPos(mobPos)
					mob:makePet(chr)
					level:spawnMob(mob, -1, pos)
				else
					level:animatedDrop(mob:carcass(), pos)
				end
			end
		end
	end
	return true
end

-- ---- debug endpoint API (DebugEndpoints /debug/alchemy/*) -----------------
-- these return JSON strings so the java handlers stay thin wrappers.

local function itemsJson(list)
	local out = {}
	for i, item in ipairs(list) do
		out[i] = string.format('{"name":"%s","count":%d}', item.name, item.count)
	end
	return "[" .. table.concat(out, ",") .. "]"
end

function alchemy.apiListRecipes()
	local out = {}
	for i, recipe in ipairs(alchemy.recipes()) do
		out[i] = string.format('{"inputs":%s,"outputs":%s}',
			itemsJson(recipe.input), itemsJson(recipe.outputs))
	end
	return string.format('{"count":%d,"recipes":[%s]}', #out, table.concat(out, ","))
end

function alchemy.apiGetRecipe(namesJson)
	local names = json.decode(namesJson)
	local recipe = alchemy.forIngredientNames(names)
	if not recipe then
		local list = {}
		for i, name in ipairs(names) do
			list[i] = string.format('"%s"', name)
		end
		return string.format('{"error":"No recipe found for ingredients: [%s]"}', table.concat(list, ","))
	end
	return string.format('{"success":true,"inputs":%s,"outputs":%s}',
		itemsJson(recipe.input), itemsJson(recipe.outputs))
end

function alchemy.apiGetInventory(chr)
	local inv = alchemy.inventory(chr)
	local n = 0
	local entries = {}
	for kind, units in pairs(inv) do
		n = n + 1
		entries[n] = string.format('{"name":"%s","quantity":%d}', kind, units)
	end
	return string.format('{"count":%d,"inventory":[%s]}', n, table.concat(entries, ","))
end

-- raw craft for the debug endpoint (the java handler supplies the game
-- thread). consumes by NAME lookup (first name-match recipe, like java),
-- then collects outputs to the hero directly (debug parity: items go to the
-- backpack, mobs spawn as pets next to the hero)
function alchemy.apiCraft(chr, namesJson, times)
	local names = json.decode(namesJson)
	local recipe = alchemy.forIngredientNames(names)
	if not recipe then
		return '{"error":"No recipe found for the given ingredients"}'
	end

	local inv = alchemy.inventory(chr)
	for _, item in ipairs(recipe.input) do
		local required = item.count * times
		local have = inv[item.name] or 0
		if have < required then
			return string.format('{"error":"Insufficient ingredients: %s (have %d, need %d)"}', item.name, have, required)
		end
	end

	for _, item in ipairs(recipe.input) do
		detachIngredient(chr, item.name, item.count * times)
	end

	local outputs = {}
	for i, item in ipairs(recipe.outputs) do
		local kind = alchemy.entityType(item.name)
		if kind == "item" or kind == "carcass" then
			for _ = 1, item.count * times do
				chr:getBelongings():collect(R().ItemFactory:itemByName(item.name))
			end
		else
			for _ = 1, item.count * times do
				local mob = R().MobFactory:mobByName(item.name)
				local level = chr:level()
				local cell = level:getEmptyCellNextTo(chr:getPos())
				if level:cellValid(cell) then
					mob:setPos(cell)
					mob:makePet(chr)
					level:spawnMob(mob, -1, chr:getPos())
				else
					level:animatedDrop(mob:carcass(), chr:getPos())
				end
			end
		end
		outputs[#outputs + 1] = string.format('{"name":"%s","count":%d}', item.name, item.count * times)
	end

	return string.format('{"success":true,"message":"Crafting %dx recipe","times":%d,"outputs":[%s]}',
		times, times, table.concat(outputs, ","))
end

return alchemy
