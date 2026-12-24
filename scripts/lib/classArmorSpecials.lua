---
--- Shared implementations for the class-armor specials. The kind scripts
--- call these from their doSpecial / cellSelected / leapLanded hooks (the
--- hooks dispatch on the kind script; wearers are the third hook arg).
--- Sprite choreography that needs java Callbacks stays behind two thin
--- bridges: EquipableItem:leapTo (jump) and CharUtils:volleyAttack (missile
--- volley). Everything else is plain lua over the RPD bindings.
---
local RPD = require "scripts/lib/commonClasses"

local specials = {}

-- Mage/BattleMage/Warlock: ignite and root every visible enemy (1 turn).
specials.mage = function(item, user)
	local level = RPD.Dungeon.level
	local mobs = level:getCopyOfMobsArray()
	for i = 1, #mobs do
		local mob = mobs[i]
		if level.fieldOfView[mob:getPos() + 1] then
			RPD.CharUtils:ignite(mob)
			RPD.affectBuff(mob, RPD.Buffs.Roots, 3)
		end
	end

	user:doOperate(RPD.Actor.TICK)
	user:getSprite():centerEmitter():start(RPD.Sfx.ElmoParticle.FACTORY, 0.15, 4)
	RPD.playSound("snd_read")
end

-- Huntress/Sniper/Warden: shuriken volley at every visible enemy in casting
-- range; each hit lands as a regular attack (1 delay total).
specials.volley = function(item, user)
	local level = RPD.Dungeon.level
	local targets = {}
	local mobs = level:getCopyOfMobsArray()
	for i = 1, #mobs do
		local mob = mobs[i]
		if level.fieldOfView[mob:getPos() + 1]
				and level:distanceL2(user, mob) <= RPD.ShadowCaster.MAX_DISTANCE then
			targets[#targets + 1] = mob
		end
	end

	if #targets == 0 then
		RPD.glog('HuntressArmor_NoEnemies')
		return
	end

	RPD.CharUtils:volleyAttack(user, targets)
end

-- Elf/Scout/Shaman: regrowth seeds on every visible cell occupied by a
-- mob + a big seed at the caster's feet (1 turn).
specials.regrowth = function(item, user)
	local level = RPD.Dungeon.level
	local mobs = level:getCopyOfMobsArray()
	for i = 1, #mobs do
		local mob = mobs[i]
		if level.fieldOfView[mob:getPos() + 1] then
			RPD.placeBlob(RPD.Blobs.Regrowth, mob:getPos(), 100)
		end
	end

	user:doOperate(RPD.Actor.TICK)
	RPD.playSound("snd_read")
	RPD.placeBlob(RPD.Blobs.Regrowth, user:getPos(), 100)
end

-- Gnoll/Guardian/Witchdoctor: dominate up to lvl/6 visible petable mobs.
specials.domination = function(item, user)
	local level = RPD.Dungeon.level
	local dominated = 0
	local cap = math.floor(user:lvl() / 6)

	local mobs = level:getCopyOfMobsArray()
	for i = 1, #mobs do
		if dominated > cap then
			break
		end
		local mob = mobs[i]
		if level.fieldOfView[mob:getPos() + 1]
				and level:distanceL2(user, mob) <= RPD.ShadowCaster.MAX_DISTANCE then
			if mob:canBePet() then
				RPD.Mob:makePet(mob, user:getId())
				item:showFlare(mob, 3, 32, 0, 2)
				dominated = dominated + 1
			end
		end
	end

	user:spend(RPD.Actor.TICK)
end

-- Priest: sanctifying blast - full damage to undead, half to demons
-- within radius 2 - and a leveled Blessing.
specials.blast = function(item, user)
	local level = RPD.Dungeon.level
	local damage = 5 + user:lvl()

	local mobs = level:getCopyOfMobsArray()
	for i = 1, #mobs do
		local mob = mobs[i]
		if not user:friendly(mob) and level:distance(mob:getPos(), user:getPos()) <= 2 then
			local dmg = 0
			if mob:isUndead() then
				dmg = damage
			elseif mob.demon then
				dmg = math.max(1, math.floor(damage / 2))
			end
			if dmg > 0 then
				mob:getSprite():emitter():start(RPD.Sfx.ShaftParticle.GOLD_FACTORY, 0.1, 5)
				mob:damage(dmg, user)
			end
		end
	end

	local blessed = RPD.affectBuff(user, RPD.Buffs.Blessed, 20)
	blessed:level(1 + math.floor(user:lvl() / 5))
	user:getSprite():emitter():start(RPD.Sfx.ShaftParticle.GOLD_FACTORY, 0.1, 8)

	user:doOperate(RPD.Actor.TICK)
	RPD.playSound("snd_levelup")
end

-- Warrior/Berserk/Gladiator: leap to the aimed cell, shock-paralysing the
-- origin's surroundings. Target validation + landing effects live here; the
-- jump animation is EquipableItem:leapTo.
specials.leap = function(item, user)
	item:selectCell(item:special(), "WarriorArmor_Prompt")
end

specials.leapTo = function(item, user, cell)
	local origin = user:getPos()
	if cell == origin then
		return
	end

	local dest = RPD.Ballistica:cast(origin, cell, false, true, true)
	if dest == origin then
		-- ray fully blocked (aimed at a seen cell behind walls): no jump
		return
	end
	if RPD.Actor:findChar(dest) ~= nil then
		-- stop short of the occupied cell
		dest = RPD.Ballistica.trace[RPD.Ballistica.distance - 1]
	end

	RPD.CharUtils:dispelInvisibility(user)
	item:leapTo(user, dest)
end

-- the kind scripts' leapLanded hook dispatches here (origin = takeoff
-- point: the shockwave paralyses the surroundings the wearer left)
specials.leapShock = function(user, origin)
	for i = 1, 8 do
		local mob = RPD.Actor:findChar(origin + RPD.Level.NEIGHBOURS8[i])
		if mob ~= nil and mob ~= user then
			RPD.affectBuff(mob, RPD.Buffs.Paralysis, 3)
		end
	end

	RPD.Sfx.CellEmitter:center(user:getPos()):burst(RPD.Sfx.Speck:factory(RPD.Sfx.Speck.DUST), 10)
	RPD.shakeCamera(2, 0.5)
	user:spend(1)
