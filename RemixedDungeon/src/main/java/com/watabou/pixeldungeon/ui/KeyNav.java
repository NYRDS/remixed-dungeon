package com.watabou.pixeldungeon.ui;

import android.view.KeyEvent;
import com.nyrds.pixeldungeon.game.KeyBindings;
import com.nyrds.pixeldungeon.windows.BasicBox;
import com.watabou.noosa.Camera;
import com.watabou.noosa.Gizmo;
import com.watabou.noosa.Group;
import com.watabou.noosa.Visual;
import com.watabou.utils.Point;
import com.watabou.noosa.ui.Button;
import com.watabou.noosa.ui.Component;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Arrow/Enter keyboard cursor over the buttons of a scene or a window. Arrows
 * Up/Down go to the control with the closest x among those above/below
 * (Left/Right mirrored), the focused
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
		Button best = nearest(focused, buttons, move[0], move[1]);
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
		onFocused(button);
	}

	/** every focus change (seeding too) - owners scroll the button into view */
	protected void onFocused(Button button) {
	}

	// Up/Down leave the current row: among the buttons whose centre is
	// strictly above (below), the one with the closest x - closest y breaks
	// a tie. Left/Right mirror that (strictly left/right, closest y). The
	// direction is never traded away: Up never moves down. Nothing ahead:
	// the cursor stays
	// buttons of one scene live in different cameras and zooms (the title
	// dashboard vs the corner icons) - the cursor compares screen rects
	// debug/tests: the rect the cursor's geometry works with, for a button
	// of this owner (same chain sum as nearest())
	public float[] debugScreenRect(Button b) {
		return screenRect(b);
	}

	private static float[] screenRect(Button b) {
		Camera c = b.camera();
		Point p = c.cameraToScreen(rootX(b), rootY(b));
		return new float[]{p.x, p.y, b.width() * c.zoom, b.height() * c.zoom};
	}

	// a button's x/y are relative to ITS parent (a row box inside the
	// window body inside the window...), and a Component keeps its own x/y
	// apart from Visual's - so read the Component way and sum up the chain
	// to the owner of the button's camera (the scene, the window): its
	// origin is the camera's
	private static Gizmo cameraOwner(Button b) {
		Camera c = b.camera();
		Gizmo owner = b;
		while (owner.getParent() != null && owner.getParent().camera() == c) {
			owner = owner.getParent();
		}
		return owner;
	}

	// the x (or y) of a widget inside its camera owner's space: the chain
	// sum below. A BasicBox (HBox/VBox/Selector) places its children at
	// box.pos + offset - they carry the box's offset already - so the box's
	// own link is skipped, or its offset counts twice
	public static float chainOffset(Gizmo g, Gizmo owner, boolean xAxis) {
		float sum = 0;
		for (; g != null && g != owner; g = g.getParent()) {
			if (g instanceof BasicBox) {
				continue;
			}
			if (g instanceof Component) {
				sum += xAxis ? ((Component) g).getX() : ((Component) g).getY();
			} else if (g instanceof Visual) {
				sum += xAxis ? ((Visual) g).x : ((Visual) g).y;
			}
		}
		return sum;
	}

	private static float sumAxis(Button b, boolean xAxis) {
		return chainOffset(b, cameraOwner(b), xAxis);
	}

	private static float rootX(Button b) {
		return sumAxis(b, true);
	}

	private static float rootY(Button b) {
		return sumAxis(b, false);
	}

	private static final Comparator<Button> SCREEN_ORDER =
			(a, b) -> {
				float[] ra = screenRect(a);
				float[] rb = screenRect(b);
				int byY = Float.compare(ra[1], rb[1]);
				return byY != 0 ? byY : Float.compare(ra[0], rb[0]);
			};

	private static Button nearest(Button from, List<Button> buttons, int dx, int dy) {
		float[] f = screenRect(from);
		float fx = f[0] + f[2] / 2f;
		float fy = f[1] + f[3] / 2f;
		boolean vertical = dy != 0;

		Button best = null;
		float bestMain = Float.MAX_VALUE;
		float bestSide = Float.MAX_VALUE;

		for (Button b : buttons) {
			if (b == from) {
				continue;
			}
			float[] r = screenRect(b);
			float ddx = r[0] + r[2] / 2f - fx;
			float ddy = r[1] + r[3] / 2f - fy;
			// the move axis (must differ) and the alignment axis (closest)
			float along = vertical ? ddy : ddx;
			float across = vertical ? ddx : ddy;

			// strictly in the pressed direction
			if (along * (vertical ? dy : dx) <= 0) {
				continue;
			}
			float main = Math.abs(across);
			float side = Math.abs(along);
			if (main < bestMain - 0.5f || (Math.abs(main - bestMain) <= 0.5f && side < bestSide)) {
				bestMain = main;
				bestSide = side;
				best = b;
			}
		}
		return best;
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
