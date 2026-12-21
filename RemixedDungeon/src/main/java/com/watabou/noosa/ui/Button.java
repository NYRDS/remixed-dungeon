package com.watabou.noosa.ui;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.platform.game.Game;
import com.nyrds.platform.input.Keys;
import com.nyrds.platform.input.Touchscreen.Touch;
import com.watabou.noosa.BitmapText;
import com.watabou.noosa.Gizmo;
import com.watabou.noosa.Group;
import com.watabou.noosa.Image;
import com.watabou.noosa.TouchArea;
import com.watabou.noosa.Visual;
import com.watabou.utils.Signal;

public class Button extends Component {

	private static final float longClick = 1f;

	protected TouchArea hotArea;

	private boolean pressed;
	private boolean touchDown;
	private float   pressTime;

	private boolean processed;
	
	// keyboard/gamepad cursor sits on this button: it keeps its pressed look
	private boolean focused;

	// soft breathing light over a keyboard-focused button: the pressed look
	// alone is too faint on dark icons, and anything drawn over or behind the
	// art (rectangle, glow, arrow) fights the pixel style. A steady light
	// reads as blown-out, so it breathes between FOCUS_MIN and FOCUS_MAX
	// (a lit grey stone icon swings 73..101 of 255)
	// (full cycle every FOCUS_PERIOD seconds). Keyboard-only, lives under the
	// keyboard hints option
	private static final float FOCUS_MIN = 0.06f;
	private static final float FOCUS_MAX = 0.17f;
	private static final float FOCUS_PERIOD = 1.6f;
	private boolean lit;
	private float focusTime;

	private int hotKey = -1; // No hotkey by default
	private Signal.Listener<Keys.Key> keyListener;

	// keyboard hint badge (e.g. the digit a dialog button answers to),
	// label comes from the assigning policy - not limited to numeric keys
	private BitmapText keyHint;

	// layout audit: the digit badge is corner chrome that may legitimately sit
	// over the label's tail (a full icon+label row fills its button) - the
	// sibling-overlap check must not treat it as a layout defect (bd hpa1)
	public Gizmo keyHintBadge() {
		return keyHint;
	}
	private String keyHintLabel;

	@Override
	protected void createChildren() {
		hotArea = new TouchArea( 0, 0, 0, 0 ) {
			@Override
			protected void onTouchDown(Touch touch) {
				pressed = true;
				pressTime = 0;
				processed = false;
				touchDown = true;
				Button.this.lookDown();
				Button.this.onTouchDown();
			}
			@Override
			protected void onTouchUp(Touch touch) {
				// a lifted finger ends the press: the pending long click must
				// not fire a second later (r2 dropped this reset - every tap
				// ghost-fired the button's onLongClick after 1s)
				pressed = false;
				touchDown = false;
				Button.this.lookUp();
				// a focused button keeps its focus look after the tap
				if (focused) {
					applyFocusLook();
				}
			}
			@Override
			protected void onClick( Touch touch ) {
				if (!processed) {
					Button.this.onClick();
				}
			}

			@Override
			public void onSignal(Touch touch) {
				if(!isVisible() || !Button.this.isActive()) {
					return;
				}
				super.onSignal(touch);
			}
		};
		add( hotArea );
	}
	
	@Override
	public void update() {
		super.update();
		
		hotArea.setActive(getVisible());

		if (lit) {
			focusTime += GameLoop.elapsed;
			float wave = 0.5f + 0.5f * (float) Math.sin(focusTime * (float) Math.PI * 2f / FOCUS_PERIOD);
			light(this, FOCUS_MIN + (FOCUS_MAX - FOCUS_MIN) * wave);
		}

		// key badges are keyboard-only decoration: follow the option live
		if (keyHint != null && keyHint.getVisible() != keyHintsOn()) {
			keyHint.setVisible(keyHintsOn());
			layout();
		}

		if (pressed && ((pressTime += GameLoop.elapsed) >= longClick)) {
			pressed = false;
			if (onLongClick()) {

				hotArea.reset();
				processed = true;
				onTouchUp();
				lookUp();
				if (focused) {
					applyFocusLook();
				}

				Game.vibrate(50);
			}
		}
	}
	
	/** pressed look of the button (brightness step on its own art) */
	protected void lookDown() {}
	protected void lookUp() {}

