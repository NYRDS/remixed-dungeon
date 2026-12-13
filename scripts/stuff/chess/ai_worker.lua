-- Worker-engine entry for the chess AI search (bd 7i0q).
--
-- Runs inside LuaTaskEngine's bare sandbox: NO RPD, no game bindings, no io,
-- no luajava - pure compute only. The game engine ships the position over as
-- a sunfish.store_data payload, this module restores it, runs the search at
-- full speed, and ships the post-move position back the same way. No
-- coordinate convention crosses the engine boundary: the game engine
-- rebuilds its chess object from the returned payload with restore_data
-- (the display move is animation-only, same as the old fiber path).

local sunfish = require("scripts.stuff.chess.sunfish")

-- the game engine used to slice the search with fiber yields so animations
-- kept running; the worker owns a thread - full speed, it never yields
sunfish.set_yield(0, false)

-- same opt-ins Chess.lua sets on its game-engine copy
sunfish.set_use_bkm_light(true)
sunfish.set_book_data(require("scripts.stuff.chess.book"), os.time())

local function ai_move(args)
    local game = sunfish.restore_data(args.pos)
    local c, m, s = sunfish.ai_move(game, true) -- caveman: AI is black
    c:ensure_board()
    return { pos = sunfish.store_data(c), move = m, score = s }
end

return { ai_move = ai_move }
