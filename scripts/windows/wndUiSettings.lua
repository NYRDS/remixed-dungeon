---
-- This file is part of Remixed Pixel Dungeon.
--
-- The title-screen UI settings (was the java WndUiSettings, windows r2 s6):
-- immersive mode, text scale, orientation, the classic/experimental font
-- toggle (a font flip restarts the scene - the java outcome).
-- Built-in-only (bd r163): mods cannot shadow it.
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local GamePreferences = luajava.bindClass("com.nyrds.pixeldungeon.game.GamePreferences")
local GameLoop        = luajava.bindClass("com.nyrds.pixeldungeon.game.GameLoop")
local RemixedDungeon  = luajava.bindClass("com.nyrds.platform.game.RemixedDungeon")
local Utils           = luajava.bindClass("com.watabou.pixeldungeon.utils.Utils")

local wndUiSettings = {}

local WIDTH = 112

function wndUiSettings.show()
    local t = function(id) return RPD.textById(id) end

    local rows = {}

    if Utils:isAndroid() then
        rows[#rows + 1] = { checkbox = {
            label   = t("WndSettings_Immersive"),
            checked = GamePreferences:immersed(),
            onClick = function(checked) GamePreferences:immerse(checked) end,
        } }
    end

    rows[#rows + 1] = { checkbox = {
        label   = t("WndSettings_KeyHints"),
        checked = GamePreferences:keyHints(),
        onClick = function(checked) GamePreferences:keyHints(checked) end,
    } }

    rows[#rows + 1] = { button = { label = t("WndKeys_Title"), sticky = true, onClick = function()
        local GS      = luajava.bindClass("com.watabou.pixeldungeon.scenes.GameScene")
        local WndKeys = luajava.newInstance("com.watabou.pixeldungeon.windows.WndKeys")
        GS:show(WndKeys)
    end } }

    rows[#rows + 1] = { selector = {
        label = t("WndSettings_TextScaleDefault"),
        onPlus = function()
            GamePreferences:fontScale(GamePreferences:fontScale() + 1)
            return t("WndSettings_TextScaleDefault")
        end,
        onMinus = function()
            GamePreferences:fontScale(GamePreferences:fontScale() - 1)
            return t("WndSettings_TextScaleDefault")
        end,
        onDefault = function()
            GamePreferences:fontScale(0)
            return t("WndSettings_TextScaleDefault")
        end,
    } }

    if Utils:isAndroid() then
        rows[#rows + 1] = { button = { label = wndUiSettings.orientationText(), sticky = true, onClick = function()
            RemixedDungeon:landscape(not RemixedDungeon:landscape())
        end } }
    end

    if Utils:canUseClassicFont(GamePreferences:uiLanguage()) then
        rows[#rows + 1] = { button = { label =
            GamePreferences:classicFont() and t("WndSettings_ExperementalFont") or t("WndSettings_ClassicFont"),
            onClick = function()
                GamePreferences:classicFont(not GamePreferences:classicFont())
                -- the java flow re-showed itself then reset the scene: the
                -- restart kills every window, net outcome = plain title
                GameLoop:resetScene()
            end } }
    end

    return window.show{
        width = WIDTH,
        id    = "wndUiSettings",
        rows  = rows,
    }
end

function wndUiSettings.orientationText()
    local t = function(id) return RPD.textById(id) end
    if RemixedDungeon:landscape() then
        return t("WndSettings_SwitchPort")
    end
    return t("WndSettings_SwitchLand")
end

return wndUiSettings
