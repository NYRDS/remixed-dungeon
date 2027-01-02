package com.watabou.pixeldungeon.levels.sokoban;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.items.Treasury;
import com.nyrds.pixeldungeon.levels.objects.LevelObject;
import com.nyrds.pixeldungeon.levels.objects.SokobanCrate;
import com.nyrds.pixeldungeon.levels.objects.SokobanGoal;
import com.nyrds.platform.ConcurrencyProvider;
import com.watabou.noosa.Camera;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.items.Heap;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.levels.Room;
import com.watabou.pixeldungeon.levels.Terrain;
import com.watabou.pixeldungeon.levels.painters.SokobanPainter;
import com.watabou.utils.Random;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

/**
 * Sokoban puzzle contract tests: the scramble generator always produces a solvable
 * board, the room painter installs a consistent board into a level, a correct
 * solution drops a chest prize and freezes the crates, a deadlocking push hurts the
 * hero and resets the board.
 */
public class SokobanTest {

    // ------------------------------------------------------------ generator

    @Test
    public void generatedBoardsAreSolvable() {
        Random.seedNewGame(20261231L);
        Random.enterDeterministicScope();
        try {
            int[][] cases = {
                    {3, 3, 0},
                    {4, 4, 5},
                    {5, 5, 0},
                    {5, 5, 12},
                    {6, 6, 17},
                    {8, 7, 30},
                    {7, 8, 40},
            };
            for (int[] c : cases) {
                SokobanPuzzle p = SokobanPuzzle.generate(c[0], c[1], c[2]);
                assertNotNull("no puzzle for " + c[0] + "x" + c[1], p);
                assertEquals(c[0], p.w);
                assertEquals(c[1], p.h);
                assertEquals("crates must equal goals", Long.bitCount(p.crates), Long.bitCount(p.goals));
                assertTrue("crates are on floor", (p.crates & p.walls) == 0);
                assertTrue("goals are on floor", (p.goals & p.walls) == 0);
                long startBit = 1L << c[2];
                assertEquals("requiredStart is free of walls", 0L, p.walls & startBit);
                assertEquals("requiredStart is free of crates", 0L, p.crates & startBit);
                assertTrue("player stands on floor", p.floor(p.player % p.w, p.player / p.w));
                assertTrue("requiredStart is reachable from player",
                        reachable(p, p.player, c[2]));

                int[] solution = p.solve();
                assertNotNull("generator produced an unsolvable board", solution);
                assertTrue("solution must be non-trivial", solution.length >= 5);
                verifySolution(p, solution);
            }
        } finally {
            Random.exitDeterministicScope();
        }
    }

    @Test
    public void generatorRejectsBadParameters() {
        assertNull(SokobanPuzzle.generate(2, 5, 0));
        assertNull(SokobanPuzzle.generate(5, 2, 0));
        assertNull(SokobanPuzzle.generate(9, 7, 0)); // 63 > 62
        assertNull(SokobanPuzzle.generate(5, 5, -1));
        assertNull(SokobanPuzzle.generate(5, 5, 25));
    }

    @Test
    public void newGeneratorPopulatesMetadataAndValidSolution() {
        Random.seedNewGame(486L);
        Random.enterDeterministicScope();
        try {
            SokobanPuzzle p = SokobanPuzzle.generate(8, 7, 0);
            assertNotNull(p);
            assertTrue("new generator path must be used", p.score > 0);
            assertNotNull("generator stores its solution", p.solution);
            assertTrue("solution is non-trivial", p.solution.length >= 10);
            verifySolution(p, p.solution);
            assertTrue("pushes counted", p.pushes > 0);
            assertTrue("min pushes metadata", p.minPushes >= 0);
            assertTrue("chosen solution is at least push-minimal", p.pushes >= p.minPushes);
            assertTrue("turns counted", p.turns >= 0);
            assertEquals("solution must start from the entrance cell", 0, p.player);
        } finally {
            Random.exitDeterministicScope();
        }
    }

