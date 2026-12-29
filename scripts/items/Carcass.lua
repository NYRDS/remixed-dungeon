---
--- Carcass: remains of a dead mob - kicks for kicks, gnoll devours it,
--- the necromancer raises it, the plague doctor dissects it. A composite
--- kind: getEntityKind is "Carcass of <mobKind>" so alchemy recipes and
--- save bundles address the exact corpse. Was items/Carcass.java.
---
--- The factory wires the (rebuilt) source mob in via setSrc on every
--- construction, including save restore - src stats therefore come from
--- the kind's base json, exactly like the java restore path.
---
local RPD     = require "scripts/lib/commonClasses"
local itemLib = require "scripts/lib/item"

local AC_NECROMANCY = "AC_Necromancy"
local AC_DEVOUR     = "AC_Devour"
local AC_KICK       = "AC_Kick"
local AC_DISSECT    = "AC_Dissect"

local MAX_TTL = 10

-- the live src mob rides the module instance (session-only); srcKind/srcHt
-- go into self.data which is serpent-persisted with the item
local function srcMob(self)
    if self.src ~= nil and self.src:valid() then
        return self.src
    end
    local kind = self.data and self.data.srcKind
    if kind ~= nil and RPD.MobFactory:hasMob(kind) then
        return RPD.MobFactory:mobByName(kind)
    end
    return nil
end

local function srcName(self)
    local mob = srcMob(self)
    if mob ~= nil then
        return mob:getName()
    end
    return "mob"
end

local function srcArg(self)
    return srcMob(self) or srcName(self)
end

local function srcHt(self)
    local mob = srcMob(self)
    if mob ~= nil then
        return mob:ht()
    end
    return (self.data and self.data.srcHt) or 1
end

local function upgradeMultiplier(self, item)
    local lvl = item and item:level() or 0
    return (lvl + 1) * (lvl + 1)
end

