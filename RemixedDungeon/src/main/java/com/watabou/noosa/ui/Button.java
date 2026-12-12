package com.watabou.noosa.ui;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.platform.game.Game;
import com.nyrds.platform.input.Keys;
import com.nyrds.platform.input.Touchscreen.Touch;
import com.nyrds.platform.gfx.BitmapData;
import com.watabou.gltextures.SmartTexture;
import com.watabou.gltextures.TextureCache;
import com.watabou.noosa.BitmapText;
import com.watabou.noosa.Image;
import com.watabou.noosa.TouchArea;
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

	// soft light behind a keyboard-focused button: dark icons barely change
	// under the brightness step, and a filled rectangle over the art looks
	// wrong on non-rectangular buttons. An ellipse hugging the button box.
	private static class FocusGlow extends Image {
		private static final Object CACHE_KEY = FocusGlow.class;
		private static final int RADIUS = 64;

		FocusGlow() {
			if (!TextureCache.contains(CACHE_KEY)) {
				BitmapData bmp = BitmapData.createBitmap(RADIUS * 2, RADIUS * 2);
				bmp.makeHalo(RADIUS, 0x88FFFFFF, 0xFFFFFFFF);
				TextureCache.add(CACHE_KEY, new SmartTexture(bmp));
			}
			texture(CACHE_KEY);
			origin.set(RADIUS);
		}

		void place(float cx, float cy, float rx, float ry) {
			scale.set(rx / RADIUS, ry / RADIUS);
			setX(cx - RADIUS);
			setY(cy - RADIUS);
		}
	}

	private FocusGlow focusGlow;

	private int hotKey = -1; // No hotkey by default
	private Signal.Listener<Keys.Key> keyListener;

	// keyboard hint badge (e.g. the digit a dialog button answers to),
	// label comes from the assigning policy - not limited to numeric keys
	private BitmapText keyHint;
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
				touchDown = false;
				Button.this.lookUp();
				// a focused button stays lit after the tap
				if (focused) {
					Button.this.lookDown();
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

		if (pressed && ((pressTime += GameLoop.elapsed) >= longClick)) {
			pressed = false;
			if (onLongClick()) {

				hotArea.reset();
				processed = true;
				onTouchUp();
				lookUp();
				if (focused) {
					lookDown();
				}

				Game.vibrate(50);
			}
		}
	}
	
	/**
	 * pressed look of the button (brightness step on its own art) - shown
	 * while held and while keyboard-focused; no focus marker is drawn over it
	 */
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
			lookDown();
		} else {
			lookUp();
		}
		if (focused && showFocusHalo()) {
			if (focusGlow == null) {
				focusGlow = new FocusGlow();
				add(focusGlow);
				sendToBack(focusGlow);
			}
			placeFocusGlow();
			focusGlow.setVisible(true);
		} else if (focusGlow != null) {
			focusGlow.setVisible(false);
		}
	}

	/** subclasses with a focus look of their own (ClassShield) turn the glow off */
	protected boolean showFocusHalo() {
		return true;
	}

	private void placeFocusGlow() {
		focusGlow.hardlight(0xFFF4D0);
		focusGlow.alpha(0.6f);
		float pad = Math.min(width, height) * 0.4f;
		focusGlow.place(x + width / 2, y + height / 2, width / 2 + pad, height / 2 + pad);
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
		if (focusGlow != null && focusGlow.getVisible()) {
			placeFocusGlow();
		}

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
