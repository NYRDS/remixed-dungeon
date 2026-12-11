---
-- This file is part of Remixed Pixel Dungeon.
--
-- The gameplay settings (was the java WndGameplaySettings, windows r2 s6):
-- the realtime toggle and the move timeout selector (the selector disables
-- itself while realtime is on - the handler returns the refreshed label).
-- Built-in-only (bd r163): mods cannot shadow it.
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local GamePreferences = luajava.bindClass("com.nyrds.pixeldungeon.game.GamePreferences")
local JavaUtils       = luajava.bindClass("com.watabou.pixeldungeon.utils.Utils")

local wndGameplaySettings = {}

local WIDTH = 112

local function moveTimeoutText()
    return JavaUtils:format(RPD.textById("WndSettings_moveTimeout"),
        { math.floor(GamePreferences:getMoveTimeout() / 1000) })
end

function wndGameplaySettings.show()
    local t = function(id) return RPD.textById(id) end

    local realtime = GamePreferences:realtime()

    return window.show{
        width = WIDTH,
        id    = "wndGameplaySettings",
        rows  = {
            { checkbox = {
                label   = "Realtime!",
                checked = realtime,
                onClick = function(checked)
                    GamePreferences:realtime(checked)
                end,
            } },
            { selector = {
                label = moveTimeoutText(),
                enabled = not realtime,
                onPlus = function()
                    local idx = GamePreferences:limitTimeoutIndex(
                        GamePreferences:limitTimeoutIndex(GamePreferences:moveTimeout()) + 1)
                    GamePreferences:moveTimeout(idx)
                    return moveTimeoutText()
                end,
                onMinus = function()
                    local idx = GamePreferences:limitTimeoutIndex(
                        GamePreferences:limitTimeoutIndex(GamePreferences:moveTimeout()) - 1)
                    GamePreferences:moveTimeout(idx)
                    return moveTimeoutText()
                end,
                onDefault = function() end,
            } },
        },
    }
end

return wndGameplaySettings
