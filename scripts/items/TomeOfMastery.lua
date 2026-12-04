---
--- TomeOfMastery: choose a subclass (was items/TomeOfMastery.java). The
--- offered ways are the class's subclasses (heroesDesc subClassOf data via
--- getSubClasses); the completion (detach, fx, subclass set) is
--- MasteryItem.choose, driven by the lua chooseWay dialog.
---
local RPD     = require "scripts/lib/commonClasses"
local itemLib   = require "scripts/lib/item"
local chooseWay = require "scripts/lib/chooseWay"

local AC_READ = "TomeOfMastery_ACRead"

return itemLib.init{
    desc = function()
        return {
            image     = 82, -- ItemSpriteSheet.MASTERY
            imageFile = "items.png",
            name      = "TomeOfMastery_Name",
            info      = "TomeOfMastery_Info",
            price     = 0,
        }
    end,

    actions = function(self, item)
        return { AC_READ }
    end,

    execute = function(self, item, chr, action)
        if action ~= AC_READ then
            return
        end

        if chr:hasBuff("Blindness") then
            RPD.glogw(RPD.textById("TomeOfMastery_Blinded"))
            return
        end

        if chr:getSubClass():name() ~= "NONE" then
            RPD.glogw(RPD.textById("TomeOfMastery_WayAlreadyChosen"))
            return
        end

        -- tomeGivesMastery is false for classes with their own mastery item
        -- (necromancer: BlackSkullOfMastery, gnoll: TenguLiver) or none
        local ways = chr:getHeroClass():getSubClasses()
        if not chr:getHeroClass():tomeGivesMastery() or ways:size() < 2 then
            RPD.glogw(RPD.textById("TomeOfMastery_WayAlreadyChosen"))
            return
        end

        chooseWay.show(chr, item, chr:getSubClassByName(ways:get(0)), chr:getSubClassByName(ways:get(1)))
    end,

    onPickUp = function(self, item, chr)
        if chr:getHeroClass():tomeGivesMastery() then
            RPD.Badges:validateMastery(chr:getHeroClass())
        end
    end,
}
