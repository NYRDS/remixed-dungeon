
package com.watabou.pixeldungeon.scenes;

import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.util.StringsManager;
import com.watabou.pixeldungeon.windows.WndStory;

public class IntroScene extends PixelScene {

	@Override
	public void create() {
		super.create();

        add( new WndStory(StringsManager.getVar(R.string.IntroScene_Txt)) {
			// any tap moves on: the scene holds nothing else, and a player who
			// never presses back sat here for good (bd 2iru)
			@Override
			protected void onStoryTap() {
				hide();
			}

			private boolean leaving;

			// a second tap before the scene switch must not request a second descent
			@Override
			public void hide() {
				super.hide();
				if (!leaving) {
					leaving = true;
					InterlevelScene.Do(InterlevelScene.Mode.DESCEND);
				}
			}
		} );
		
		fadeIn();
	}
}
