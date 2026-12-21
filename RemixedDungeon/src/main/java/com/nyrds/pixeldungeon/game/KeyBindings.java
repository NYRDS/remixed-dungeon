
package com.nyrds.pixeldungeon.game;

import android.view.KeyEvent;
import com.nyrds.platform.storage.Preferences;

/**
 * User-rebindable keyboard map. Fixed keys (digit quickslots, dialog digits,
 * Esc/Back, Menu) are not part of this - only the action keys and the four
 * movement directions. Movement keys are ADDITIVE: the hardcoded
 * arrows/DPAD/numpad stay and the bound keys walk the same cursor, so WASD
 * and arrows coexist and W+D moves diagonally across frames.
 */
public class KeyBindings {

	public enum Action {
		MOVE_UP(KeyEvent.KEYCODE_W, "key_move_up"),
		MOVE_DOWN(KeyEvent.KEYCODE_S, "key_move_down"),
		MOVE_LEFT(KeyEvent.KEYCODE_A, "key_move_left"),
		MOVE_RIGHT(KeyEvent.KEYCODE_D, "key_move_right"),
		INVENTORY(KeyEvent.KEYCODE_I, "key_inventory"),
		SPELLS(KeyEvent.KEYCODE_P, "key_spells"),
		EXAMINE(KeyEvent.KEYCODE_E, "key_examine"),
		// search moved here from S when WASD landed (Z, the classic roguelike key)
		SEARCH(KeyEvent.KEYCODE_Z, "key_search"),
		REST(KeyEvent.KEYCODE_SPACE, "key_rest"),
		HERO(KeyEvent.KEYCODE_C, "key_hero"),
		HELP(KeyEvent.KEYCODE_F1, "key_help"),
		TAB_TARGET(KeyEvent.KEYCODE_TAB, "key_tab_target"),
		BIND_QUICKSLOT(KeyEvent.KEYCODE_B, "key_bind_quickslot"),
		PAGE_UP(KeyEvent.KEYCODE_PAGE_UP, "key_page_up"),
		PAGE_DOWN(KeyEvent.KEYCODE_PAGE_DOWN, "key_page_down");

		public final int defaultCode;
		public final String prefKey;

		Action(int defaultCode, String prefKey) {
			this.defaultCode = defaultCode;
			this.prefKey = prefKey;
		}

		public int code() {
			return Preferences.INSTANCE.getInt(prefKey, defaultCode);
		}

		public void set(int code) {
			Preferences.INSTANCE.put(prefKey, code);
		}

		public void reset() {
			set(defaultCode);
		}
	}

	/** true if the code is bound to one of the four movement directions */
	public static int[] movementDelta(int code) {
		if (code == Action.MOVE_UP.code()) {
			return new int[]{0, -1};
		}
		if (code == Action.MOVE_DOWN.code()) {
			return new int[]{0, 1};
		}
		if (code == Action.MOVE_LEFT.code()) {
			return new int[]{-1, 0};
		}
		if (code == Action.MOVE_RIGHT.code()) {
			return new int[]{1, 0};
		}
		return null;
	}

	/** any key that drives a cursor: rebindable WASD plus the fixed arrows/DPAD/numpad block */
	public static int[] anyMovementDelta(int code) {
		int[] bound = movementDelta(code);
		if (bound != null) {
			return bound;
		}
		switch (code) {
			case KeyEvent.KEYCODE_DPAD_UP:
			case KeyEvent.KEYCODE_NUMPAD_8:
				return new int[]{0, -1};
			case KeyEvent.KEYCODE_DPAD_DOWN:
			case KeyEvent.KEYCODE_NUMPAD_2:
				return new int[]{0, 1};
			case KeyEvent.KEYCODE_DPAD_LEFT:
			case KeyEvent.KEYCODE_NUMPAD_4:
				return new int[]{-1, 0};
			case KeyEvent.KEYCODE_DPAD_RIGHT:
			case KeyEvent.KEYCODE_NUMPAD_6:
				return new int[]{1, 0};
			case KeyEvent.KEYCODE_DPAD_DOWN_LEFT:
			case KeyEvent.KEYCODE_NUMPAD_1:
				return new int[]{-1, 1};
			case KeyEvent.KEYCODE_DPAD_DOWN_RIGHT:
			case KeyEvent.KEYCODE_NUMPAD_3:
				return new int[]{1, 1};
			case KeyEvent.KEYCODE_DPAD_UP_LEFT:
			case KeyEvent.KEYCODE_NUMPAD_7:
				return new int[]{-1, -1};
			case KeyEvent.KEYCODE_DPAD_UP_RIGHT:
			case KeyEvent.KEYCODE_NUMPAD_9:
				return new int[]{1, -1};
			default:
				return null;
		}
	}

	/** short badge label for a keycode (toolbar hints, rebind rows) */
	public static String label(int code) {
		if (code >= KeyEvent.KEYCODE_A && code <= KeyEvent.KEYCODE_Z) {
			return String.valueOf((char) ('A' + code - KeyEvent.KEYCODE_A));
		}
		if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) {
			return String.valueOf(code - KeyEvent.KEYCODE_0);
		}
		switch (code) {
			case KeyEvent.KEYCODE_SPACE:
				return "SP";
			case KeyEvent.KEYCODE_ENTER:
				return "EN";
			case KeyEvent.KEYCODE_TAB:
				return "TB";
			case KeyEvent.KEYCODE_F1:
				return "F1";
			case KeyEvent.KEYCODE_PAGE_UP:
				return "PU";
			case KeyEvent.KEYCODE_PAGE_DOWN:
				return "PD";
			case KeyEvent.KEYCODE_NUMPAD_1:
				return "N1";
			case KeyEvent.KEYCODE_NUMPAD_2:
				return "N2";
			case KeyEvent.KEYCODE_NUMPAD_3:
				return "N3";
			case KeyEvent.KEYCODE_NUMPAD_4:
				return "N4";
			case KeyEvent.KEYCODE_NUMPAD_5:
				return "N5";
			case KeyEvent.KEYCODE_NUMPAD_6:
				return "N6";
			case KeyEvent.KEYCODE_NUMPAD_7:
				return "N7";
			case KeyEvent.KEYCODE_NUMPAD_8:
				return "N8";
			case KeyEvent.KEYCODE_NUMPAD_9:
				return "N9";
			default:
				return "?";
		}
	}
}
