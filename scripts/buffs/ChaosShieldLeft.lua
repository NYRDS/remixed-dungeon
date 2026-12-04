---
--- Chaos variant of the ready/charging shield buff: identical blocking flow
--- (inherited from ShieldLeft), but every successful block rolls one random
--- effect instead of a plain damage reduction.
---

local RPD  = require "scripts/lib/commonClasses"

local buff = require "scripts/lib/buff"

local shields = require "scripts/lib/shields"

local parent = require "scripts/buffs/ShieldLeft"

-- copy ShieldLeft's hooks (icon/name/info/attachTo/act/defenceProc); java
-- fetches module fields with a raw table get, so inheritance must be baked
-- in at load time, not via a metatable
local desc = {}
for k,v in pairs(parent) do
    desc[k] = v
end

desc.onBlock = function(self, buff, enemy, lvl, buffLevel)
    local damageBlocked = shields.blockDamage(lvl,buffLevel)

    local bearer = buff.target
    local level = enemy:level()

    local healBearer = function()
        bearer:heal(damageBlocked, buff)
        if math.random() < 0.1 then
            bearer:heal(damageBlocked, buff)
        end
    end

    local damageEnemy = function()
        enemy:damage(damageBlocked, buff)
        if math.random() < 0.1 then
            enemy:damage(damageBlocked, buff)
        end
    end

    local cloneEnemy = function()
        local cell = level:getEmptyCellNextTo(enemy:getPos());
        if level:cellValid(cell) then
            enemy:split(cell,0);
        end
    end

    local turnToSheep = function()
        if enemy:isBoss() then
            return
        end

        local pos = enemy:getPos()
        enemy:getSprite():emitter():burst( RPD.Sfx.ShadowParticle.CURSE, 6 )
        RPD.playSound( "snd_cursed" )

        enemy:getSprite():killAndErase();
        enemy:destroy()
        local sheep = RPD.spawnMob("Sheep",pos)
        -- lifespan rides the Sheep script now (17d-5)
        require "scripts/mobs/Sheep".setLifespan(sheep, math.random(3,5))
        sheep:getSprite():emitter():burst(RPD.Sfx.Speck:factory(RPD.Sfx.Speck.WOOL ), 4)
    end

    local buffBearer = function()
        local goodBuffs = {
            "ManaShield",
            "DieHard",
            "BodyArmor",
            "Blessed",
            "Barkskin",
            "Fury",
            "Speed"
        }

        RPD.affectBuff(bearer,goodBuffs[math.random(#goodBuffs)],lvl * 2)
    end

    local curseEnemy = function()
        local badBuffs = {
            "Poison",
            "Ooze",
            "Charm",
            "Slow",
            "Sleep",
            "Roots",
            "Amok",
            "Bleeding",
            "Necrotism",
            "Terror",
            "Paralysis",
            "Cripple",
            "Stun",
        }
        RPD.affectBuff(enemy,badBuffs[math.random(#badBuffs)],lvl * 2)
        enemy:getSprite():emitter():burst( RPD.Sfx.ShadowParticle.CURSE, 6 )
        RPD.playSound( "snd_cursed" )
    end

    local effects = {healBearer, damageEnemy, cloneEnemy, buffBearer, curseEnemy, turnToSheep}
    effects[math.random(#effects)]()
end

return buff.init(desc)
