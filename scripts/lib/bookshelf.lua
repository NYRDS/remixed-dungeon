---
--- Bookshelf codex reveal (the monocle pair). Examining a Terrain.BOOKSHELF
--- tile with a monocle worn:
---   plain Monocle   - 25% codex per examine, at most one find per shelf
---   Polished        - additionally a guaranteed-shape first look at each
---                     shelf not yet searched this run: codex / blank
---                     scroll / random scroll (no SoU), uniform thirds
--- One find per shelf total (the 25% codex consumes the shelf too), so a
--- level cannot be farmed dry but a quest can never soft-lock: failed
--- examines leave the shelf eligible. The find goes to the hero's backpack
--- (animated) and is identified in the knowledge catalogue.
---
local RPD     = require "scripts/lib/commonClasses"
local storage = require "scripts/lib/storage"

local NO_SOU_SCROLLS = {
    "ScrollOfIdentify", "ScrollOfMagicMapping", "ScrollOfRecharging",
    "ScrollOfRemoveCurse", "ScrollOfTeleportation", "ScrollOfChallenge",
    "ScrollOfTerror", "ScrollOfLullaby", "ScrollOfPsionicBlast",
    "ScrollOfMirrorImage", "ScrollOfDomination", "ScrollOfSummoning",
    "ScrollOfCurse",
}

local CODEX_CHANCE = 0.25

local function wornLens(chr)
    for _, slot in ipairs({ "ARTIFACT", "LEFT_ARTIFACT" }) do
        local worn = chr:getItemFromSlot(slot)
        if worn ~= nil and worn:valid() then
            local kind = worn:getEntityKind()
            if kind == "PolishedMonocle" or kind == "Monocle" then
                return kind
            end
        end
    end
    return nil
end

local function shelfKey(cell)
    return "bookshelf_" .. cell
end

local function reveal(chr, found)
    RPD.Library:identify("item", found:getEntityKind())
    chr:collectAnimated(found)
    RPD.glogp(RPD.format("Bookshelf_Found", found:name()))
end

local bookshelf = {}

--- Called from the infoCell window script on every cell examination.
--- Returns true when the examine rolled a find (the caller still shows the
--- window - the find is reported by the log + the pickup animation).
function bookshelf.examine(chr, cell)
    local lens = wornLens(chr)
    if lens == nil then
        return false
    end

    local level = RPD.Dungeon.level
    if level:getTileType(cell) ~= RPD.Terrain.BOOKSHELF then
        return false
    end

    if not RPD.Dungeon:isCellVisible(cell) then
        return false
    end

    local key  = shelfKey(cell)
    local used = storage.get(key)

    if used then
        return false
    end

    if lens == "PolishedMonocle" and storage.get("looked_" .. key) == nil then
        -- first look at a fresh shelf: one of three finds
        storage.put("looked_" .. key, true)
        local roll = math.random(3)
        local found
        if roll == 1 then
            found = RPD.item("Codex", 1)
        elseif roll == 2 then
            found = RPD.item("BlankScroll", 1)
        else
            found = RPD.item(NO_SOU_SCROLLS[math.random(#NO_SOU_SCROLLS)], 1)
        end
        storage.put(key, true)
        reveal(chr, found)
        return true
    end

    if math.random() < CODEX_CHANCE then
        storage.put(key, true)
        reveal(chr, RPD.item("Codex", 1))
        return true
    end

    return false
end

return bookshelf
