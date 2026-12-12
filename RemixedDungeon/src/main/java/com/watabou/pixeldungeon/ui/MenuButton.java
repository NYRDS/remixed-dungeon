package com.watabou.pixeldungeon.ui;

import com.nyrds.pixeldungeon.windows.ScriptedWindow;
import com.nyrds.platform.audio.Sample;
import com.watabou.noosa.Image;
import com.watabou.pixeldungeon.Assets;
import com.watabou.pixeldungeon.scenes.GameScene;
import lombok.SneakyThrows;

/**
 * Created by mike on 30.05.2016.
 */
class MenuButton extends ImageButton {

	private final Class<? extends Window> wndClass;
	private final String scriptedId;
	private boolean enabled = true;

	public MenuButton(Image image, Class<? extends Window> _wndClass) {
		super(image);

		wndClass = _wndClass;
		scriptedId = null;

		width += 4;
		height += 4;
	}

	// the scripted-window launcher (windows r2 s6: WndInGameMenu is lua)
	public MenuButton(Image image, String _scriptedId) {
		super(image);

		wndClass = null;
		scriptedId = _scriptedId;

		width += 4;
		height += 4;
	}

	@Override
    public void layout() {
		super.layout();

		image.setX(x + 2);
		image.setY(y + 2);
	}

	@Override
	protected void lookDown() {
		if (enabled) {
			image.brightness(1.5f);
		}
	}

	@Override
	protected void lookUp() {
		if (enabled) {
			image.resetColor();
		}
	}

	@Override
	protected void onTouchDown() {
		if (enabled) {
			Sample.INSTANCE.play(Assets.SND_CLICK);
		}
	}

	public void enable(boolean val) {
		enabled = val;
		if(!enabled) {
			image.brightness(0.5f);
		}
	}

	@Override
	protected void onTouchUp() {
		if (enabled) {
			image.resetColor();
		}
	}

	@Override
	@SneakyThrows
	protected void onClick() {
		if (enabled) {
			if (scriptedId != null) {
				ScriptedWindow.show(scriptedId);
			} else {
				GameScene.show(wndClass.newInstance());
			}
		}
	}
}
