package com.watabou.pixeldungeon.windows;

import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.windows.VBox;
import com.nyrds.platform.game.Game;
import com.nyrds.platform.input.Touchscreen;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.GuiProperties;
import com.watabou.noosa.Text;
import com.watabou.noosa.TouchArea;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.ui.Window;

/**
 * Shared multiline/sitelink layout used by the mod windows (WndModInfo /
 * WndModInstall): every info row is a wrapped Text added to a VBox, the
 * author-site link is a highlighted Text with a click-to-open TouchArea.
 * The TouchArea goes on the window itself - a VBox child would be
 * repositioned by the layout pass.
 */
final class ModWindowLayout {

	private ModWindowLayout() {
	}

	static Text multiline(VBox layout, int width, String text, boolean titleSize) {
		Text line = titleSize
				? PixelScene.createMultiline(GuiProperties.titleFontSize())
				: PixelScene.createMultiline();
		line.maxWidth(width);
		line.text(text);
		layout.add(line);
		return line;
	}

	static void siteLink(Window wnd, VBox layout, int width, String siteUrl, boolean titleSize) {
		multiline(layout, width, StringsManager.getVar(R.string.Mods_AuthorSite) + "\n", titleSize);

		Text site = PixelScene.createMultiline();
		site.maxWidth(width);
		site.text(siteUrl + "\n\n");
		site.hardlight(Window.TITLE_COLOR);
		layout.add(site);

		TouchArea siteTouch = new TouchArea(site) {
			@Override
			protected void onClick(Touchscreen.Touch touch) {
				Game.openUrl(StringsManager.getVar(R.string.Mods_AuthorSite), siteUrl);
			}
		};
		wnd.add(siteTouch);
	}
}
