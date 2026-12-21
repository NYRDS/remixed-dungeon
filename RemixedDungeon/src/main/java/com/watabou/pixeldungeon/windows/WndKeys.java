
package com.watabou.pixeldungeon.windows;

import android.view.KeyEvent;
import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.game.KeyBindings;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.windows.WndHelper;
import com.nyrds.platform.input.Keys;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.GuiProperties;
import com.watabou.noosa.Gizmo;
import com.watabou.noosa.Text;
import com.watabou.noosa.ui.Component;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.ui.RedButton;
import com.watabou.pixeldungeon.ui.ScrollPane;
import com.watabou.pixeldungeon.ui.Window;
import com.watabou.utils.GameMath;
import com.watabou.utils.Signal;
import org.jetbrains.annotations.NotNull;

/**
 * The keyboard cheat sheet AND the rebinding UI: one row per rebindable
 * action showing its current key; clicking a row captures the next pressed
 * key (Esc cancels the capture). Opened by F1 and from the UI settings.
 */
@LuaInterface
public class WndKeys extends Window {

	// clamped per instance: the window lays out in defaultZoom units and
	// 150 ran past a narrow portrait canvas (title cut at the left edge)
	private final int wndWidth;
	private static final int ROW_HEIGHT = 16;

	private final Component rows = new Component();
	private ScrollPane zone;
	private final Text prompt;
	private final Text title;

	private KeyBindings.Action pendingAction;
	private Signal.Listener<Keys.Key> captureListener;
	private RedButton resetBtn;

	public WndKeys() {
		super();

		wndWidth = WndHelper.getLimitedWidth(150);

		title = PixelScene.createMultiline(StringsManager.getVar(R.string.WndKeys_Title), GuiProperties.titleFontSize());
		title.maxWidth(wndWidth - MARGIN * 2);
		title.setX(MARGIN);
		title.setY(MARGIN);
		title.hardlight(TITLE_COLOR);
		add(title);

		prompt = PixelScene.createMultiline("", GuiProperties.regularFontSize());
		prompt.maxWidth(wndWidth - MARGIN * 2);
		prompt.setX(MARGIN);
		prompt.setY(title.bottom() + MARGIN);
		prompt.setVisible(false);
		add(prompt);

		add(rows);
		buildRows();
	}

	private static String actionName(KeyBindings.Action action) {
		switch (action) {
			case MOVE_UP: return StringsManager.getVar(R.string.WndKeys_Action_MoveUp);
			case MOVE_DOWN: return StringsManager.getVar(R.string.WndKeys_Action_MoveDown);
			case MOVE_LEFT: return StringsManager.getVar(R.string.WndKeys_Action_MoveLeft);
			case MOVE_RIGHT: return StringsManager.getVar(R.string.WndKeys_Action_MoveRight);
			case INVENTORY: return StringsManager.getVar(R.string.WndKeys_Action_Inventory);
			case SPELLS: return StringsManager.getVar(R.string.WndKeys_Action_Spells);
			case EXAMINE: return StringsManager.getVar(R.string.WndKeys_Action_Examine);
			case SEARCH: return StringsManager.getVar(R.string.WndKeys_Action_Search);
			case REST: return StringsManager.getVar(R.string.WndKeys_Action_Rest);
			case HERO: return StringsManager.getVar(R.string.WndKeys_Action_Hero);
			case HELP: return StringsManager.getVar(R.string.WndKeys_Action_Help);
			case TAB_TARGET: return StringsManager.getVar(R.string.WndKeys_Action_Target);
			case BIND_QUICKSLOT: return StringsManager.getVar(R.string.WndKeys_Action_Bind);
			case PAGE_UP: return StringsManager.getVar(R.string.WndKeys_Action_PageUp);
			case PAGE_DOWN: return StringsManager.getVar(R.string.WndKeys_Action_PageDown);
			default: return "";
		}
	}

