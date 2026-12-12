
package com.watabou.pixeldungeon.windows;

import com.nyrds.LuaInterface;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.GuiProperties;
import com.nyrds.pixeldungeon.ml.R;
import com.watabou.noosa.Text;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.ui.Window;

/**
 * F1 cheat sheet of the desktop keyboard bindings. Static content: the
 * bindings live in GameScene.onKeyPressed / Toolbar / the window key hooks.
 */
@LuaInterface
public class WndKeys extends Window {

	private static final int WIDTH = 160;

	protected final Text info;

	public WndKeys() {
		super();

		String bodyText = StringsManager.getVar(R.string.WndKeys_Help);

		info = PixelScene.createMultiline(bodyText, GuiProperties.regularFontSize());
		info.maxWidth(WIDTH - MARGIN * 2);
		info.setX(MARGIN);
		info.setY(MARGIN);

		add(info);

		resize(
				(int) info.width() + MARGIN * 2,
				(int) info.height() + MARGIN * 2);
	}

	public void setText(String text) {
		info.text(text);
		resize(
				(int) info.width() + MARGIN * 2,
				(int) info.height() + MARGIN * 2);
	}
}
