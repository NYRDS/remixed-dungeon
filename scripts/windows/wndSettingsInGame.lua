---
-- This file is part of Remixed Pixel Dungeon.
--
-- The in-game settings (was the java WndSettingsInGame, windows r2 s6):
-- sound sliders, brightness, zoom, isometric tiles, the in-game UI settings
-- sub-window, the game log toggle. A back press resets the scene (the java
-- onBackPressed) - the onHide hook covers both back and button closes.
-- Built-in-only (bd r163): mods cannot shadow it.
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"
local menu   = require "scripts/lib/menu"

local GamePreferences = luajava.bindClass("com.nyrds.pixeldungeon.game.GamePreferences")
local GameLoop        = luajava.bindClass("com.nyrds.pixeldungeon.game.GameLoop")
local Dungeon         = luajava.bindClass("com.watabou.pixeldungeon.Dungeon")
local GLog            = luajava.bindClass("com.watabou.pixeldungeon.utils.GLog")
local Camera          = luajava.bindClass("com.watabou.noosa.Camera")
local PixelScene      = luajava.bindClass("com.watabou.pixeldungeon.scenes.PixelScene")
local Preferences     = luajava.bindClass("com.nyrds.platform.storage.Preferences")
local CommonPrefs     = luajava.bindClass("com.nyrds.platform.storage.CommonPrefs")
local ScriptedWindow  = luajava.bindClass("com.nyrds.pixeldungeon.windows.ScriptedWindow")

local wndSettingsInGame = {}

local WIDTH = 112

function wndSettingsInGame.show()
    local t = function(id) return RPD.textById(id) end

    local zoomSel = {
        label = t("WndSettings_ZoomDef"),
        onPlus = function() wndSettingsInGame.zoom(Camera.main.zoom + 0.1) end,
        onMinus = function() wndSettingsInGame.zoom(Camera.main.zoom - 0.1) end,
        onDefault = function() wndSettingsInGame.zoom(PixelScene.defaultZoom) end,
    }

    local rows = {}
    for _, row in ipairs(menu.soundRows()) do
        rows[#rows + 1] = row
    end

    rows[#rows + 1] = { checkbox = {
        label   = t("WndSettings_Brightness"),
        checked = GamePreferences:brightness(),
        onClick = function(checked) GamePreferences:brightness(checked) end,
    } }

    rows[#rows + 1] = { selector = zoomSel }

    rows[#rows + 1] = { checkbox = {
        label   = t("WndSettingsInGame_IsometricTiles"),
        checked = Preferences.INSTANCE:getBoolean(CommonPrefs.KEY_USE_ISOMETRIC_TILES, false),
        enabled = Dungeon.isometricModeAllowed,
        onClick = function(checked)
            Preferences.INSTANCE:put(CommonPrefs.KEY_USE_ISOMETRIC_TILES, checked)
            Dungeon:setIsometricMode(checked)
            GameLoop:pushUiTask(function() GameLoop:resetScene() end)
        end,
    } }

    rows[#rows + 1] = { button = { label = t("WndSettings_InGameUiSettings"), sticky = true, onClick = function()
        ScriptedWindow:show("wndInGameUiSettings", nil)
    end } }

    rows[#rows + 1] = { checkbox = {
        label   = t("WndSettingsInGame_GameLog"),
        checked = GLog.enabled,
        onClick = function(checked) GLog.enabled = checked end,
    } }

    return window.show{
        width  = WIDTH,
        id     = "wndSettingsInGame",
        rows   = rows,
        onHide = function() GameLoop:resetScene() end,
    }
end

-- the java zoom handler: retarget the main camera and remember the delta
function wndSettingsInGame.zoom(value)
    Camera.main:setZoom(value)
    GamePreferences:zoom(value - PixelScene.defaultZoom)
end

return wndSettingsInGame