    @Test
    public void facadeSolvesCuratedSampleMoveOptimally() throws Exception {
        // curated 8x7 seed486 sample from tools/sokoban_generator/samples/range50-100
        String walls = "00000000001010000001110010111100011000000000010000000001";
        String goals = "10000000000000100000000000000000000000000000000010000010";
        String crates = "00000000000000000100001000000000000000000101000000000000";
        String raw = SokobanFacade.solve(8, 7, walls, goals, crates, 25, 200000);
        JSONObject json = new JSONObject(raw);
        assertTrue(json.getBoolean("ok"));
        assertEquals(57, json.getInt("solution_moves"));
        assertEquals(24, json.getInt("pushes"));
        assertTrue("must be move-optimal", json.getBoolean("moves_optimal"));
        assertEquals(24, json.getInt("min_pushes"));
        assertTrue("must be push-minimal", json.getBoolean("push_minimal"));
        assertEquals(14, json.getInt("detour"));
        verifyMoveString(8, 7, parseMask(walls), parseMask(goals), parseMask(crates),
                25, json.getString("solution"));
    }

    @Test
    public void facadeGeneratesShapedPuzzleJson() throws Exception {
        Random.seedNewGame(77L);
        Random.enterDeterministicScope();
        try {
            String opts = "{\"shape\":\"l\",\"crates\":3,\"attempts\":4,\"minMoves\":10,"
                    + "\"minPushes\":5,\"minTurns\":1,\"minDetour\":0,\"minStates\":0}";
            JSONObject json = new JSONObject(SokobanFacade.generate(8, 7, 0, opts));
            assertTrue(json.getBoolean("ok"));
            assertEquals("l", json.getString("shape"));
            assertEquals(8, json.getInt("width"));
            assertEquals(7, json.getInt("height"));
            assertEquals(3, json.getInt("crates"));
            assertEquals("solution_moves", json.getInt("solution_moves"),
                    json.getString("solution").length());
            verifyMoveString(8, 7, parseMask(json.getString("walls")),
                    parseMask(json.getString("goals")),
                    parseMask(json.getString("crates_mask")),
                    json.getInt("player"), json.getString("solution"));
        } finally {
            Random.exitDeterministicScope();
        }
    }

    // ------------------------------------------------------------ painter

    @Test
    public void painterInstallsConsistentSolvableBoard() {
        Random.seedNewGame(777L);
        Random.enterDeterministicScope();
        try {
            TestLevel level = new TestLevel(16, 16);
            Room room = makeRoom(level, 2, 2, 8, 8, 2, 5);
            SokobanPainter.paint(level, room);

            List<SokobanGoal> goals = new ArrayList<>();
            List<SokobanCrate> crates = new ArrayList<>();
            for (LevelObject o : level.getAllLevelObjects()) {
                if (o instanceof SokobanGoal) {
                    goals.add((SokobanGoal) o);
                } else if (o instanceof SokobanCrate) {
                    crates.add((SokobanCrate) o);
                }
            }
            assertFalse("goals were placed", goals.isEmpty());
            assertFalse("crates were placed", crates.isEmpty());
            assertEquals(goals.size(), crates.size());

            SokobanCrate first = crates.get(0);
            int left = room.left + 1;
            int top = room.top + 1;
            int w = room.width() - 1;
            int h = room.height() - 1;
            assertEquals(left, first.boardLeft);
            assertEquals(top, first.boardTop);
            assertEquals(w, first.boardWidth);
            assertEquals(h, first.boardHeight);
            assertEquals(w * h, first.walls.length());
            assertEquals(w * h, first.goals.length());

            long walls = parseMask(first.walls);
            long goalMask = parseMask(first.goals);
            long crateMask = 0;
            for (SokobanCrate crate : crates) {
                assertEquals(first.walls, crate.walls);
                assertEquals(first.goals, crate.goals);
                assertEquals(first.rewardPos, crate.rewardPos);
                assertEquals(first.entryPos, crate.entryPos);
                assertEquals(crate.pos, crate.startPos);
                assertFalse(crate.solved);

                int lx = crate.pos % level.getWidth() - left;
                int ly = crate.pos / level.getWidth() - top;
                assertTrue(lx >= 0 && ly >= 0 && lx < w && ly < h);
                crateMask |= 1L << (ly * w + lx);
            }
            assertEquals(Long.bitCount(goalMask), crates.size());
            assertEquals(0, Long.bitCount(goalMask & walls));
            assertEquals(0, Long.bitCount(crateMask & walls));

            // terrain walls match the crate wall mask, the remaining inner cells are floor
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int cell = level.cell(left + x, top + y);
                    int local = y * w + x;
                    boolean wall = ((walls >>> local) & 1L) != 0;
                    if (wall) {
                        assertEquals(Terrain.WALL, level.map[cell]);
                    } else {
                        assertEquals(Terrain.EMPTY, level.map[cell]);
                    }
                }
            }

