---
-- This file is part of Remixed Pixel Dungeon.
--
-- The new-game difficulty picker (was the java WndDifficultyOptions, windows
-- r2 s6): four mob-avatar buttons - Snail/Rat/Gnoll/Crab; the easy labels
-- differ by donation/ad flavor. The pick calls StartScene:startNewGame.
-- Java side: StartScene.selectDifficulty routes here via ScriptedWindow.show.
-- Built-in-only (bd r163): mods cannot shadow it.
--

local RPD        = require "scripts/lib/commonClasses"
local window     = require "scripts/lib/window"

local GamePreferences = luajava.bindClass("com.nyrds.pixeldungeon.game.GamePreferences")
local StringsManager  = luajava.bindClass("com.nyrds.platform.util.StringsManager")
local R               = luajava.bindClass("com.nyrds.pixeldungeon.ml.R")
local Utils           = luajava.bindClass("com.watabou.pixeldungeon.utils.Utils")
local MobFactory      = luajava.bindClass("com.nyrds.pixeldungeon.mobs.common.MobFactory")

local wndDifficultyOptions = {}

local difficulties = {"Snail", "Rat", "Gnoll", "Crab"}

wndDifficultyOptions.difficulties = difficulties

function wndDifficultyOptions.show(startScene)
    local t = function(id) return RPD.textById(id) end

    local noAds = GamePreferences:donated() > 0 or not Utils:isAndroid()

    local labels = {
        noAds and StringsManager:getVar(R.string.StartScene_DifficultyEasyNoAds)
            or StringsManager:getVar(R.string.StartScene_DifficultyEasy),
        noAds and StringsManager:getVar(R.string.StartScene_DifficultyNormalWithSavesNoAds)
            or StringsManager:getVar(R.string.StartScene_DifficultyNormalWithSaves),
        StringsManager:getVar(R.string.StartScene_DifficultyNormal),
        StringsManager:getVar(R.string.StartScene_DifficultyExpert),
    }

    local rows = {}
    for i = 1, #labels do
        rows[#rows + 1] = { button = {
            label   = labels[i],
            icon    = MobFactory:avatar(difficulties[i]),
            onClick = function() startScene:startNewGame(i - 1) end,
        } }
    end

    return window.show{
        width = 120,
        padX  = 2,
        gap   = 2,
        id    = "wndDifficultyOptions",
        rows  = {
            { text = t("StartScene_DifficultySelect"), size = "title", color = 0xCC33FF },
            { v = rows },
        },
    }
end

-- the erase-warning desc ids (java StartScene reads these)
wndDifficultyOptions.descs = {
    R.string.StartScene_DifficultyEasyNoAds,
    R.string.StartScene_DifficultyNormalWithSavesNoAds,
    R.string.StartScene_DifficultyNormal,
    R.string.StartScene_DifficultyExpert,
}

return wndDifficultyOptions