	private void buildRows() {
		for (Gizmo g : rows.getMembersSnapshot()) {
			g.destroy();
			rows.remove(g);
		}

		float y = 0;

		for (KeyBindings.Action action : KeyBindings.Action.values()) {
			RedButton row = rebindingRow(action);
			row.setRect(0, y, wndWidth - MARGIN * 2, ROW_HEIGHT);
			rows.add(row);
			y += ROW_HEIGHT + 1;
		}

		rows.setSize(wndWidth - MARGIN * 2, y);

		float zoneTop = MARGIN + title.height() + MARGIN + (prompt.isVisible() ? 20 : 0);
		float resetH = ROW_HEIGHT + 2;
		float zoneH = Math.min(y, WndHelper.getAlmostFullscreenHeight() - zoneTop - resetH - MARGIN * 2);

		if (zone == null) {
			zone = new ScrollPane(rows);
			// the pane rect is window-local: layout() converts through the
			// window camera, the uiCamera would shift the rows out of the chrome
			zone.camera = camera;
			add(zone);
		}
		zone.setRect(MARGIN, zoneTop, wndWidth - MARGIN * 2, zoneH);

		if (resetBtn == null) {
			resetBtn = new RedButton(StringsManager.getVar(R.string.WndKeys_Reset)) {
				@Override
				protected void onClick() {
					for (KeyBindings.Action action : KeyBindings.Action.values()) {
						action.reset();
					}
					refresh();
				}
			};
			add(resetBtn);
		}
		resetBtn.setRect(MARGIN, zoneTop + zoneH + MARGIN, wndWidth - MARGIN * 2, resetH);

		resize(wndWidth, (int) (zoneTop + zoneH + MARGIN + resetH + MARGIN));
	}

	// PageUp/PageDown page the list itself
	@Override
	protected boolean onKeyPressed(int code) {
		if (zone != null && (code == KeyBindings.Action.PAGE_UP.code() || code == KeyBindings.Action.PAGE_DOWN.code())) {
			float dir = code == KeyBindings.Action.PAGE_UP.code() ? -1 : 1;
			float page = Math.max(1, zone.height());
			float max = Math.max(0, rows.height() - zone.height());
			float newY = GameMath.gate(0, rows.camera.scroll.y + dir * page, max);
			zone.scrollTo(rows.camera.scroll.x, newY);
			return true;
		}
		return super.onKeyPressed(code);
	}

	private RedButton rebindingRow(final KeyBindings.Action action) {
		return new RedButton(actionName(action) + ": " + KeyBindings.label(action.code())) {
			@Override
			protected void onClick() {
				startCapture(action);
			}
		};
	}

	private void startCapture(KeyBindings.Action action) {
		if (captureListener != null) {
			return;
		}
		pendingAction = action;
		prompt.text(actionName(action) + " - " + StringsManager.getVar(R.string.WndKeys_PressKey));
		prompt.setVisible(true);
		buildRows();

		captureListener = new Signal.Listener<Keys.Key>() {
			@Override
			public void onSignal(@NotNull Keys.Key key) {
				// the capture runs before every other key listener - consume
				// the key so neither the scene nor this window acts on it
				Keys.event.cancel();
				if (!key.pressed) {
					return;
				}
				if (key.code == KeyEvent.KEYCODE_BACK) {
					stopCapture();
					buildRows();
					return;
				}
				pendingAction.set(key.code);
				stopCapture();
				buildRows();
				// a fresh window re-renders the labels reliably (the in-place
				// rebuild leaves the previous row instances on screen)
				refresh();
			}
		};
		Keys.event.add(captureListener);
	}

	private void stopCapture() {
		if (captureListener != null) {
			Keys.event.remove(captureListener);
			captureListener = null;
			pendingAction = null;
		}
		prompt.setVisible(false);
	}

	private void refresh() {
		hide();
		GameScene.show(new WndKeys());
	}

	@Override
	public void destroy() {
		stopCapture();
		super.destroy();
	}
}
