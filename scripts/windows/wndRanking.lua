---
-- This file is part of Remixed Pixel Dungeon.
--
-- The game ranking (was the java WndRanking body, windows r2 s6): three
-- tabs - stats (the hero title + the stat slots), items (equipped + the
-- quickslots, each row opens the item popup) and badges (the java
-- BadgesList widget as a raw row). The save load lives in the java shell
-- (WndRanking.show) - by the time this runs the ranked save IS loaded.
-- Java side: RankingsScene routes here via WndRanking.show.
-- Built-in-only (bd r163): mods cannot shadow it.
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local Dungeon      = luajava.bindClass("com.watabou.pixeldungeon.Dungeon")
local Statistics   = luajava.bindClass("com.watabou.pixeldungeon.Statistics")
local Utils        = luajava.bindClass("com.watabou.pixeldungeon.utils.Utils")
local StringsManager = luajava.bindClass("com.nyrds.platform.util.StringsManager")
local R            = luajava.bindClass("com.nyrds.pixeldungeon.ml.R")
local QuickSlot    = luajava.bindClass("com.watabou.pixeldungeon.ui.QuickSlot")
local BadgesList   = luajava.bindClass("com.watabou.pixeldungeon.ui.BadgesList")
local Slot         = luajava.bindClass("com.watabou.pixeldungeon.actors.hero.Belongings$Slot")
local ScriptedWindow = luajava.bindClass("com.nyrds.pixeldungeon.windows.ScriptedWindow")

local wndRanking = {}

local WIDTH = 112
local HEIGHT = 144

-- the stat slot row: label left, value right-aligned (the java statSlot)
local function statSlot(label, value)
    return { icontext = { text = label, textRight = value } }
end

function wndRanking.statsTab()
    local hero = Dungeon.hero
    local t = function(id) return RPD.textById(id) end

    local titleText = Utils:format(StringsManager:getVar(R.string.WndRanking_StaTitle),
        { hero:lvl(), hero:className() }):toUpperCase()

    local rows = {
        { icon = hero:newSprite(), title = titleText, color = 0xCC33FF },
    }

    if Dungeon:getChallenges() > 0 then
        rows[#rows + 1] = { button = { label = t("WndRanking_StaChallenges"), width = "auto", sticky = true, onClick = function()
            ScriptedWindow:show("wndGameplayCustomization", false, "BOTH")
        end } }
    end

    rows[#rows + 1] = statSlot(wndRanking.difficultyToText(hero:getDifficulty()), "")

    rows[#rows + 1] = statSlot(t("WndRanking_StaStr"), tostring(hero:effectiveSTR()))
    rows[#rows + 1] = statSlot(t("WndRanking_StaHealth"), tostring(hero:ht()))

    rows[#rows + 1] = statSlot(t("WndRanking_StaDuration"), tostring(math.floor(Statistics.duration)))
    rows[#rows + 1] = statSlot(t("WndRanking_StaDepth"), tostring(Statistics.deepestFloor))
    rows[#rows + 1] = statSlot(t("WndRanking_StaEnemies"), tostring(Statistics.enemiesSlain))
    rows[#rows + 1] = statSlot(t("WndRanking_StaGold"), tostring(Statistics.goldCollected))
    rows[#rows + 1] = statSlot(t("WndRanking_StaFood"), tostring(Statistics.foodEaten))
    rows[#rows + 1] = statSlot(t("WndRanking_StaAlchemy"), tostring(Statistics.potionsCooked))
    rows[#rows + 1] = statSlot(t("WndRanking_StaAnkhs"), tostring(Statistics.ankhsUsed))

    return { title = t("WndRanking_Stats"), rows = rows }
end

function wndRanking.difficultyToText(difficulty)
    local t = function(id) return RPD.textById(id) end
    if difficulty == 0 then return t("StartScene_DifficultyEasy") end
    if difficulty == 1 then return t("StartScene_DifficultyNormalWithSaves") end
    if difficulty == 2 then return t("StartScene_DifficultyNormal") end
    if difficulty == 3 then return t("StartScene_DifficultyExpert") end
    return ""
end

-- the ranked hero's stuff: the equipment slots, then the quickslot items
-- still in the backpack (the java ItemsTab order)
function wndRanking.itemRows()
    local hero = Dungeon.hero
    local stuff = hero:getBelongings()
    local rows = {}

    local slots = { "WEAPON", "LEFT_HAND", "ARMOR", "ARTIFACT", "LEFT_ARTIFACT" }
    for i = 1, #slots do
        wndRanking.addItem(rows, stuff:getItemFromSlot(Slot:valueOf(slots[i])))
    end

    for i = 0, 24 do
        local qsItem = QuickSlot:getEarlyLoadItem(i)
        if qsItem ~= nil and (stuff.backpack:contains(qsItem) or qsItem:getEntityKind() == "SpellItem") then
            wndRanking.addItem(rows, qsItem)
        end
    end

    return rows
end

-- the java addItem: dummy items from old saves stay invisible
-- (no getClass in the sandbox - the kind and the DUMMY singleton do)
function wndRanking.addItem(rows, item)
    if item == nil or item:getEntityKind() == "DummyItem" then
        return
    end
    rows[#rows + 1] = { icontext = {
        icon    = item,
        text    = Utils:capitalize(item:name()),
        onClick = function()
            ScriptedWindow:show("wndItem", item, item:getOwner(), false)
        end,
    } }
end

function wndRanking.show()
    local t = function(id) return RPD.textById(id) end

    local badgesList = luajava.newInstance(BadgesList, false)
    badgesList:setSize(WIDTH, HEIGHT)

    return window.show{
        width    = WIDTH,
        height   = HEIGHT,
        id       = "wndRanking",
        tabWidth = 40,
        tabs     = {
            wndRanking.statsTab(),
            { title = t("WndRanking_Items"), rows = { { scroll = { rows = wndRanking.itemRows() } } } },
            { title = t("WndRanking_Badges"), rows = { badgesList } },
        },
    }
end

return wndRanking
