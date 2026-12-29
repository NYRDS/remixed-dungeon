
package com.watabou.pixeldungeon.actors.buffs;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.util.Util;
import com.watabou.pixeldungeon.utils.Utils;

@LuaInterface
public class FlavourBuff extends Buff {

	@Override
	public String desc() {
		String ret = super.desc();
		float cooldown = cooldown();
		if (cooldown <= Util.BIG_FLOAT / 2) {
			ret += "\n";
			// the float is rendered by the caller: the slot takes formatted text
			ret += Utils.format(R.string.BuffParam_Cooldown, Utils.format("%.2f", cooldown));
		}
		return ret;
	}
	@Override
	public void act() {
		detach();
	}
}
