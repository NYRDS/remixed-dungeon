
package com.watabou.pixeldungeon.ui;

import android.view.KeyEvent;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.windows.WndHelper;
import com.nyrds.platform.game.RemixedDungeon;
import com.nyrds.platform.input.Keys;
import com.nyrds.platform.input.Keys.Key;
import com.nyrds.platform.input.Touchscreen.Touch;
import com.watabou.noosa.Camera;
import com.watabou.noosa.Gizmo;
import com.watabou.noosa.Group;
import com.watabou.noosa.NinePatch;
import com.watabou.noosa.TouchArea;
import com.watabou.noosa.ui.Button;
import com.watabou.noosa.ui.Component;
import com.watabou.pixeldungeon.Chrome;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.utils.Signal;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;


public class Window extends Group implements Signal.Listener<Key>, IWindow {

	public static final    int GAP           = 2;
	public static final int MARGIN         = 4;
	public  static final int BUTTON_HEIGHT = 18;
	public static final int STD_WIDTH     = 120;

	protected static final int STD_WIDTH_P = 120;
	protected static final int STD_WIDTH_L = 160;

	protected static final int WINDOW_MARGIN = 10;

	// newest alive window last - only the topmost one shows numbered hints
	private static final List<Window> liveWindows = new ArrayList<>();

	/** any modal window is up (the scene-level keyboard must stand down) */
	public static boolean anyWindowOpen() {
		return !liveWindows.isEmpty();
	}

	@Getter
	protected int width;
	@Getter
	protected int height;

	protected final NinePatch chrome;
	
	public static final int TITLE_COLOR = 0xCC33FF;
	
	public Window() {
		this( 0, 0, Chrome.get( Chrome.Type.WINDOW ) );
	}
	
	public Window( int width, int height ) {
		this( width, height, Chrome.get( Chrome.Type.WINDOW ) );
	}
			
	public Window( int width, int height, NinePatch chrome ) {
		super();

		TouchArea blocker = new TouchArea(0, 0, PixelScene.uiCamera.width, PixelScene.uiCamera.height) {
			@Override
			protected void onTouchDown(Touch touch) {
				if (!Window.this.chrome.overlapsScreenPoint(
						(int) touch.current.x,
						(int) touch.current.y)) {

					onBackPressed();
				}
			}
		};
		blocker.camera = PixelScene.uiCamera;
		add(blocker);
		
		this.chrome = chrome;
		
		this.width = width;
		this.height = height;
		
		chrome.setX(-chrome.marginLeft());
		chrome.setY(-chrome.marginTop());
		chrome.size( 
			width - chrome.getX() + chrome.marginRight(),
			height - chrome.getY() + chrome.marginBottom() );
		add( chrome );

		camera = new Camera( 0, 0,
			(int) chrome.width,
			(int) chrome.height,
			PixelScene.defaultZoom );
		camera.x = (int)(GameLoop.width - camera.width * camera.zoom) / 2;
		camera.y = (int)(GameLoop.height - camera.height * camera.zoom) / 2;
		camera.scroll.set(chrome.getX(), chrome.getY());
		Camera.add( camera );
		
		Keys.event.add( this );
		liveWindows.add( this );
	}

	// The frame the ui_tree layout map is measured in (UiAudit.elementRects,
	// the l10n site's screenshots): a window-local point (x, y) sits at
	// (x + contentOffsetX(), y + contentOffsetY()) units from the chrome's
	// top-left corner - the camera's screenRect - and one unit is
	// unitZoom() framebuffer pixels
	public float contentOffsetX() {
		return -chrome.getX();
	}

	public float contentOffsetY() {
		return -chrome.getY();
	}

	public float unitZoom() {
		return camera != null ? camera.zoom : 1f;
	}

	public int stdWidth() {
		return RemixedDungeon.landscape() ? STD_WIDTH_L : STD_WIDTH_P;
	}

	public void resize( int w, int h ) {
		this.width = w;
		this.height = h;

		chrome.size(
			width + chrome.marginHor(),
			height + chrome.marginVer() );

		camera.resize( (int) chrome.width, (int) chrome.height);
		camera.x = (int)(GameLoop.width - camera.screenWidth()) / 2;
		camera.y = (int)(GameLoop.height - camera.screenHeight()) / 2;

		List<Gizmo> snapshot = new ArrayList<>(members);
		for(var member: snapshot) {
			if(member instanceof Component) {
				((Component) member).layout();
			}
		}
	}
	
	public void hide() {
		Group parent = getParent();
		if(parent!=null) {
			parent.remove(this);
		}
		destroy();
	}

	@Override
	public void destroy() {
		super.destroy();
		
		Camera.remove( camera );
		Keys.event.remove( this );
		liveWindows.remove( this );
	}

