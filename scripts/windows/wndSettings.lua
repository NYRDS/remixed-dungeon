---
-- This file is part of Remixed Pixel Dungeon.
--
-- The title-screen settings (was the java WndSettings, windows r2 s6): sound
-- sliders, the UI/gameplay settings sub-windows, the ad-flavor VK Play row
-- (the payment UI itself stays java), language picker. The enabled-language
-- list keeps the 18 java entries - nl/vi/ar/he stay unreachable (beta.8
-- parity).
-- Java side: PrefsButton routes here via ScriptedWindow.show.
-- Built-in-only (bd r163): mods cannot shadow it.
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"
local menu   = require "scripts/lib/menu"

local GamePreferences = luajava.bindClass("com.nyrds.pixeldungeon.game.GamePreferences")
local BuildConfig     = luajava.bindClass("com.nyrds.pixeldungeon.ml.BuildConfig")
local Utils           = luajava.bindClass("com.watabou.pixeldungeon.utils.Utils")
local ScriptedWindow  = luajava.bindClass("com.nyrds.pixeldungeon.windows.ScriptedWindow")
local WndVkPlayLink   = "com.nyrds.pixeldungeon.windows.WndVkPlayLink"
local WndPlayerId     = "com.watabou.pixeldungeon.windows.WndPlayerId"
local WndTranslationLoad = "com.watabou.pixeldungeon.windows.WndTranslationLoad"

local GameScene       = luajava.bindClass("com.watabou.pixeldungeon.scenes.GameScene")

-- script-to-script call (no java crossing) - the picker applies via
-- onLangSelect below
local langWnd = require "scripts/windows/wndSelectLanguage"

-- translation packs ride the multilayer mod stack; this java helper knows
-- which languages are fully built in (en/ru) and which have a pack installed
local TranslationPacks = luajava.bindClass("com.nyrds.util.TranslationPacks")

-- beta.8 parity: exactly these 18 languages are offered
local langNames = {"English",
        "Русский", "Français", "Polski", "Español", "한국말", "Português brasileiro", "Italiano", "Deutsch", "简体中文","繁體中文", "Türkçe", "Украї́нська","Bahasa Melayu","Magyar Nyelv","Bahasa Indonesia","Ελληνικά","日本語"}
local lang = {"en", "ru", "fr", "pl", "es", "ko", "pt_BR", "it", "de", "zh_CN", "zh_TW", "tr", "uk","ms","hu","in","el","ja"}

local wndSettings = {}

local WIDTH = 112

function wndSettings.show()
    local t = function(id) return RPD.textById(id) end

    local rows = {}
    for _, row in ipairs(menu.soundRows()) do
        rows[#rows + 1] = row
    end

    rows[#rows + 1] = { button = { label = t("WndSettings_UiSettings"), sticky = true, onClick = function()
        ScriptedWindow:show("wndUiSettings", nil)
    end } }

    rows[#rows + 1] = { button = { label = t("WndSettings_GameplaySettings"), sticky = true, onClick = function()
        ScriptedWindow:show("wndGameplaySettings", nil)
    end } }

    local adsFlavor = Utils:isAndroid()
        and (BuildConfig.FLAVOR_market == "googlePlay" or BuildConfig.FLAVOR_market == "ruStore")
    local vkPlayDesktop = BuildConfig.FLAVOR_platform == "desktop"
        and BuildConfig.FLAVOR_market == "vkplay"
    if (adsFlavor or vkPlayDesktop) and GamePreferences:donated() == 0
        and not GamePreferences:vkPlayNoAds() and not GamePreferences:playerIdNoAds() then
        rows[#rows + 1] = { button = { label = t("VkPlayLink_row"), sticky = true, onClick = function()
            RPD.GameLoop:addToScene(luajava.newInstance(WndVkPlayLink))
        end } }
    end

    -- Player ID: every android flavor (fdroid has no IAP, this is its only
    -- supporter path); hidden once any entitlement already hides ads.
    -- Neutral name/strings on purpose - no platform brand may appear in the APK.
    -- Both rows open outside a dungeon run, where GameScene:show drops the
    -- window (they did nothing on the title screen) - the live scene takes it.
    if Utils:isAndroid() and GamePreferences:supporterLevel() == 0 then
        rows[#rows + 1] = { button = { label = t("PlayerId_row"), sticky = true, onClick = function()
            RPD.GameLoop:addToScene(luajava.newInstance(WndPlayerId))
        end } }
    end

    rows[#rows + 1] = { button = { label = t("WndSettings_SelectLanguage"), sticky = true, onClick = function()
        langWnd.show(t("WndSettings_SelectLanguage"), langNames, wndSettings.onLangSelect)
    end } }

    return window.show{
        width = WIDTH,
        id    = "wndSettings",
        rows  = rows,
    }
end

-- the language picker's select hook (the java anonymous onSelect)
-- en/ru are fully localized; any other language switches only when a
-- translation pack layer is installed, otherwise the load dialog offers
-- what is on the device and the language stays as it was
function wndSettings.onLangSelect(index)
    local code = lang[index]
    if TranslationPacks:selectLanguage(code) then
        return
    end
    RPD.GameLoop:addToScene(luajava.newInstance(WndTranslationLoad, code))
end

wndSettings.langNames = langNames

return wndSettings