return itemLib.init{
    -- exported for the java alchemy hooks (AlchemyRecipes/DebugEndpoints call
    -- it as a module method; a local is invisible to hasMethod and the
    -- multiplier silently falls back to 1)
    upgradeMultiplier = upgradeMultiplier,
    desc = function()
        return {
            image      = 1,
            imageFile  = "items/ammo.png",
            name       = "Carcass_Name",
            info       = "Carcass_Info",
            price      = 1, -- must be nonzero: CustomItem.price() early-returns
                            -- on a 0 desc price (not sellable) before the
                            -- script's price() function is consulted
            identified = true,
            stackable  = true, -- the java class had it in its init block; without
                               -- it every corpse eats a backpack slot and the
                               -- 20-carcass alchemy recipes overflow the pack
        }
    end,

    -- composite kind: the factory wires the mob in after construction
    setSrc = function(self, item, mob)
        self.src = mob
        self.data = self.data or {}
        if mob ~= nil then
            self.data.srcKind = mob:getEntityKind()
            self.data.srcHt = mob:ht()
            self.data.ttl = MAX_TTL
        end
    end,

    entityKind = function(self, item)
        local kind = self.data and self.data.srcKind
        if kind ~= nil then
            return "Carcass of " .. kind
        end
        return "Carcass"
    end,

    isIdentified = function(self, item)
        return true
    end,

    name = function(self, item)
        return RPD.format("Carcass_Name", srcArg(self))
    end,

    info = function(self, item)
        return RPD.format("Carcass_Info", srcArg(self))
    end,

    price = function(self, item)
        -- caveman: divide last, small critters (ht<6) must stay sellable
        return math.max(1, srcHt(self) * item:quantity() * upgradeMultiplier(self, item) / 6)
    end,

    getCustomImage = function(self, item)
        local mob = srcMob(self)
        if mob ~= nil then
            return mob:newSprite():carcass()
        end
        return nil -- DummySprite fallback lives in ItemSprite
    end,

    actions = function(self, item, hero)
        local actions = {}
        if item:getHeap() ~= nil then
            actions[#actions + 1] = AC_KICK
        end

        local heroClass = hero:getHeroClass():getEntityKind()
        if heroClass == "NECROMANCER" then
            actions[#actions + 1] = AC_NECROMANCY
        elseif heroClass == "GNOLL" and hero:hunger():isHungry() then
            actions[#actions + 1] = AC_DEVOUR
        elseif heroClass == "DOCTOR" then
            actions[#actions + 1] = AC_DISSECT
        end

        return actions
    end,

    execute = function(self, item, chr, action)
        if action == AC_KICK then
            RPD.glog(RPD.format("Carcass_Kick", srcArg(self)))
            item:consumedOneBy(chr)
            return
        end

        if action == AC_NECROMANCY then
            self:reanimate(item, chr, false)
        elseif action == AC_DEVOUR then
            RPD.Devour:hit(chr)
            local mult = upgradeMultiplier(self, item)
            chr:eat(item, srcHt(self) * mult, RPD.format("Carcass_Devoured", srcArg(self)))
            chr:heal(srcHt(self) * mult / 10, item)
        elseif action == AC_DISSECT then
            local heap = item:getHeap()
            if heap ~= nil and not chr:level():adjacent(chr:getPos(), item:getPos()) then
                RPD.glog(RPD.textById("Carcass_TooFarToDissect"))
            else
                self:dissect(item, chr)
            end
        end
    end,

    reanimate = function(self, item, caster, byMagic)
        local level = caster:level()
        local casterPos = caster:getPos()
        local spawnPos = level:getEmptyCellNextTo(casterPos)

        RPD.Sfx.Wound:hit(caster)
        if not byMagic then
            caster:damage(math.floor(srcHt(self) / 4), item)
        end

        RPD.removeBuff(caster, "Health")

        if level:cellValid(spawnPos) then
            local mob = srcMob(self)
            if mob == nil then
                RPD.glogn(RPD.format("Carcass_Necromancy_Failed", srcArg(self)))
                return
            end
            mob:setPos(casterPos)
            local pet = RPD.Mob:makePet(mob:makeClone(), caster:getId())
            pet:regenSprite()
            pet:assignNextId()
            pet:setUndead(true)
            local mult = upgradeMultiplier(self, item)
            pet:lvl(caster:skillLevel() + item:level())
            pet:hp(1) --it's alive!
            pet:heal(pet:ht() * (caster:skillLevel() + item:level()) * mult / 10, item)
            pet:getBelongings():clear()
            if byMagic then
                pet:heal(pet:ht(), item)
            end
            pet:setPos(spawnPos)
            level:spawnMob(pet, 0, casterPos)
            RPD.glogp(RPD.format("Carcass_Necromancy", pet))
        else
            RPD.glogn(RPD.format("Carcass_Necromancy_Failed", srcArg(self)))
            return
        end
        item:consumedOneBy(caster)
    end,

    dissect = function(self, item, chr)
        local pos = chr:getPos()
        local heap = item:getHeap()
        local effectPos = pos
        if heap ~= nil then
            effectPos = heap.pos
        end

        RPD.Sfx.Wound:hit(effectPos)

        -- constructs and non-corporeal beings leave a carcass, but nothing dissectable
        local itemCount = 0
        local mob = srcMob(self)
        if mob ~= nil and mob:hasBodyParts() then
            itemCount = math.max(1, math.floor(srcHt(self) * upgradeMultiplier(self, item) / 20))
        end

        local harvestItems = { "ToxicGland", "RottenOrgan", "BoneShard" }
        local itemsObtained = 0
        for _ = 1, itemCount do
            local kind = harvestItems[math.random(1, #harvestItems)]
            local drop = RPD.item(kind)
            if drop ~= nil and drop:valid() then
                chr:level():animatedDrop(drop, pos)
                itemsObtained = itemsObtained + 1
            end
        end

        -- caveman: plural-free strings - RU has 3 plural forms, not worth the logic
        if itemsObtained > 0 then
            if itemsObtained == 1 then
                RPD.glog(RPD.format("Carcass_DissectResult_One", srcArg(self)))
            else
                RPD.glog(RPD.format("Carcass_DissectResult_Many", srcArg(self), itemsObtained))
            end
        else
            RPD.glog(RPD.format("Carcass_DissectFailed", srcArg(self)))
        end
        item:consumedOneBy(chr)
    end,

    -- the actor tick: an unowned carcass decays and pops with an evoke burst
    act = function(self, item)
        item:spend(1)
        if item:getOwner():valid() then
            self.data.ttl = MAX_TTL
            return
        end
        self.data.ttl = (self.data.ttl or MAX_TTL) - 1
        if self.data.ttl <= 0 then
            -- caveman: stacked carcasses merge into one heap item - the merged-away
            -- copies stay in the actor set with no heap and would tick forever
            item:deactivateActor()
            local heap = item:getHeap()
            if heap ~= nil then
                heap:replace(item, nil)
                heap:updateHeap()
                RPD.Sfx.CellEmitter:center(heap.pos):burst(RPD.Sfx.Speck:factory(RPD.Sfx.Speck.EVOKE), 3)
            end
        end
    end,

    -- non-magic reanimate costs the caster their life if it was the last straw
    onHeroDeath = function(self, item)
        RPD.Dungeon:fail(RPD.JavaUtils:format(
            RPD.ResultDescriptions:getDescription(RPD.ResultReason.NECROMANCY), { RPD.Dungeon.depth }))
        RPD.glogn(RPD.textById("Necromancy_Death"))
    end,
}
