package com.watabou.pixeldungeon.ui;

import android.view.KeyEvent;
import com.nyrds.pixeldungeon.game.KeyBindings;
import com.watabou.noosa.Camera;
import com.watabou.noosa.Gizmo;
import com.watabou.noosa.Group;
import com.watabou.utils.Point;
import com.watabou.noosa.ui.Button;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Arrow/Enter keyboard cursor over the buttons of a scene or a window. Arrows
 * walk the buttons nearest-in-direction (the WndBag grid rule), the focused
 * button lights up (Button focus look, behind the keyboard hints option), Enter clicks it. Digit keys stay separate instant
 * shortcuts (Window key hints). Esc/Back stays with the owner.
 */
public class KeyNav {

	/** which buttons the cursor may land on */
	public interface Filter {
		boolean accepts(Button button);
	}

	// menu scenes: everything clickable but the quit button - Esc/Back is the
	// keyboard exit, an accidental Enter must not kill the game
	public static final Filter SCENE_BUTTONS = button -> !(button instanceof ExitButton);

	// dialogs: every clickable that opts in - item cells/slots and tabs opt
	// out (Button.isKeyNavigable): item grids run their own cursor (WndBag)
	public static final Filter DIALOG_BUTTONS = button -> button.isKeyNavigable();

	private final Group owner;
	private final Filter filter;
	private Button focused;

	public KeyNav(Group owner, Filter filter) {
		this.owner = owner;
		this.filter = filter;
	}

	/**
	 * true if the key was consumed (a movement key or Enter). Without a
	 * cursor yet, the first such key only places it - nothing is activated
	 * by a blind Enter
	 */
	public boolean handleKey(int code) {
		boolean enter = code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_DPAD_CENTER;
		int[] move = enter ? null : KeyBindings.anyMovementDelta(code);
		if (!enter && move == null) {
			return false;
		}

		List<Button> buttons = collectButtons();
		if (buttons.isEmpty()) {
			clearFocus();
			return false;
		}

		if (focused == null || !buttons.contains(focused)) {
			focus(buttons.get(0), true);
			return true;
		}
		if (enter) {
			focused.simulateClick();
			return true;
		}
		Button best = pick(focused, buttons, move[0], move[1]);
		if (best != null) {
			focus(best, true);
		}
		return true;
	}

	/** initial focus; does not run the onFocus hook (safe before the scene is interactive) */
	public void seed(Button button) {
		if (focused == null && button != null) {
			focus(button, false);
		}
	}

	/** the button under the cursor, null without one */
	public Button focused() {
		return focused;
	}

	public void clearFocus() {
		if (focused != null) {
			focused.setFocused(false);
			focused = null;
		}
	}

	/** focus-change hook (StartScene selects the hovered class shield) */
	protected void onFocus(Button button) {
	}

	private void focus(Button button, boolean hook) {
		clearFocus();
		focused = button;
		button.setFocused(true);
		if (hook) {
			onFocus(button);
		}
	}

	// horizontal moves keep to the current row, vertical to the current
	// column; a direction with nothing lined up does nothing, so a list
	// does not jump sideways to a far-off button
	// buttons of one scene live in different cameras and zooms (the title
	// dashboard vs the corner icons) - the cursor compares screen rects
	private static float[] screenRect(Button b) {
		Camera c = b.camera();
		Point p = c.cameraToScreen(b.getX(), b.getY());
		return new float[]{p.x, p.y, b.width() * c.zoom, b.height() * c.zoom};
	}

	private static final Comparator<Button> SCREEN_ORDER =
			(a, b) -> {
				float[] ra = screenRect(a);
				float[] rb = screenRect(b);
				int byY = Float.compare(ra[1], rb[1]);
				return byY != 0 ? byY : Float.compare(ra[0], rb[0]);
			};

	/**
	 * the button the cursor moves to: nearest in the move direction by
	 * default; an owner with a known layout (StartScene: shields over
	 * buttons) replaces the rule
	 */
	protected Button pick(Button from, List<Button> buttons, int dx, int dy) {
		return nearest(from, buttons, dx, dy);
	}

	// nearest button in the move direction, screen space. The distance along
	// the move axis counts full, the sideways offset double - so a row
	// neighbour beats a far one straight ahead. Nothing strictly ahead: the
	// button exactly level in reading order (down/right go forward, up/left
	// go back) - staggered layouts like the title dashboard keep moving
	private static Button nearest(Button from, List<Button> buttons, int dx, int dy) {
		float[] f = screenRect(from);
		float fx = f[0] + f[2] / 2f;
		float fy = f[1] + f[3] / 2f;
		boolean vertical = dx == 0;
		int forward = vertical ? dy : dx;

		Button best = null;
		float bestScore = Float.MAX_VALUE;
		Button level = null;
		float levelDist = Float.MAX_VALUE;

		for (Button b : buttons) {
			if (b == from) {
				continue;
			}
			float[] r = screenRect(b);
			float ddx = r[0] + r[2] / 2f - fx;
			float ddy = r[1] + r[3] / 2f - fy;
			float along = vertical ? ddy : ddx;
			float across = vertical ? ddx : ddy;

			if (along == 0) {
				if (across * forward > 0 && Math.abs(across) < levelDist) {
					levelDist = Math.abs(across);
					level = b;
				}
				continue;
			}
			if (along * forward < 0) {
				continue;
			}
			float score = Math.abs(along) + 2 * Math.abs(across);
			if (score < bestScore) {
				bestScore = score;
				best = b;
			}
		}
		return best != null ? best : level;
	}

	private List<Button> collectButtons() {
		List<Button> out = new ArrayList<>();
		collect(owner, out);
		out.sort(SCREEN_ORDER);
		return out;
	}

	private void collect(Group group, List<Button> out) {
		for (Gizmo gizmo : group.getMembersSnapshot()) {
			if (gizmo instanceof Button) {
				Button button = (Button) gizmo;
				if (button.isVisible() && button.isActive() && filter.accepts(button)) {
					out.add(button);
				}
			}
			if (gizmo instanceof Group) {
				collect((Group) gizmo, out);
			}
		}
	}
}
