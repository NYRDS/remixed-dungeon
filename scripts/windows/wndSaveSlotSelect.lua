---
-- This file is part of Remixed Pixel Dungeon.
--
-- The save/load slot picker (was the java WndSaveSlotSelect, windows r2 s6):
-- two mob-avatar difficulty tabs, 10 slots each flowed in columns, per-slot
-- delete (+ Play Games sync when connected), the auto-save load button and
-- the donate button on the bottom row. The data and the save/load/ad/sync
-- machinery stay in the java shell (com.watabou...WndSaveSlotSelect -
-- platform channels stay java, Mike's ruling).
-- Java side: Hero (resurrect), WndInGameMenu, StartScene route here via
-- WndSaveSlotSelect.show.
-- Built-in-only (bd r163): mods cannot shadow it.
--

local RPD        = require "scripts/lib/commonClasses"
local window     = require "scripts/lib/window"

local WndHelper  = luajava.bindClass("com.nyrds.pixeldungeon.windows.WndHelper")
local RemixedDungeon = luajava.bindClass("com.nyrds.platform.game.RemixedDungeon")
local MobFactory = luajava.bindClass("com.nyrds.pixeldungeon.mobs.common.MobFactory")
local Icons      = luajava.bindClass("com.watabou.pixeldungeon.ui.Icons")
local Shell      = luajava.bindClass("com.watabou.pixeldungeon.windows.WndSaveSlotSelect")

local wndSaveSlotSelect = {}

local SLOT_COUNT = 10

function wndSaveSlotSelect.show(saving, title, difficulty)
    difficulty = difficulty or 0
    wndSaveSlotSelect.title = title

    local t = function(id) return RPD.textById(id) end

    local WIDTH = WndHelper:getFullscreenWidth()
    local columns = RemixedDungeon:landscape() and 3 or 2
    local BUTTON_WIDTH = math.floor(WIDTH / columns) - 2 * 2

    local connected = Shell:playGamesConnected()

    -- everything is per-difficulty (the java createContent rebuilt the
    -- whole body on every tab switch): title, message, slots, bottom row
    local function pageRows(forDifficulty)
        local rows = {}
        local t2 = function(id) return RPD.textById(id) end
        if connected then
            -- the java refresh button sits on the title line, right edge
            rows[#rows + 1] = { h = {
                { text = title, size = "title", color = 0xCC33FF },
                { iconButton = {
                    icon = Icons:get(Icons.BTN_SYNC_REFRESH),
                    onClick = function() Shell:refresh() end,
                } },
            }, align = "width", gap = 2 }
        else
            rows[#rows + 1] = { text = title, size = "title", color = 0xCC33FF }
        end
        if Shell:canDonate() then
            rows[#rows + 1] = { text = t2("WndSaveSlotSelect_dontLike") }
        end

        local i = 0
        while i < SLOT_COUNT do
            local cells = {}
            for j = 0, columns - 1 do
                local index = i + j
                if index >= SLOT_COUNT then
                    break
                end
                local used = Shell:slotUsed(index, forDifficulty)
                local broken = Shell:slotBroken(index, forDifficulty)
                local label = Shell:slotInfoText(index, forDifficulty)
                if broken then
                    label = t2("WndSaveSlotSelect_Broken")
                end
                local cell = { h = {}, gap = 2 }


                if connected and (saving and used or (not saving and Shell:slotHasSnapshot(index))) then
                    cell.h[#cell.h + 1] = { iconButton = {
                        icon = Icons:get(saving and Icons.BTN_SYNC_OUT or Icons.BTN_SYNC_IN),
                        onClick = function() Shell:syncSlot(index, forDifficulty) end,
                    } }
                end

                cell.h[#cell.h + 1] = { button = {
                    label   = label,
                    width   = (used or broken) and BUTTON_WIDTH - 22 or BUTTON_WIDTH,
                    enabled = saving or used,
                    onClick = function() Shell:openSlot(index, forDifficulty) end,
                } }

                if used or broken then
                    cell.h[#cell.h + 1] = { iconButton = {
                        icon = Icons:get(Icons.CLOSE),
                        onClick = function() Shell:deleteSlot(index, forDifficulty) end,
                    } }
                end

                cells[#cells + 1] = cell
            end
            rows[#rows + 1] = { h = cells, gap = 4 }
            i = i + columns
        end

        -- the bottom row: auto-save load + undo + donate (java DonateButton)
        local bottom = {}
        if not saving then
            bottom[#bottom + 1] = { button = {
                label   = t2("WndSaveSlotSelect_LoadAutoSave"),
                width   = BUTTON_WIDTH,
                enabled = Shell:autoSaveUsed(forDifficulty),
                onClick = function() Shell:openAutoSave(forDifficulty) end,
            } }
            bottom[#bottom + 1] = { button = {
                label   = t2("WndSaveSlotSelect_UndoLast"),
                width   = BUTTON_WIDTH,
                enabled = Shell:preLoadUsed(forDifficulty),
                onClick = function() Shell:openPreLoad(forDifficulty) end,
            } }
        end
        if Shell:canDonate() then
            bottom[#bottom + 1] = Shell:donateButton()
        end
        if #bottom > 0 then
            rows[#rows + 1] = { h = bottom, gap = 4 }
        end
        return rows
    end

    local difficulties = { "Snail", "Rat", "Gnoll", "Crab" }
    local tabs = {}
    for d = 0, 1 do
        tabs[#tabs + 1] = {
            icon = MobFactory:avatar(difficulties[d + 1]),
            rows = pageRows(d),
        }
    end

    return window.show{
        width = WIDTH,
        id    = "wndSaveSlotSelect",
        tab   = math.min(difficulty, 1) + 1,
        tabs  = tabs,
    }
end


return wndSaveSlotSelect
