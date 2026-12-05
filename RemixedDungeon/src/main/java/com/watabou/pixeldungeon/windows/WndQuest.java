
package com.watabou.pixeldungeon.windows;

import com.nyrds.LuaInterface;
import com.nyrds.platform.util.StringsManager;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.utils.RandomVisual;

@LuaInterface
public class WndQuest extends WndTitledMessage {
	
	public WndQuest(Char questgiver, String text ) {
		super( questgiver.newSprite(), Utils.capitalize( questgiver.getName() ), text );
	}

	public WndQuest( Char questgiver, int ... phrases ) {
        this(questgiver, StringsManager.getVar(phrases[RandomVisual.Int(0, phrases.length)]));
	}
}
