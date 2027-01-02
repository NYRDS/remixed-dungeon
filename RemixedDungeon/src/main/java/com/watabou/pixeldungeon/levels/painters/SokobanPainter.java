package com.watabou.pixeldungeon.levels.painters;

import com.nyrds.pixeldungeon.levels.objects.SokobanCrate;
import com.nyrds.pixeldungeon.levels.objects.SokobanGoal;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.levels.Room;
import com.watabou.pixeldungeon.levels.Terrain;
import com.watabou.pixeldungeon.levels.sokoban.SokobanPuzzle;

/**
 * Builds a Sokoban board inside a special room. The inner area of the room is the board:
 * board walls become Terrain.WALL, goals are SokobanGoal markers and crates are pushable
 * SokobanCrate objects carrying the immutable layout needed for solve/deadlock checks.
 */
public class SokobanPainter extends Painter {

	public static void paint(Level level, Room room) {
		fill(level, room, Terrain.WALL);
		fill(level, room, 1, Terrain.EMPTY);

		int left = room.left + 1;
		int top = room.top + 1;
		int w = room.width() - 1;
		int h = room.height() - 1;
		if (w < 3 || h < 3 || w > 8 || h > 8 || w * h > 62) {
			return;
		}

		Room.Door entrance = room.entrance();
		int entryX;
		int entryY;
		if (entrance.x == room.left) {
			entryX = left;
			entryY = entrance.y;
		} else if (entrance.x == room.right) {
			entryX = left + w - 1;
			entryY = entrance.y;
		} else if (entrance.y == room.top) {
			entryX = entrance.x;
			entryY = top;
		} else if (entrance.y == room.bottom) {
			entryX = entrance.x;
			entryY = top + h - 1;
		} else {
			return;
		}
		if (entryX < left || entryX >= left + w || entryY < top || entryY >= top + h) {
			return;
		}

		int requiredStart = (entryY - top) * w + (entryX - left);

		SokobanPuzzle puzzle = null;
		for (int attempt = 0; attempt < 8 && puzzle == null; attempt++) {
			puzzle = SokobanPuzzle.generate(w, h, requiredStart);
		}
		if (puzzle == null) {
			return;
		}

		// walls first: level.set on a wall cell removes objects placed there earlier
		StringBuilder wallMask = new StringBuilder(w * h);
		StringBuilder goalMask = new StringBuilder(w * h);
		for (int i = 0; i < w * h; i++) {
			boolean wall = ((puzzle.walls >>> i) & 1L) != 0;
			wallMask.append(wall ? '1' : '0');
			goalMask.append(((puzzle.goals >>> i) & 1L) != 0 ? '1' : '0');
			if (wall) {
				int x = left + i % w;
				int y = top + i / w;
				level.set(level.cell(x, y), Terrain.WALL);
			}
		}

		int entryPos = level.cell(entryX, entryY);
		int rewardPos = chooseRewardPos(level, puzzle, left, top, w, requiredStart);

		for (int i = 0; i < w * h; i++) {
			if (((puzzle.goals >>> i) & 1L) == 0) {
				continue;
			}
			int cell = level.cell(left + i % w, top + i / w);
			SokobanGoal goal = new SokobanGoal(cell);
			goal.boardLeft = left;
			goal.boardTop = top;
			goal.boardWidth = w;
			goal.boardHeight = h;
			level.putLevelObject(goal);
		}

		for (int i = 0; i < w * h; i++) {
			if (((puzzle.crates >>> i) & 1L) == 0) {
				continue;
			}
			int cell = level.cell(left + i % w, top + i / w);
			SokobanCrate crate = new SokobanCrate(cell);
			crate.boardLeft = left;
			crate.boardTop = top;
			crate.boardWidth = w;
			crate.boardHeight = h;
			crate.startPos = cell;
			crate.entryPos = entryPos;
			crate.rewardPos = rewardPos;
			crate.walls = wallMask.toString();
			crate.goals = goalMask.toString();
			crate.solved = false;
			level.putLevelObject(crate);
		}
	}

	private static int chooseRewardPos(Level level, SokobanPuzzle puzzle, int left, int top, int w, int entryLocal) {
		int bestLocal = -1;
		int bestDist = Integer.MAX_VALUE;
		int cx = w / 2;
		int cy = puzzle.h / 2;
		for (Integer local : puzzle.floorCells()) {
			if (((puzzle.goals >>> local) & 1L) != 0 || ((puzzle.crates >>> local) & 1L) != 0) {
				continue;
			}
			if (local == entryLocal) {
				continue;
			}
			int dx = local % w - cx;
			int dy = local / w - cy;
			int dist = dx * dx + dy * dy;
			if (dist < bestDist) {
				bestDist = dist;
				bestLocal = local;
			}
		}
		if (bestLocal < 0) {
			bestLocal = entryLocal;
		}
		return level.cell(left + bestLocal % w, top + bestLocal / w);
	}
}
