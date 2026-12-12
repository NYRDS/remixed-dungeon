
package com.watabou.pixeldungeon.ui;

import com.nyrds.pixeldungeon.windows.WndHelper;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.GuiProperties;
import com.watabou.noosa.BitmapText;
import com.watabou.pixeldungeon.Chrome;
import com.watabou.pixeldungeon.scenes.PixelScene;

public class RedButton extends TextButton {

	public RedButton( int labelStringId ) {
        this(StringsManager.getVar(labelStringId));
	}

	public RedButton( String label ) {
		super(label);
	}
	
	@Override
	protected void createChildren() {
		super.createChildren();

		bg = Chrome.get( Chrome.Type.BUTTON );
		add( bg );

		// multiline so long-locale labels wrap inside the button instead of
		// spilling across the window (audit finding: ar "give to pet" ran
		// 190px across a 51px cell); TextButton.layout clamps maxWidth.
		// A finite default keeps reqWidth()/autoSize() measurable before the
		// first layout (a multiline without maxWidth measures to zero)
		text = PixelScene.createMultiline(GuiProperties.titleFontSize());
		text.maxWidth(WndHelper.getFullscreenWidth());
		add( text );
	}

	/** numbered-key hint badge, styled like the quickslot hotkey labels */
	@Override
	protected BitmapText createKeyHint() {
		BitmapText keyHint = new BitmapText(PixelScene.getFont1x());
		keyHint.setScaleXY(0.6f, 0.6f);
		keyHint.setVisible(false);
		return keyHint;
	}

	public void regenText() {
		String txt = text.text();
		text.destroy();

		text = PixelScene.createMultiline(GuiProperties.titleFontSize());
		text.maxWidth(WndHelper.getFullscreenWidth());
		text.text(txt);
		add( text );
		layout();
	}
}
