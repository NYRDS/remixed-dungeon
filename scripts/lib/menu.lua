---
-- This file is part of Remixed Pixel Dungeon.
--
-- Shared menu-row builders for the settings windows (windows r2 s6): the
-- sound controls were java WndMenuCommon.addSoundControls.
--

local RPD = require "scripts/lib/commonClasses"

local GamePreferences = luajava.bindClass("com.nyrds.pixeldungeon.game.GamePreferences")
local Game            = luajava.bindClass("com.nyrds.platform.game.Game")
local Sample          = luajava.bindClass("com.nyrds.platform.audio.Sample")
local MusicManager    = luajava.bindClass("com.nyrds.platform.audio.MusicManager")
local Assets          = luajava.bindClass("com.watabou.pixeldungeon.Assets")

local menu = {}

-- the three sound sliders (fps limit index / sfx volume / music volume),
-- the WndMenuCommon order
function menu.soundRows()
    return {
        { slider = {
            label    = RPD.textById("WndSettings_FpsLimit"),
            min      = 0, max = 2,
            value    = GamePreferences:fps_limit(),
            minLabel = "30", maxLabel = "120",
            onChange = function(v)
                GamePreferences:fps_limit(v)
                Game:updateFpsLimit()
            end,
        } },
        { slider = {
            label    = RPD.textById("WndSettings_Sound"),
            min      = 0, max = 10,
            value    = GamePreferences:soundFxVolume(),
            minLabel = "0", maxLabel = "1",
            onChange = function(v)
                GamePreferences:soundFxVolume(v)
                GamePreferences:soundFx(v > 0)
                Sample.INSTANCE:play(Assets.SND_CLICK)
            end,
        } },
        { slider = {
            label    = RPD.textById("WndSettings_Music"),
            min      = 0, max = 10,
            value    = GamePreferences:musicVolume(),
            minLabel = "0", maxLabel = "1",
            onChange = function(v)
                GamePreferences:musicVolume(v)
                GamePreferences:music(v > 0)
                MusicManager.INSTANCE:resume()
            end,
        } },
    }
end

return menu