	@Override
	public void onSignal( Key key ) {
		if (key.pressed) {
			switch (key.code) {
			case Keys.BACK:
				onBackPressed();
				break;
			case Keys.MENU:
				onMenuPressed();
				break;
			default:
				int digit = digitFromKeyCode(key.code);
				if (digit > 0 && GamePreferences.keyHints()) {
					RedButton numbered = numberedButton(digit);
					if (numbered != null) {
						numbered.simulateClick();
					}
				} else {
					onKeyPressed(key.code);
				}
				break;
			}

			// swallow only the press: key-up events must reach the hotkey
			// buttons below, else their down-state sticks and the next
			// press misfires ("fires for the active menu and the next one")
			Keys.event.cancel();
		}
	}

	/**
	 * subclass hook for extra keys (grid cursors, tab switching) - codes here
	 * are android KeyEvent constants; digits are consumed by the numbered-hint
	 * click path above when the hints pref is on. Base: the arrow/Enter
	 * cursor over the dialog buttons.
	 */
	protected boolean onKeyPressed(int code) {
		if (keyNav == null) {
			keyNav = createKeyNav();
		}
		return keyNav.handleKey(code);
	}

	// top-row digit keys only: the numpad is the movement/nav block
	// (desktop sends libGDX codes which match the android KeyEvent constants)
	private static int digitFromKeyCode(int keyCode) {
		if (keyCode >= KeyEvent.KEYCODE_1 && keyCode <= KeyEvent.KEYCODE_9) {
			return keyCode - KeyEvent.KEYCODE_1 + 1;
		}
		return 0;
	}

	private static int digitKeyCode(int digit) {
		return KeyEvent.KEYCODE_1 + digit - 1;
	}

	// hint-walk result scratch: UI lives on the GL thread only, so the three
	// call sites share one list instead of allocating per frame
	private static final ArrayList<RedButton> buttonsScratch = new ArrayList<>();

	private RedButton numberedButton(int n) {
		collectButtons(this, buttonsScratch);
		if (n <= buttonsScratch.size()) {
			return buttonsScratch.get(n - 1);
		}
		return null;
	}

	// recursive pre-order: the number badges must match the visual top-to-bottom
	// order, and a button may legitimately follow a nested group inside a row
	private static void collectButtons(Group group, List<RedButton> out) {
		for (Gizmo gizmo : group.getMembersSnapshot()) {
			if (gizmo instanceof RedButton) {
				RedButton button = (RedButton) gizmo;
				if (button.isVisible() && button.isActive()) {
					out.add(button);
				}
			} else if (gizmo instanceof Group) {
				collectButtons((Group) gizmo, out);
			}
		}
	}

	// arrow/Enter cursor over the dialog buttons; created on the first key
	private KeyNav keyNav;

	// the button cursor of this window (subclasses add focus side effects)
	protected KeyNav createKeyNav() {
		return new KeyNav(this, KeyNav.DIALOG_BUTTONS);
	}

	/** the topmost live window; null without one */
	public static Window topLive() {
		return liveWindows.isEmpty() ? null : liveWindows.get(liveWindows.size() - 1);
	}

	/** the dialog button under the keyboard cursor; null without one */
	public Button keyFocused() {
		return keyNav != null ? keyNav.focused() : null;
	}

	private boolean hintsShown = false;

	@Override
	public void draw() {
		// numbered hints belong to the topmost window only - background windows
		// must not advertise keys that the front window consumes
		if (GamePreferences.keyHints() && liveWindows.size() > 0 && liveWindows.get(liveWindows.size() - 1) == this) {
			assignKeyHints();
			hintsShown = true;
		} else if (hintsShown) {
			clearKeyHints();
			hintsShown = false;
		}
		super.draw();
	}

	private void assignKeyHints() {
		buttonsScratch.clear();
		collectButtons(this, buttonsScratch);

		int numbered = Math.min(buttonsScratch.size(), 9);
		for (int i = 0; i < numbered; i++) {
			buttonsScratch.get(i).setKeyHint(Keys.getKeyLabel(digitKeyCode(i + 1)));
		}
		for (int i = numbered; i < buttonsScratch.size(); i++) {
			buttonsScratch.get(i).setKeyHint(null);
		}
	}

	private void clearKeyHints() {
		buttonsScratch.clear();
		collectButtons(this, buttonsScratch);
		for (int i = 0; i < buttonsScratch.size(); i++) {
			buttonsScratch.get(i).setKeyHint(null);
		}
	}
	
	public void onBackPressed() {
		hide();
	}

    public Window getActiveDialog() {
        List<Gizmo> snapshot = new ArrayList<>(members);
        for(var maybeWindow: snapshot) {
            if(maybeWindow instanceof Window) {
                return (Window) maybeWindow;
            }
        }
        return null;
    }

    public void onMenuPressed() {
	}

	protected void resizeLimited(int wLimit) {
		resize(WndHelper.getLimitedWidth(wLimit),WndHelper.getFullscreenHeight());
	}

	static public Window getParentWindow(Gizmo child) {
		var parent = child.getParent();
		if (parent == null) {
			return null;
		}

		if (parent instanceof Window) {
			return (Window) parent;
		}

		return getParentWindow(parent);
	}

	static public void hideParentWindow(Gizmo child) {
		var parent = getParentWindow(child);
		if (parent != null) {
			parent.hide();
		}
	}

	public void layout() {}
}
