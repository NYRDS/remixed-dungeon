---
--- detTestAi: built-in deterministic multi-level play soak (bd vlzi step 3 /
--- S3, MP lockstep groundwork). Self-driving bot: from the town it seeks the
--- dungeon entrance, then descends depth by depth through the real tap flow
--- (hero:handle), fighting adjacent hostiles, picking up the heap it stands
--- on and stepping on confirmed traps - and emits the canonical java-side
--- state hash (StateHash) at level entry and every hashEvery ready ticks.
---
--- Twin headless boots with the same seed must produce byte-identical traces
--- (tools/det_soak.sh compares them). Unlike levelsTest/autoTestAi this bot
--- never draws from math.random and never counts frames: every decision and
--- every trace row derives from game state on the myMove barrier, so the
--- trace is a pure function of (seed, order log).
---
--- Trace rows:
---   H|d=..|lid=..|t=..|rng=..|h=..  state hash (level entry / periodic)
---   B|...                           per-level turn budget exhausted
---   X|...                           hero died (logged from the scene loop)
---   F|...                           target depth reached - run complete
--- Completion: isDone() (polled by the tool through /debug/run_lua; the
--- recent-messages queue only holds 100 lines, so no log-marker channel);
--- the full trace is read back with detTestAi.dumpTrace().

local RPD = require "scripts.lib.commonClasses"

local StateHash = luajava.bindClass("com.watabou.pixeldungeon.utils.StateHash")
local Dungeon   = RPD.Dungeon

local defaults = {
	targetDepth   = 5,   -- depth the run completes on (5 = the sewer boss level)
	hashEvery     = 10,  -- extra state hash every N ready ticks on a level
	perLevelBudget = 400,-- ready ticks allowed on one level before giving up
	maxTicks      = 4000 -- hard cap over the whole run
}

local ai = {}

local cfg          = {}
local trace        = {}
local texts        = {}
local done         = false
local armed        = false
local lastLid      = nil
local lastDepth    = nil
local tickOnLevel  = 0
local totalTicks   = 0
local descendCell  = nil
local lastPickupPos = nil

local function finish(reason)
	done = true
	local marker = "DET_TEST: DONE (" .. reason .. ") depth=" .. tostring(lastDepth) .. " rows=" .. #trace
	-- glog feeds the recent-messages endpoint; debug lands in RePdLogFile.log
	-- (the recent queue caps at 100 lines, so the tool polls isDone() instead)
	RPD.glog("%s", marker)
	RPD.debug("[detTest] %s", marker)
end

