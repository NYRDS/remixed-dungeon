---
-- This file is part of Remixed Pixel Dungeon.
--
-- The character window (was the java WndChar): three tabs - Stats, Buffs and
-- Info (the tab ORDER differs: the hero shows Stats first, a mob Info first,
-- exactly the java order). Stats rows come from CharUtils.statsPairs (the
-- 100-roll sampling and formatting stay java), buffs from CharUtils.buffList
-- (tap = WndBuffInfo stacked on top, java side). The Info tab is the laid-out
-- CharTitle (CharUtils.makeTitle) + the highlighted description with the
-- state status, plus the mob action buttons (the java block, for mob
-- examinations).
--
-- Hide semantics (the java overrides): markers clear on every close
-- (CharUtils.clearMarkers in onHide) and the selector readies on the
-- user-dismiss path only (onBack = back key + outside tap; the java
-- onBackPressed). readyAndIdle must NOT run on the action-button hide - it
-- would null the nextAction the button just queued, and Hit/Taunt would close
-- the window without ever acting (bd 416z).
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local charWnd = {}

local function statsTab(chr, width)
    local rows = {
        { text = RPD.CharUtils:statsTitle(chr), size = "title", maxWidth = width },
    }

    if chr:getEntityKind() == "Hero" then
        -- the java buttons open on TOP of the char window (sticky: no hide);
        -- label-sized (auto) like the beta.8 StatsTab reqWidth()+2 rects -
        -- explicit half widths stretched them across the whole window
        rows[2] = { h = {
            { button = { label = RPD.textById("WndHero_StaCatalogus"), width = "auto", sticky = true, onClick = function()
                require "scripts.windows.catalogus".show()
            end } },
            { button = { label = RPD.textById("WndHero_StaJournal"), width = "auto", sticky = true, onClick = function()
                require "scripts.windows.wndJournal".show()
            end } },
        } }
    end

    local pairs = RPD.CharUtils:statsPairs(chr)
    for i = 0, pairs:size() - 1 do
        local label, value = pairs:get(i):match("^(.*)|(.*)$")
        if label == "" and value == "" then
            rows[#rows + 1] = { pad = 2 } -- the java group break
        else
            rows[#rows + 1] = { h = { { text = label }, { text = value } }, align = "width" }
        end
    end

    -- the java tab ends with a final pos += GAP on top of the resize +GAP
    return { title = RPD.textById("WndHero_Stats"), padBottom = 6, rows = rows }
end

local function buffsTab(chr)
    local rows = {}
    local buffs = RPD.CharUtils:buffList(chr, RPD.Util:isDebug())
    for i = 0, buffs:size() - 1 do
        local buff = buffs:get(i)
        rows[#rows + 1] = {
            icontext = {
                icon    = RPD.CharUtils:buffIcon(buff),
                text    = buff:name(),
                onClick = function()
                    RPD.CharUtils:showBuffInfo(buff)
                end,
            },
        }
    end
    return { title = RPD.textById("WndHero_Buffs"), padBottom = 2, rows = rows }
end

local function descTab(chr, selector, width)
    local rows = {
        RPD.CharUtils:makeTitle(chr, width), -- a ready java widget row
        { text = RPD.CharUtils:descWithStatus(chr), highlight = true, maxWidth = width },
    }
    if chr ~= selector then
        rows[3] = RPD.CharUtils:makeActionsBlock(width, chr, selector)
    end
    return { title = RPD.textById("WndHero_Info"), padTop = 4, padBottom = 4, gap = 8, rows = rows }
end

function charWnd.show(chr, selector)
    local width = RPD.RemixedDungeon:landscape() and 180 or 100

    local info  = descTab(chr, selector, width)
    local stats = statsTab(chr, width)
    local buffs = buffsTab(chr)

    -- the java tab order: the hero gets Stats/Buffs/Info, a mob Info/Stats/Buffs
    local tabs
    if chr:getEntityKind() == "Hero" then
        tabs = { stats, buffs, info }
    else
        tabs = { info, stats, buffs }
    end

    if chr:friendly(selector) then
        RPD.CharUtils:mark(chr)
        RPD.CharUtils:markTarget(chr)
    end

    local wnd = window.build{
        width  = width,
        id     = "charWnd",
        tabs   = tabs,
        onHide = function()
            RPD.CharUtils:clearMarkers()
        end,
        onBack = function()
            selector:readyAndIdle()
        end,
    }

    -- the bot reads the examined char back through the registry
    _G.ScriptedWindows.charWnd = { window = wnd, target = chr }

    RPD.GameScene:show(wnd)
    return wnd
end

return charWnd
