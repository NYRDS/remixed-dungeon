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

	// keyboard cursor: a small arrow in the corner of the focused button. The
	// pressed look alone is too faint on dark icon buttons, and anything
	// drawn over the art (rectangle, glow) fights the pixel style
	private static class FocusArrow extends Image {
		private static final Object CACHE_KEY = FocusArrow.class;
		private static final int W = 5;
		private static final int H = 9;

		FocusArrow() {
			if (!TextureCache.contains(CACHE_KEY)) {
				BitmapData bmp = BitmapData.createBitmap(W, H);
				for (int i = 0; i < H; i++) {
					// dark outline triangle, white core inset by one pixel
					int wo = W - Math.abs(i - H / 2);
					int wi = W - 1 - Math.abs(i - 1 - (H - 2) / 2);
					for (int j = 0; j < wo; j++) {
						bmp.setPixel(j, i, 0xFF000000);
					}
					if (i > 0 && i < H - 1) {
						for (int j = 1; j <= wi; j++) {
							bmp.setPixel(j, i, 0xFFFFFFFF);
						}
					}
				}
				TextureCache.add(CACHE_KEY, new SmartTexture(bmp));
			}
			texture(CACHE_KEY);
		}

		// top-left corner inside the button box - outside it would sit on
		// window frames and neighbouring buttons (toolbar). Icons and labels
		// are centered, the corner is free
		void place(float bx, float by) {
			setX(Math.round(bx) + 1);
			setY(Math.round(by) + 1);
		}
	}

	private FocusArrow focusArrow;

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
		if (focusArrow == null) {
			focusArrow = new FocusArrow();
			add(focusArrow);
		}
		focusArrow.setVisible(focused && showFocusArrow());
		if (focused) {
			placeFocusArrow();
		}
	}

	/** subclasses with a focus look of their own (ClassShield) skip the arrow */
	protected boolean showFocusArrow() {
		return true;
	}

	private void placeFocusArrow() {
		focusArrow.place(x, y);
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
		if (focusArrow != null && focusArrow.getVisible()) {
			placeFocusArrow();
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