end

-- Rogue/FreeRunner/Assasin: blink to an aimed visible cell, blinding every
-- seen hostile.
specials.blink = function(item, user)
	item:selectCell(item:special(), "RogueArmor_Prompt")
end

specials.blinkTo = function(item, user, cell)
	local level = RPD.Dungeon.level
	if not level.fieldOfView[cell + 1]
			or not (level.passable[cell + 1] or level.avoid[cell + 1])
			or not level:isCellNonOccupied(cell) then
		RPD.glog('RogueArmor_Fov')
		return
	end

	local mobs = level:getCopyOfMobsArray()
	for i = 1, #mobs do
		local mob = mobs[i]
		if level.fieldOfView[mob:getPos() + 1] and not mob:isNpc() then
			RPD.affectBuff(mob, RPD.Buffs.Blindness, 2)
			mob:setState(RPD.MobAi:getStateByTag("Wandering"))
			mob:getSprite():emitter():burst(RPD.Sfx.Speck:factory(RPD.Sfx.Speck.LIGHT), 4)
		end
	end

	RPD.CharUtils:appear(user, cell)
	RPD.Sfx.CellEmitter:get(cell):burst(RPD.Sfx.Speck:factory(RPD.Sfx.Speck.WOOL), 10)
	RPD.playSound("snd_puff")
	level:press(cell, user)
	user:observe()
	user:spend(RPD.Actor.TICK)
end

--- The warrior-line leaping armors (Warrior/Berserk/Gladiator) share the
--- whole kind script except for the sprite index and the gate class;
--- Berserk/Gladiator additionally wear a helmet. Returns the table that
--- armor.classInit consumes.
specials.leapArmor = function(image, gateClass, helmet)
	local desc = {
		tier          = 6,
		image         = image,
		upgradable    = false,
		identified    = true,
		price         = 0,
		specialAction = "WarriorArmor_ACSpecial",
		gateClass     = gateClass,
		name          = "WarriorArmor_Name",
	}
	if helmet then
		desc.hasHelmet = true
		desc.coverHair = true
	end
	return {
		desc = function()
			return desc
		end,
		doSpecial = function(self, item, user)
			specials.leap(item, user)
		end,
		cellSelected = function(self, item, user, action, cell)
			if cell == nil then
				return
			end
			specials.leapTo(item, user, cell)
		end,
		leapLanded = function(self, item, user, dest, origin)
			specials.leapShock(user, origin)
		end,
	}
end

return specials