	/** sound etc. on a real touch; the focus cursor does not run these */
	protected void onTouchDown() {}
	protected void onTouchUp() {}

	public void setFocused(boolean value) {
		if (focused == value) {
			return;
		}
		focused = value;
		// under a finger the release picks the right look
		if (touchDown) {
			return;
		}
		if (focused) {
			applyFocusLook();
		} else {
			removeFocusLook();
		}
	}

	// keyboard visuals - key badges and the focus look - all behind the hints option
	private boolean keyHintsOn() {
		return GamePreferences.keyHints() && keyHintLabel != null && !keyHintLabel.isEmpty();
	}

	private boolean focusLook() {
		return GamePreferences.keyHints();
	}

	/** subclasses with a focus look of their own (ClassShield) skip the light */
	protected boolean focusLight() {
		return true;
	}

	private void applyFocusLook() {
		if (!focusLook()) {
			return;
		}
		lookDown();
		if (focusLight()) {
			lit = true;
			focusTime = 0;
			light(this, FOCUS_MAX);
		}
	}

	private void removeFocusLook() {
		if (lit) {
			light(this, 0);
			lit = false;
		}
		lookUp();
	}

	private static void light(Gizmo gizmo, float value) {
		if (gizmo instanceof Visual) {
			Visual v = (Visual) gizmo;
			v.ra = v.ga = v.ba = value;
		}
		if (gizmo instanceof Group) {
			for (Gizmo child : ((Group) gizmo).getMembersSnapshot()) {
				light(child, value);
			}
		}
	}

	public boolean isFocused() {
		return focused;
	}

	/** false keeps the button out of the keyboard cursor (KeyNav) */
	public boolean isKeyNavigable() {
		return true;
	}

	protected void onClick() {}
	
	protected boolean onLongClick() {
		return false;
	}

	public void simulateClick() {
		onClick();
	}
	
	public void setHotKey(int keyCode) {
		// Remove existing listener if it exists
		if (keyListener != null) {
			Keys.event.remove(keyListener);
			keyListener = null;
		}
		
		hotKey = keyCode;
		
		// Only create and add listener if we have a valid hotkey
		if (hotKey != -1) {
			keyListener = new Signal.Listener<Keys.Key>() {
				private boolean keyDown = false;
				private long pressStartTime = 0;
				
				@Override
				public void onSignal(Keys.Key key) {
					if (key.code == hotKey && isVisible() && isActive()) {
						if (key.pressed && !keyDown) {
							keyDown = true;
							pressStartTime = System.currentTimeMillis();
						} else if (!key.pressed && keyDown) {
							keyDown = false;
							long pressDuration = System.currentTimeMillis() - pressStartTime;

							if (pressDuration > 500) {
								onLongClick();
							} else {
								onClick();
							}
						}
					}
				}
			};
			Keys.event.add(keyListener);
		}
	}
	
	public int getHotKey() {
		return hotKey;
	}

	/**
	 * Show a keyboard hint badge in the top-right corner (null or empty hides
	 * it). The label is free-form - digits today, any Keys.getKeyLabel text
	 * tomorrow. Styled per app by {@link #createKeyHint()}; no badge without it.
	 */
	public void setKeyHint(String label) {
		if (label != null && label.equals(keyHintLabel)) {
			return;
		}
		keyHintLabel = label;
		if (keyHint == null) {
			keyHint = createKeyHint();
			if (keyHint == null) {
				return;
			}
			add(keyHint);
		}
		// the badges are keyboard-only decoration
		if (label == null || label.isEmpty()) {
			keyHint.setVisible(false);
			return;
		}
		keyHint.text(label);
		keyHint.setVisible(true);
		layout();
	}

	/** app-styled badge text; null in the engine layer - the app picks its font */
	protected BitmapText createKeyHint() {
		return null;
	}

	@Override
    public void layout() {
		//GLog.debug("hot area: %3.0f %3.0f %3.0f %3.0f", x, y, width, height);
		hotArea.setX(x);
		hotArea.setY(y);
		hotArea.setWidth(width);
		hotArea.setHeight(height);

		if (keyHint != null && keyHint.isVisible()) {
			keyHint.setX(x + width - keyHint.width() - 1);
			keyHint.setY(y + 1);
		}
	}
	
	@Override
	public void destroy() {
		super.destroy();
		if (keyListener != null) {
			Keys.event.remove(keyListener);
			keyListener = null;
		}
	}
}
