package com.watabou.pixeldungeon.ui;

import android.view.KeyEvent;
import com.nyrds.pixeldungeon.game.KeyBindings;
import com.watabou.noosa.Camera;
import com.watabou.noosa.ColorBlock;
import com.watabou.noosa.Gizmo;
import com.watabou.noosa.Group;
import com.watabou.noosa.ui.Button;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Arrow/Enter keyboard navigation for menu scenes: walks the scene's buttons
 * nearest-in-direction (the WndBag grid rule), marks the focused one with a
 * translucent overlay, Enter clicks it. Lets the front menus be driven with
 * the keyboard alone; Esc/Back stays with each scene's onBackPressed.
 */
public class SceneKeyNav {

	private static final int MARKER_COLOR = 0x30FFFFFF;

	private final Group scene;
	private final ColorBlock marker;
	private Button focused;

	public SceneKeyNav(Group scene) {
		this.scene = scene;
		marker = new ColorBlock(1, 1, MARKER_COLOR);
		marker.setVisible(false);
		scene.add(marker);
	}

	/** true if the key was consumed (movement keys, Enter) */
	public boolean handleKey(int code) {
		if (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_DPAD_CENTER) {
			if (focused != null) {
				focused.simulateClick();
				return true;
			}
			return false;
		}

		int[] move = KeyBindings.anyMovementDelta(code);
		if (move != null) {
			moveFocus(move[0], move[1]);
			return true;
		}
		return false;
	}

	/** initial focus; does not run the onFocus hook (safe before the scene is interactive) */
	public void seed(Button button) {
		if (focused == null && button != null) {
			focus(button, false);
		}
	}

	public void clearFocus() {
		focused = null;
		marker.setVisible(false);
	}

	/** focus-change hook (StartScene selects the hovered class shield) */
	protected void onFocus(Button button) {
	}

	private void focus(Button button, boolean hook) {
		focused = button;
		marker.camera = button.camera != null ? button.camera : Camera.main;
		marker.setX(button.getX());
		marker.setY(button.getY());
		marker.size(button.width(), button.height());
		marker.setVisible(true);
		scene.bringToFront(marker);
		if (hook) {
			onFocus(button);
		}
	}

	private void moveFocus(int dx, int dy) {
		List<Button> buttons = collectButtons();
		if (buttons.isEmpty()) {
			clearFocus();
			return;
		}
		if (focused == null || !buttons.contains(focused)) {
			focused = null;
			focus(buttons.get(0), true);
			return;
		}
		Button best = nearest(focused, buttons, dx, dy);
		if (best != null) {
			focus(best, true);
		}
	}

	// horizontal moves prefer the row band, vertical the column band; fall
	// back to the nearest button in the half-plane when the band is empty
	private static Button nearest(Button from, List<Button> buttons, int dx, int dy) {
		float fx = from.getX() + from.width() / 2f;
		float fy = from.getY() + from.height() / 2f;

		Button bandedBest = null;
		float bandedDist = Float.MAX_VALUE;
		Button freeBest = null;
		float freeDist = Float.MAX_VALUE;

		for (Button b : buttons) {
			if (b == from) {
				continue;
			}
			float bx = b.getX() + b.width() / 2f;
			float by = b.getY() + b.height() / 2f;
			float ddx = bx - fx;
			float ddy = by - fy;

			boolean inDir;
			float axisDist;
			boolean banded;
			if (dy == 0) {
				inDir = ddx * dx > 0;
				axisDist = Math.abs(ddx);
				banded = by >= from.getY() - b.height() && by <= from.getY() + from.height() + b.height();
			} else {
				inDir = ddy * dy > 0;
				axisDist = Math.abs(ddy);
				banded = bx >= from.getX() - b.width() && bx <= from.getX() + from.width() + b.width();
			}

			if (!inDir) {
				continue;
			}

			float freeDist2 = ddx * ddx + ddy * ddy;
			if (banded && axisDist < bandedDist) {
				bandedDist = axisDist;
				bandedBest = b;
			}
			if (freeDist2 < freeDist) {
				freeDist = freeDist2;
				freeBest = b;
			}
		}
		return bandedBest != null ? bandedBest : freeBest;
	}

	private static final Comparator<Button> SCREEN_ORDER =
			(a, b) -> {
				int byY = Float.compare(a.getY(), b.getY());
				return byY != 0 ? byY : Float.compare(a.getX(), b.getX());
			};

	private List<Button> collectButtons() {
		List<Button> out = new ArrayList<>();
		collect(scene, out);
		out.sort(SCREEN_ORDER);
		return out;
	}

	private static void collect(Group group, List<Button> out) {
		for (Gizmo gizmo : group.getMembersSnapshot()) {
			// the quit button stays off the focus ring: Esc/Back is the
			// keyboard exit, an accidental Enter must not kill the game
			if (gizmo instanceof ExitButton) {
				continue;
			}
			if (gizmo instanceof Button && gizmo.isVisible() && gizmo.isActive()) {
				out.add((Button) gizmo);
			} else if (gizmo instanceof Group) {
				collect((Group) gizmo, out);
			}
		}
	}
}
