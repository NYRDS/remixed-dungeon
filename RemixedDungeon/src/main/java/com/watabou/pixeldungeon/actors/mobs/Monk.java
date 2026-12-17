
package com.watabou.pixeldungeon.actors.mobs;

import com.nyrds.pixeldungeon.items.Treasury;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKind;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.util.StringsManager;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.buffs.Amok;
import com.watabou.pixeldungeon.actors.buffs.Terror;
import com.watabou.pixeldungeon.actors.hero.Belongings;
import com.watabou.pixeldungeon.actors.mobs.npcs.Imp;
import com.watabou.pixeldungeon.items.EquipableItem;
import com.watabou.pixeldungeon.items.weapon.melee.Knuckles;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.utils.Random;
import lombok.val;
import org.jetbrains.annotations.NotNull;

public class Monk extends Mob {

	public Monk() {
		spriteClass = "spritesDesc/Monk.json";
		
		hp(ht(70));
		baseDefenseSkill = 30;
		baseAttackSkill  = 30;
		dmgMin = 12;
		dmgMax = 16;
		dr = 2;
		STR(13);

		expForKill = 11;
		maxLvl = 21;
		
		loot(Treasury.Category.FOOD, 0.153f);

		addImmunity( Amok.class );
		addImmunity( Terror.class );
	}

	
	@Override
	protected float _attackDelay() {
		return 0.5f;
	}

	@Override
	public boolean actMeleeAttack(Char enemy) {
		if (Random.Float() < 0.5f) {
			getSprite().playExtra("kick", () -> {
                if (isAlive()) {
                    onAttackComplete();
                }
            });
			getSprite().turnTo(getPos(), enemy.getPos());
			spend(attackDelay());
			return false;
		} else {
			return super.actMeleeAttack(enemy);
		}
	}

	protected void dieInternal(@NotNull NamedEntityKind cause) {
		Imp.Quest.process( this );

		super.dieInternal(cause);
	}

	@Override
	public int attackProc(@NotNull Char enemy, int damage ) {

		Belongings.Slot [] slots = {Belongings.Slot.WEAPON, Belongings.Slot.LEFT_HAND};
		for (val slot : slots) {
			if (Random.Int(6) == 0) {
				EquipableItem weapon = enemy.getItemFromSlot(slot);

				if (!(weapon instanceof Knuckles) && !weapon.isCursed() && enemy.getBelongings().drop(weapon)) {
					GLog.w(StringsManager.getVar(R.string.Monk_Disarm), getName(), weapon.name());
					break;
				}
			}
		}

		return damage;
	}

	@Override
	public boolean isHumanoid() {
		return true;
	}
}