local function emit(tag)
	local level = Dungeon.level
	if level == nil then
		return
	end
	local hash = StateHash:hash()
	local row = tag .. "|d=" .. Dungeon.depth
		.. "|lid=" .. tostring(level.levelId)
		.. "|t=" .. tickOnLevel
		.. "|rng=" .. tostring(Dungeon:getRngState())
		.. "|h=" .. hash
	trace[#trace + 1] = row
	-- debug aid (DETCFG.capture=1): keep the full hashed text per row so a
	-- twin mismatch can be diffed field by field (dt.textAt(rowIndex))
	if cfg.capture then
		texts[#trace] = StateHash:text()
	end
	RPD.debug("[detTest] %s", row)
end

local function findDescendCell()
	if descendCell ~= nil then
		return descendCell
	end
	local level = Dungeon.level
	if level == nil then
		return nil
	end
	-- town: exit index 2 is the dungeon entrance (graph edge, church intro is
	-- 0); dungeon levels: index 0 is the main way down (ExitPainter counter
	-- order, boss painters set 0 explicitly)
	local wantIndex = (Dungeon.depth == 0) and 2 or 0
	for c = 0, level:getLength() - 1 do
		if level:isExit(c) then
			local ok, idx = pcall(function() return level:exitIndex(c) end)
			if ok and idx == wantIndex then
				descendCell = c
				return c
			end
		end
	end
	return nil
end

function ai.reset()
	cfg = {}
	for k, v in pairs(defaults) do
		cfg[k] = v
	end
	-- the tool may override via a global set through run_lua before activation
	if type(DETCFG) == "table" then
		for k, v in pairs(DETCFG) do
			cfg[k] = v
		end
	end
	trace        = {}
	texts        = {}
	done         = false
	armed        = false
	lastLid      = nil
	lastDepth    = nil
	tickOnLevel  = 0
	totalTicks   = 0
	descendCell  = nil
	lastPickupPos = nil
end

ai.reset()

function ai.isDone()
	return done
end

function ai.dumpTrace()
	return table.concat(trace, "\n")
end

function ai.textAt(n)
	return texts[n] or ""
end

-- debug aid for DETCFG.capture=1: all captured texts, "\1" framing
function ai.dumpTexts()
	local parts = {}
	for i = 1, #trace do
		parts[#parts + 1] = i .. "\1" .. (texts[i] or "")
	end
	return table.concat(parts, "\1\1")
end

-- every frame from the scene loop: catches hero death (a dead hero never
-- reaches myMove, so step() would never fire again)
function ai.checkDead()
	if done then
		return
	end
	local hero = Dungeon.hero
	if hero and hero:valid() and not hero:isAlive() then
		emit("X")
		finish("hero dead")
	end
end

local function decideStep(hero, level)
	local depth = Dungeon.depth
	local lid   = tostring(level.levelId)

	if lid ~= lastLid or depth ~= lastDepth then
		lastLid, lastDepth = lid, depth
		tickOnLevel = 0
		descendCell = nil
		lastPickupPos = nil
		-- entry hash: the raw landing state, before any bot setup
		emit("H")
		if not armed and depth == 0 then
			armed = true
			local sword = RPD.createItem('ShortSword')
			hero:collect(sword)
			sword:doEquip(hero)
			RPD.debug("[detTest] armed")
		end
		-- the player-hero pathfinder only routes through visited/mapped cells
		-- (Hero.getCloser) - a fresh level is unmapped and every handle(exit)
		-- would no-op forever (real players explore first). Give the bot the
		-- magic-mapped view: the exact state ScrollOfMagicMapping produces.
		-- Deterministic, identical in twins; array writes are 1-based from lua.
		local mapped = level.mapped
		for i = 1, level:getLength() do
			mapped[i] = true
		end
		-- NO return here: the entry call must fall through to the decision and
		-- leave the hero with a queued action - the world parks on the hero
		-- while myMove holds, hero time never advances, and the turn gate in
		-- scene.lua would never fire again
	else
		tickOnLevel = tickOnLevel + 1
		totalTicks  = totalTicks + 1

		if not hero:isAlive() then
			emit("X")
			finish("hero dead")
			return
		end

		if totalTicks >= cfg.maxTicks then
			emit("B")
			finish("global tick budget exhausted")
			return
		end

		if tickOnLevel >= cfg.perLevelBudget then
			emit("B")
			finish("level budget exhausted on " .. lid)
			return
		end

		if depth >= cfg.targetDepth then
			emit("F")
			finish("target depth reached")
			return
		end

		if tickOnLevel % cfg.hashEvery == 0 then
			emit("H")
		end
	end

	-- pacing independence: heal tops the hero up between turns and draws no
	-- RNG, so twins stay identical (same trick as determinism_check.sh)
	hero:heal(50, hero)
	-- answer the w78k prompt branches deterministically: step onto visible
	-- traps (their rolls are soak coverage), never jump into chasms
	hero:setStepConfirmed(true)
	hero:setJumpConfirmed(false)

	-- combat first: an adjacent AWAKE hostile wins over the walk. A sleeping
	-- mob must be walked past instead: handle() on its cell yields an Examine
	-- action (CharUtils routes sleeping targets to the inspect flow), which
	-- would park the bot examining the same snail forever.
	local heroPos = hero:getPos()
	local enemy = hero:getNearestEnemy()
	if enemy and enemy:valid() and not enemy:isPet() then
		local tag = tostring(enemy:getState():getTag())
		if tag ~= "Sleeping" and level:adjacent(enemy:getPos(), heroPos) then
			hero:handle(enemy:getPos())
			return
		end
	end

	-- pick up whatever the hero is standing on (loot, food, dew), then resume.
	-- Guard rails against infinite pickup loops: a full backpack skips, and a
	-- heap whose pickup did not consume it last tick is skipped too (observed:
	-- a lone Dewdrop heap that the engine refuses to collect - the bot stood
	-- on it picking up until the level budget died, seed 31337 depth 2).
	local heap = level:getHeap(heroPos)
	if heap ~= nil and heap:size() > 0 and not hero:getBelongings():isBackpackFull()
		and heroPos ~= lastPickupPos then
		lastPickupPos = heroPos
		RPD.debug("[detTest] %s pickup", lid)
		hero:handle(heroPos)
		return
	end
	if heroPos == lastPickupPos then
		lastPickupPos = nil
	end

	-- seek the way down through the player tap flow; the engine pathfinds and
	-- opens doors on the way
	local exitCell = findDescendCell()
	if exitCell == nil then
		-- no exit found (modded level without a graph edge): idle deterministically
		hero:rest(false)
		return
	end

	-- the engine pathfinder treats every char as a wall (markActorsAsUnpassable):
	-- one sleeping snail in a one-wide corridor kills the whole route and a bare
	-- handle(exit) would no-op forever. When the route is blocked, approach the
	-- nearest hostile instead - standing beside it wakes it, then the combat leg
	-- above finishes it and the route re-opens.
	local step = Dungeon:findPath(hero, exitCell, level.passable, level.fieldOfView)
	if step ~= -1 then
		RPD.debug("[detTest] %s exit-walk", lid)
		hero:handle(exitCell)
		return
	end

	local w = level:getWidth()
	-- the magic-mapped map KNOWS where the secret doors are (terrain 16 stays
	-- in the array until found). Walk adjacent to the nearest one and search -
	-- one intentional search discovers every secret tile in radius 1
	-- unconditionally and spends the turn, so this leg is deterministic and
	-- self-terminating. Runs BEFORE the sleeper sweep: respawners keep fresh
	-- sleepers coming forever, so sleeper-chasing alone can starve this leg
	-- (observed on seed 31337 depth 2 - the exit room sits behind a secret
	-- door and the bot farmed respawned snails until the budget).
	local secretCell = nil
	local secretDist = nil
	for c = 1, level:getLength() do
		if level.map[c] == RPD.Terrain.SECRET_DOOR then
			local cc = c - 1
			local dx = math.abs(cc % w - heroPos % w)
			local dy = math.abs(math.floor(cc / w) - math.floor(heroPos / w))
			local dist = math.max(dx, dy)
			if secretDist == nil or dist < secretDist then
				secretCell = cc
				secretDist = dist
			end
		end
	end

	if secretCell ~= nil then
		if secretDist <= 1 then
			RPD.debug("[detTest] %s secret-search %d", lid, secretCell)
			hero:search(true)
			return
		end
		-- nearest reachable free cell adjacent to the secret door
		local bestCell = nil
		local bestCellDist = nil
		for dy = -1, 1 do for dx = -1, 1 do
			if not (dx == 0 and dy == 0) then
				local c = secretCell + dx + dy * w
				if c >= 0 and c < level:getLength() and level:isPassable(c)
					and RPD.Actor:findChar(c) == nil then
					local cdx = math.abs(c % w - heroPos % w)
					local cdy = math.abs(math.floor(c / w) - math.floor(heroPos / w))
					local d = cdx + cdy
					if bestCellDist == nil or d < bestCellDist then
						bestCell = c
						bestCellDist = d
					end
				end
			end
		end end
		if bestCell ~= nil and bestCell ~= heroPos
			and Dungeon:findPath(hero, bestCell, level.passable, level.fieldOfView) ~= -1 then
			RPD.debug("[detTest] %s secret-approach %d", lid, bestCell)
			hero:handle(bestCell)
			return
		end
		-- secret door unreachable (its own approach is blocked): fall through
		-- to the sleeper sweep, which clears whatever blocks the way to it
	end

	-- sleeping blockers worth approaching, nearest first; a sleeper whose
	-- neighbor cell has no route is SKIPPED (an unreachable sleeper must not
	-- eat this whole leg)
	local sleepers = {}
	local mobs = level.mobs
	local arr = mobs:toArray()
	for i = 1, mobs:size() do
		local m = arr[i]
		if m and m:valid() and m:isAlive() and not m:isPet() and not m:friendly(hero)
			and tostring(m:getState():getTag()) == "Sleeping" then
			local mp = m:getPos()
			local dx = math.abs(mp % w - heroPos % w)
			local dy = math.abs(math.floor(mp / w) - math.floor(heroPos / w))
			sleepers[#sleepers + 1] = { mob = m, dist = dx + dy }
		end
	end
	table.sort(sleepers, function(a, b) return a.dist < b.dist end)

	for si = 1, #sleepers do
		local mp = sleepers[si].mob:getPos()
		-- sleeping blocker: step to a free cell beside it (never handle its own
		-- cell - a sleeping target yields an Examine action, not an Attack)
		local bestCell = nil
		local bestCellDist = nil
		for dy = -1, 1 do for dx = -1, 1 do
			if not (dx == 0 and dy == 0) then
				local c = mp + dx + dy * w
				if c >= 0 and c < level:getLength() and level:isPassable(c)
					and RPD.Actor:findChar(c) == nil then
					local cdx = math.abs(c % w - heroPos % w)
					local cdy = math.abs(math.floor(c / w) - math.floor(heroPos / w))
					local d = cdx + cdy
					if bestCellDist == nil or d < bestCellDist then
						bestCell = c
						bestCellDist = d
					end
				end
			end
		end end
		if bestCell == heroPos then
			-- already as close as it gets: burn a turn so the mob can wake
			-- (fall through: the step() wrapper below parks a wait turn)
			return
		end
		if bestCell ~= nil
			and Dungeon:findPath(hero, bestCell, level.passable, level.fieldOfView) ~= -1 then
			RPD.debug("[detTest] %s sleeper-approach %d", lid, bestCell)
			hero:handle(bestCell)
			return
		end
		-- unreachable sleeper: try the next one
	end

	-- fully stuck (awake movers only, or nothing at all): the wrapper below
	-- parks a wait turn deterministically - movers change the picture
	return
end

function ai.step()
	if done then
		return
	end
	local hero = Dungeon.hero
	if not hero:valid() then
		return
	end
	local level = Dungeon.level
	if level == nil then
		return
	end

	decideStep(hero, level)

	-- the ready barrier must never be left without a turn-spending action:
	-- the world parks on the hero, hero time never advances, and the time
	-- gate in scene.lua would never fire again. This also converts a decision
	-- whose handle() produced no valid action (Examine-style no-ops, blocked
	-- routes) into a plain wait turn, so the run self-heals instead of wedging.
	if not done and hero:getCurAction() == nil then
		hero:rest(false)
	end
end

-- cell-selector prompts are never expected in this bot's action set; answer
-- nothing rather than tapping a random cell
function ai.selectCell()
end

return ai
