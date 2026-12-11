package com.watabou.pixeldungeon.ui;

import com.nyrds.pixeldungeon.windows.ScriptedWindow;

public class PrefsButton extends ImageButton {
	

	public PrefsButton() {
		super(Icons.get(Icons.PREFS));
	}
	
	@Override
	protected void onClick() {
		ScriptedWindow.show("wndSettings");
	}
}
