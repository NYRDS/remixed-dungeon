---
-- This file is part of Remixed Pixel Dungeon.
--
-- The in-game UI settings (was the java WndInGameUiSettings, windows r2 s6):
-- UI scale, quickslot count, the action-button size cycle, handedness.
-- Built-in-only (bd r163): mods cannot shadow it.
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local GamePreferences = luajava.bindClass("com.nyrds.pixeldungeon.game.GamePreferences")
local PixelScene      = luajava.bindClass("com.watabou.pixeldungeon.scenes.PixelScene")
local Preferences     = luajava.bindClass("com.nyrds.platform.storage.Preferences")
local CommonPrefs     = luajava.bindClass("com.nyrds.platform.storage.CommonPrefs")
local GameLoop        = luajava.bindClass("com.nyrds.pixeldungeon.game.GameLoop")
local Tool            = luajava.bindClass("com.watabou.pixeldungeon.windows.elements.Tool")

local wndInGameUiSettings = {}

local WIDTH = 112

function wndInGameUiSettings.show()
    local t = function(id) return RPD.textById(id) end

    return window.show{
        width = WIDTH,
        id    = "wndInGameUiSettings",
        rows  = {
            { selector = {
                label = t("WndSettings_UiScale"),
                onPlus = function()
                    wndInGameUiSettings.uiZoom(PixelScene.uiCamera.zoom + 0.1)
                end,
                onMinus = function()
                    wndInGameUiSettings.uiZoom(PixelScene.uiCamera.zoom - 0.1)
                end,
                onDefault = function()
                    wndInGameUiSettings.uiZoom(PixelScene.defaultZoom)
                end,
            } },
            { selector = {
                label = t("WndSettings_Quickslots"),
                onPlus = function()
                    GamePreferences:quickSlots(math.abs(GamePreferences:quickSlots()) + 1)
                end,
                onMinus = function()
                    GamePreferences:quickSlots(math.max(math.abs(GamePreferences:quickSlots()) - 1, 0))
                end,
                onDefault = function()
                    GamePreferences:quickSlots(-1)
                end,
            } },
            { button = { label = t("WndSettings_ActionButtonSize"), sticky = true, onClick = function()
                -- cycle Tool.Size (the java ordinal+1 wrap)
                local values = Tool.Size.values()
                local ordinal = Tool.Size:valueOf(GamePreferences:toolStyle()):ordinal() + 1
                ordinal = ordinal % values.length
                GamePreferences:toolStyle(values[ordinal + 1]:name())
            end } },
            { button = { label = t("WndSettings_Handedness"), sticky = true, onClick = function()
                GamePreferences:handedness(not GamePreferences:handedness())
            end } },
        },
    }
end

-- the java uiZoom helper: retarget the ui camera and persist
function wndInGameUiSettings.uiZoom(value)
    PixelScene.uiCamera:updateFullscreenCameraZoom(value)
    GameLoop.scene():updateUiCamera()
    Preferences.INSTANCE:put(CommonPrefs.KEY_UI_ZOOM, value)
end

return wndInGameUiSettings
