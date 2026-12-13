package com.watabou.noosa.ui;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.platform.input.PointerEvent;
import com.nyrds.platform.input.Touchscreen;
import com.watabou.noosa.Camera;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * A tap must not ghost-fire the button's long click. beta.28 (keyboard r2)
 * dropped the pressed reset on touch up, so every tap fired onLongClick one
 * second later - the catalogue popped over the inventory, items opened the
 * quickslot chooser. Drives the real TouchArea touch pipeline; frames are
 * manual update() ticks of 0.1s each.
 */
public class ButtonLongClickTest {

	private static class ProbeButton extends Button {
		int clicks;
		int longClicks;

		@Override
		protected void onClick() {
			clicks++;
		}

		@Override
		protected boolean onLongClick() {
			longClicks++;
			return true;
		}
	}

	private static ProbeButton place(int x) {
		ProbeButton button = new ProbeButton();
		button.hotArea.camera = new Camera(0, 0, 100, 100, 1f);
		button.hotArea.x = x;
		button.hotArea.y = 10;
		button.hotArea.width = 40;
		button.hotArea.height = 40;
		return button;
	}

	private static void frames(ProbeButton button, int count) {
		for (int i = 0; i < count; i++) {
			GameLoop.elapsed = 0.1f;
			button.update();
		}
	}

	@Test
	public void tapDoesNotGhostFireLongClick_andHeldPressStillDoes() {
		// a tap: click exactly once, no long click a second later
		ProbeButton tapped = place(10);
		Touchscreen.Touch tap = new Touchscreen.Touch(
				new PointerEvent(15, 15, 0, 0, PointerEvent.Type.TOUCH_DOWN));
		Touchscreen.event.dispatch(tap);
		Touchscreen.event.dispatch(tap.up());
		frames(tapped, 15); // 1.5s of frames after the release
		assertEquals(1, tapped.clicks);
		assertEquals(0, tapped.longClicks);

		// a real hold: the long click fires once at 1s and swallows the click
		ProbeButton held = place(60);
		Touchscreen.Touch hold = new Touchscreen.Touch(
				new PointerEvent(65, 15, 1, 0, PointerEvent.Type.TOUCH_DOWN));
		Touchscreen.event.dispatch(hold);
		frames(held, 12); // 1.2s of frames while the finger is down
		assertEquals(1, held.longClicks);
		Touchscreen.event.dispatch(hold.up());
		frames(held, 5);
		assertEquals(1, held.longClicks);
		assertEquals(0, held.clicks);
	}
}