            // goal markers sit exactly on the goal mask
            for (SokobanGoal goal : goals) {
                int lx = goal.pos % level.getWidth() - left;
                int ly = goal.pos / level.getWidth() - top;
                int local = ly * w + lx;
                assertEquals('1', first.goals.charAt(local));
            }

            // entrance and reward cells are free floor cells inside the board
            assertEquals(level.cell(left, 5), first.entryPos);
            int entryLocal = (5 - top) * w;
            assertFalse("entry must not be a wall", ((walls >>> entryLocal) & 1L) != 0);
            assertFalse("entry must not hold a crate", ((crateMask >>> entryLocal) & 1L) != 0);
            assertTrue(level.cellValid(first.rewardPos));
            assertTrue(level.isCellSafeForPrize(first.rewardPos));

            // the installed board is solvable from the entry cell
            SokobanPuzzle installed = new SokobanPuzzle(w, h, walls, goalMask, crateMask, entryLocal);
            int[] solution = installed.solve();
            assertNotNull("installed board lost its solution", solution);
            assertTrue(solution.length >= 5);
        } finally {
            Random.exitDeterministicScope();
        }
    }

    @Test
    public void painterLeavesBoardFloorWhenRoomIsTooSmall() {
        TestLevel level = new TestLevel(16, 16);
        // room.width()=5 -> inner board 4x4, still valid; make inner board 2x2 instead
        Room room = makeRoom(level, 2, 2, 4, 4, 2, 3);
        SokobanPainter.paint(level, room);
        for (LevelObject o : level.getAllLevelObjects()) {
            assertFalse(o instanceof SokobanCrate);
            assertFalse(o instanceof SokobanGoal);
        }
        assertEquals(Terrain.EMPTY, level.map[level.cell(2 + 1, 2 + 1)]);
    }

    // ------------------------------------------------------------ gameplay

    @Test
    public void correctSolutionSpawnsChestPrizeAndLocksCrates() {
        Random.seedNewGame(4242L);
        Random.enterDeterministicScope();
        try {
            Game game = makePaintedGame(9001L, 16, 16, 2, 2, 8, 8, 2, 5);
            SokobanPuzzle puzzle = game.puzzleFromBoard();
            int[] solution = puzzle.solve();
            assertNotNull(solution);

            int hpBefore = game.hero.hp();
            solveWithHero(game, solution);

            for (SokobanCrate crate : game.crates) {
                assertTrue("board must be marked solved", crate.solved);
                int lx = crate.pos % game.level.getWidth() - crate.boardLeft;
                int ly = crate.pos / game.level.getWidth() - crate.boardTop;
                assertEquals("all crates must rest on goals", '1', crate.goals.charAt(ly * crate.boardWidth + lx));
            }

            Heap prize = game.level.getHeap(game.crates.get(0).rewardPos);
            assertNotNull("solved board must drop a prize chest on rewardPos", prize);
            assertEquals(Heap.Type.CHEST, prize.type);
            assertFalse("prize heap must contain an item", prize.isEmpty());
            assertEquals("solving must not hurt the hero", hpBefore, game.hero.hp());

            // solved crates refuse further pushes
            SokobanCrate crate = game.crates.get(0);
            int posBefore = crate.pos;
            crate.push(game.hero);
            assertEquals(posBefore, crate.pos);
        } finally {
            Random.exitDeterministicScope();
        }
    }

    @Test
    public void deadlockingPushDamagesHeroAndResetsBoard() {
        Random.seedNewGame(555L);
        Random.enterDeterministicScope();
        try {
            TestLevel level = new TestLevel(16, 16);
            Dungeon.level = level;
            level.levelId = "1";
            Treasury.reset();

            int left = 3;
            int top = 3;
            int w = 5;
            int h = 5;
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    level.set(level.cell(left + x, top + y), Terrain.EMPTY);
                }
            }

            int entryPos = level.cell(left + 2, top + 4);
            int rewardPos = level.cell(left + 4, top + 4);
            StringBuilder walls = new StringBuilder();
            StringBuilder goals = new StringBuilder();
            for (int i = 0; i < w * h; i++) {
                walls.append('0');
                goals.append(i == 4 * w + 4 ? '1' : '0');
            }

            SokobanGoal goal = new SokobanGoal(level.cell(left + 4, top + 4));
            goal.boardLeft = left;
            goal.boardTop = top;
            goal.boardWidth = w;
            goal.boardHeight = h;
            level.putLevelObject(goal);

            // crate starts in the middle; pushing it up then left corners it at (0,0)
            SokobanCrate crate = new SokobanCrate(level.cell(left + 1, top + 1));
            crate.boardLeft = left;
            crate.boardTop = top;
            crate.boardWidth = w;
            crate.boardHeight = h;
            crate.startPos = crate.pos;
            crate.entryPos = entryPos;
            crate.rewardPos = rewardPos;
            crate.walls = walls.toString();
            crate.goals = goals.toString();
            level.putLevelObject(crate);

            Hero hero = newHero();
            hero.setPos(level.cell(left + 2, top + 2));

            int hpBefore = hero.hp();
            assertTrue("setup push up must succeed", pushFrom(hero, crate, level.cell(left + 1, top + 2)));
            assertEquals(level.cell(left + 1, top + 0), crate.pos);
            assertFalse(crate.solved);
            assertEquals(hpBefore, hero.hp());

            // hero at (2,0) pushes the crate left into the corner (0,0)
            hero.setPos(level.cell(left + 2, top + 0));
            assertFalse("deadlocking push must abort the hero step after punishment", crate.push(hero));

            // deadlock is detected synchronously, so the crate is already back at its start
            assertFalse("deadlock must not solve the board", crate.solved);
            assertTrue("deadlocking must hurt the hero", hero.hp() < hpBefore);
            assertTrue("punishment must not kill the hero", hero.hp() > 0);
            assertEquals("deadlocking must send hero back to the entrance", entryPos, hero.pos);
            assertEquals("deadlocking must reset the crate to its start", crate.startPos, crate.pos);
            assertNull("failed board must not drop a prize", level.getHeap(rewardPos));
        } finally {
            Random.exitDeterministicScope();
        }
    }

    // ------------------------------------------------------------ helpers

    private static class TestLevel extends Level {
        TestLevel(int w, int h) {
            width = w;
            height = h;
            int len = getLength();
            map = new int[len];
            Arrays.fill(map, Terrain.EMPTY);
            visited = new boolean[len];
            mapped = new boolean[len];
            fieldOfView = new boolean[len];
            passable = new boolean[len];
            losBlocking = new boolean[len];
            flammable = new boolean[len];
            secret = new boolean[len];
            solid = new boolean[len];
            avoid = new boolean[len];
            water = new boolean[len];
            pit = new boolean[len];
            nearWalls = new boolean[len];
            allCells = new boolean[len];
            discoverable = new boolean[len];
            NEIGHBOURS4 = new int[]{-w, +1, +w, -1};
            NEIGHBOURS5 = new int[]{0, -w, +1, +w, -1};
            NEIGHBOURS8 = new int[]{+1, -1, +w, -w,
                    +1 + w, +1 - w, -1 + w, -1 - w};
            NEIGHBOURS9 = new int[]{0, +1, -1, +w, -w,
                    +1 + w, +1 - w, -1 + w, -1 - w};
            buildFlagMaps();
        }

        @Override
        protected boolean build() {
            return true;
        }

        @Override
        protected void decorate() {
        }

        @Override
        protected void createMobs() {
        }

        @Override
        protected void createItems() {
        }
    }

    private static class Game {
        TestLevel level;
        Hero hero;
        List<SokobanGoal> goals = new ArrayList<>();
        List<SokobanCrate> crates = new ArrayList<>();
        int left;
        int top;
        int w;
        int h;

        SokobanPuzzle puzzleFromBoard() {
            SokobanCrate first = crates.get(0);
            long walls = parseMask(first.walls);
            long goalMask = parseMask(first.goals);
            long crateMask = 0;
            for (SokobanCrate crate : crates) {
                int lx = crate.pos % level.getWidth() - left;
                int ly = crate.pos / level.getWidth() - top;
                crateMask |= 1L << (ly * w + lx);
            }
            int entryLocal = (first.entryPos / level.getWidth() - top) * w
                    + (first.entryPos % level.getWidth() - left);
            return new SokobanPuzzle(w, h, walls, goalMask, crateMask, entryLocal);
        }
    }

    private static Room makeRoom(TestLevel level, int left, int top, int right, int bottom,
                                 int doorX, int doorY) {
        Room room = new Room();
        room.set(left, top, right, bottom);
        Room neighbour = new Room();
        room.connected.put(neighbour, new Room.Door(doorX, doorY));
        room.neighbours.add(neighbour);
        return room;
    }

    private static Game makePaintedGame(long seed, int levelW, int levelH,
                                        int left, int top, int right, int bottom,
                                        int doorX, int doorY) {
        Random.seedNewGame(seed);
        TestLevel level = new TestLevel(levelW, levelH);
        Dungeon.level = level;
        level.levelId = "1";
        Treasury.reset();

        Room room = makeRoom(level, left, top, right, bottom, doorX, doorY);
        SokobanPainter.paint(level, room);

        Game game = new Game();
        game.level = level;
        game.left = left + 1;
        game.top = top + 1;
        game.w = room.width() - 1;
        game.h = room.height() - 1;
        for (LevelObject o : level.getAllLevelObjects()) {
            if (o instanceof SokobanGoal) {
                game.goals.add((SokobanGoal) o);
            } else if (o instanceof SokobanCrate) {
                game.crates.add((SokobanCrate) o);
            }
        }
        assertFalse(game.crates.isEmpty());

        int entryPos = game.crates.get(0).entryPos;
        game.hero = newHero();
        game.hero.setPos(entryPos);
        return game;
    }

    private static Hero newHero() {
        if (GameLoop.loadingOrSaving == null) {
            GameLoop.loadingOrSaving = new ConcurrencyProvider().createAtomicInteger(0);
        }
        if (Camera.main == null) {
            Camera.main = new Camera(0, 0, 480, 640, 1f);
        }
        // Hero(int) calls live() -> Buff.affect which needs an initialized Dungeon.hero;
        // plain Hero() builds the actor, then we give it HP ourselves
        Hero hero = new Hero();
        Dungeon.setHero(hero);
        hero.hp(30);
        Actor.add(hero);
        return hero;
    }

    private static void solveWithHero(Game game, int[] solution) {
        SokobanPuzzle puzzle = game.puzzleFromBoard();
        int w = game.w;
        int x = puzzle.player % w;
        int y = puzzle.player / w;
        java.util.Map<Integer, SokobanCrate> byLocal = new java.util.HashMap<>();
        for (SokobanCrate crate : game.crates) {
            int lx = crate.pos % game.level.getWidth() - game.left;
            int ly = crate.pos / game.level.getWidth() - game.top;
            byLocal.put(ly * w + lx, crate);
        }

        for (int dir : solution) {
            int nx = x + SokobanPuzzle.DX[dir];
            int ny = y + SokobanPuzzle.DY[dir];
            int nlocal = ny * w + nx;
            SokobanCrate crate = byLocal.remove(nlocal);
            if (crate != null) {
                game.hero.setPos(game.level.cell(game.left + x, game.top + y));
                assertTrue("push must succeed", crate.push(game.hero));
                int nbx = nx + SokobanPuzzle.DX[dir];
                int nby = ny + SokobanPuzzle.DY[dir];
                byLocal.put(nby * w + nbx, crate);
            }
            x = nx;
            y = ny;
        }
    }

    private static boolean pushFrom(Hero hero, SokobanCrate crate, int heroCell) {
        hero.setPos(heroCell);
        return crate.push(hero);
    }

    private static long parseMask(String mask) {
        long res = 0;
        for (int i = 0; i < mask.length(); i++) {
            if (mask.charAt(i) == '1') {
                res |= 1L << i;
            }
        }
        return res;
    }

    private static boolean reachable(SokobanPuzzle p, int from, int to) {
        if (from == to) {
            return true;
        }
        boolean[] seen = new boolean[p.w * p.h];
        java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
        queue.add(from);
        seen[from] = true;
        while (!queue.isEmpty()) {
            int cur = queue.poll();
            int cx = cur % p.w;
            int cy = cur / p.w;
            for (int d = 0; d < 4; d++) {
                int nx = cx + SokobanPuzzle.DX[d];
                int ny = cy + SokobanPuzzle.DY[d];
                if (!p.floor(nx, ny)) {
                    continue;
                }
                int next = ny * p.w + nx;
                if (((p.crates >>> next) & 1L) != 0 || seen[next]) {
                    continue;
                }
                if (next == to) {
                    return true;
                }
                seen[next] = true;
                queue.add(next);
            }
        }
        return false;
    }

    private static void verifyMoveString(int w, int h, long walls, long goals, long crates,
                                         int player, String solution) {
        long cratesNow = crates;
        int pos = player;
        for (int i = 0; i < solution.length(); i++) {
            char ch = solution.charAt(i);
            int d = "URDL".indexOf(ch);
            assertTrue("bad move char " + ch, d >= 0);
            int px = pos % w;
            int py = pos / w;
            int nx = px + SokobanPuzzle.DX[d];
            int ny = py + SokobanPuzzle.DY[d];
            assertTrue("solution walks into a wall/off board", nx >= 0 && ny >= 0 && nx < w && ny < h);
            int ncell = ny * w + nx;
            assertTrue("solution walks into a wall", ((walls >>> ncell) & 1L) == 0);
            long bit = 1L << ncell;
            if ((cratesNow & bit) != 0) {
                int bx = nx + SokobanPuzzle.DX[d];
                int by = ny + SokobanPuzzle.DY[d];
                assertTrue("solution pushes a crate into a wall/off board",
                        bx >= 0 && by >= 0 && bx < w && by < h);
                int bcell = by * w + bx;
                assertTrue("solution pushes into a wall", ((walls >>> bcell) & 1L) == 0);
                long bbit = 1L << bcell;
                assertTrue("solution pushes a crate into another crate", (cratesNow & bbit) == 0);
                cratesNow = (cratesNow & ~bit) | bbit;
            }
            pos = ncell;
        }
        assertEquals("solution does not put every crate on a goal", goals, cratesNow);
    }

    private static void verifySolution(SokobanPuzzle p, int[] solution) {
        long crates = p.crates;
        int player = p.player;
        for (int dir : solution) {
            int px = player % p.w;
            int py = player / p.w;
            int nx = px + SokobanPuzzle.DX[dir];
            int ny = py + SokobanPuzzle.DY[dir];
            assertTrue("solution walks off the floor", p.floor(nx, ny));
            int ncell = ny * p.w + nx;
            long bit = 1L << ncell;
            if ((crates & bit) != 0) {
                int bx = nx + SokobanPuzzle.DX[dir];
                int by = ny + SokobanPuzzle.DY[dir];
                assertTrue("solution pushes a crate into a wall", p.floor(bx, by));
                int bcell = by * p.w + bx;
                long bbit = 1L << bcell;
                assertTrue("solution pushes a crate into another crate", (crates & bbit) == 0);
                crates = (crates & ~bit) | bbit;
            }
            player = ncell;
        }
        assertEquals("solution does not put every crate on a goal", p.goals, crates);
    }
}
