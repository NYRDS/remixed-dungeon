---
-- This file is part of Remixed Pixel Dungeon.
--
-- The in-game menu (was the java WndInGameMenu, windows r2 s6): the back-press
-- / menu-button button list - settings, save/load slots, challenge
-- customization, restart/ranking on death, quit to title, exit.
-- Java side: GameScene.onBackPressed and StatusPane's menu button route here
-- via ScriptedWindow.show. Built-in-only (bd r163): mods cannot shadow it.
--

local RPD     = require "scripts/lib/commonClasses"
local window  = require "scripts/lib/window"

local Dungeon     = luajava.bindClass("com.watabou.pixeldungeon.Dungeon")
local GameLoop    = luajava.bindClass("com.nyrds.pixeldungeon.game.GameLoop")
local GameControl = luajava.bindClass("com.nyrds.pixeldungeon.utils.GameControl")
local Game        = luajava.bindClass("com.nyrds.platform.game.Game")
local Icons       = luajava.bindClass("com.watabou.pixeldungeon.ui.Icons")
local TitleScene  = luajava.bindClass("com.watabou.pixeldungeon.scenes.TitleScene")
local RankingsScene = luajava.bindClass("com.watabou.pixeldungeon.scenes.RankingsScene")
local ScriptedWindow = luajava.bindClass("com.nyrds.pixeldungeon.windows.ScriptedWindow")
local SaveSlotShell  = luajava.bindClass("com.watabou.pixeldungeon.windows.WndSaveSlotSelect")
local BuildConfig = luajava.bindClass("com.nyrds.pixeldungeon.ml.BuildConfig")

local wndInGameMenu = {}

local WIDTH = 112

function wndInGameMenu.show()
    local hero = Dungeon.hero

    if hero:invalid() then
        GameLoop:switchScene(TitleScene)
        return nil
    end

    local t = function(id) return RPD.textById(id) end
    local rows = {}

    -- debug-only alchemy shortcuts (the java BuildConfig.DEBUG block)
    if BuildConfig.DEBUG then
        rows[#rows + 1] = { button = { label = "Alchemy", onClick = function()
            ScriptedWindow:show("wndAlchemy", hero)
        end } }
        rows[#rows + 1] = { button = { label = "Check Recipes", onClick = function()
            ScriptedWindow:show("wndRecipeChecker", hero)
        end } }
        rows[#rows + 1] = { button = { label = "AlchemyTest", onClick = function()
            ScriptedWindow:show("wndAlchemy", hero)
        end } }
    end

    rows[#rows + 1] = { button = { label = t("WndGame_Settings"), onClick = function()
        ScriptedWindow:show("wndSettingsInGame", nil)
    end } }

    local difficulty = hero:getDifficulty()

    if difficulty < 2 and hero:isAlive() then
        rows[#rows + 1] = { button = { label = t("WndGame_Save"), onClick = function()
            -- the shell keeps the save/load state (delete + re-show reuse it)
            SaveSlotShell:show(true, t("WndSaveSlotSelect_SelectSlot"))
        end } }
    end

    if difficulty < 2 then
        rows[#rows + 1] = { button = { label = t("WndGame_Load"), onClick = function()
            SaveSlotShell:show(false, t("WndSaveSlotSelect_SelectSlot"))
        end } }
    end

    if Dungeon:getChallenges() + Dungeon:getFacilitations() > 0 then
        rows[#rows + 1] = { button = { label = t("WndGame_Customizations"), onClick = function()
            ScriptedWindow:show("wndGameplayCustomization", false, "BOTH")
        end } }
    end

    if not hero:isAlive() then
        local heroClass = hero:getHeroClass()
        rows[#rows + 1] = { button = { label = t("WndGame_Start"), icon = Icons:get(heroClass), onClick = function()
            GameControl:startNewGame(heroClass:name(), difficulty, false)
        end } }
        rows[#rows + 1] = { button = { label = t("WndGame_Ranking"), onClick = function()
            GameLoop:switchScene(RankingsScene)
        end } }
    end

    rows[#rows + 1] = { button = { label = t("WndGame_menu"), onClick = function()
        Dungeon:save(true)
        GameLoop:switchScene(TitleScene)
    end } }

    rows[#rows + 1] = { button = { label = t("WndGame_Exit"), onClick = function()
        Game:shutdown()
    end } }

    rows[#rows + 1] = { button = { label = t("WndGame_Return"), onClick = function() end } }

    return window.show{
        width = WIDTH,
        id    = "wndInGameMenu",
        rows  = rows,
    }
end

return wndInGameMenu
