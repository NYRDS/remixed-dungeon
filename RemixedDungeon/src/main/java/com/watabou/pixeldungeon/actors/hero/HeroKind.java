package com.watabou.pixeldungeon.actors.hero;

import com.nyrds.pixeldungeon.items.common.ItemFactory;
import com.nyrds.pixeldungeon.mechanics.LuaScript;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKind;
import com.nyrds.pixeldungeon.mechanics.spells.Spell;
import com.watabou.noosa.Image;
import com.watabou.pixeldungeon.Assets;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.buffs.CharModifier;
import com.watabou.pixeldungeon.items.EquipableItem;
import com.watabou.pixeldungeon.sprites.CharSprite;
import com.watabou.pixeldungeon.ui.BuffIndicator;
import com.nyrds.util.ModdingMode;
import lombok.SneakyThrows;

import java.util.HashSet;
import java.util.Set;

/**
 * Shared instance machinery of the two hero-kind registries (HeroClass /
 * HeroSubClass, the "shared heroesDesc-loading base" of the bd rliz fold
 * list): the kind/armorKind identity, the immunities/resistances sets, the
 * lazy scripts/heroes/&lt;kind&gt;.lua script and the CharModifier hooks that
 * delegate to it. The registry blocks (vanilla order, byName/values/valueOf,
 * fromDesc, bundle I/O) stay on the concrete classes - they differ in keys
 * and in which heroesDesc entries they claim.
 */
public abstract class HeroKind implements CharModifier {

	protected final String kind;
	protected final String armorKind;

	protected final Set<String> immunities = new HashSet<>();
	protected final Set<String> resistances = new HashSet<>();

	private LuaScript script;
	private boolean scriptTried;

	protected HeroKind(String kind, String armorKind) {
		this.kind = kind;
		this.armorKind = armorKind;
	}

	@SneakyThrows
	public EquipableItem classArmor() {
		return (EquipableItem) ItemFactory.itemByName(armorKind);
	}

	private LuaScript script() {
		if (!scriptTried) {
			scriptTried = true;
			if (ModdingMode.isResourceExists("scripts/heroes/" + kind + ".lua")) {
				script = new LuaScript("scripts/heroes/" + kind, this);
			}
		}
		return script;
	}

	@Override
	public int drBonus(Char chr) {
		if (script() == null) {
			return 0;
		}
		return script().runOptional("drBonus", 0, chr);
	}

	@Override
	public int stealthBonus(Char chr) {
		if (script() == null) {
			return 0;
		}
		return script().runOptional("stealthBonus", 0, chr);
	}

	@Override
	public float speedMultiplier(Char chr) {
		if (script() == null) {
			return 1;
		}
		return script().runOptional("speedMultiplier", 1.f, chr);
	}

	@Override
	public int defenceProc(Char defender, Char enemy, int damage) {
		if (script() == null) {
			return damage;
		}
		return script().runOptional("defenceProc", damage, defender, enemy, damage);
	}

	@Override
	public int attackProc(Char attacker, Char defender, int damage) {
		if (script() == null) {
			return damage;
		}
		return script().runOptional("attackProc", damage, attacker, defender, damage);
	}

	@Override
	public int charGotDamage(int damage, NamedEntityKind src, Char target) {
		if (script() == null) {
			return damage;
		}
		return script().runOptional("damage", damage, damage, src, target);
	}

	@Override
	public void afterDamage(int damage, NamedEntityKind src, Char target) {
		if (script() != null) {
			script().runOptionalNoRet("afterDamage", damage, src, target);
		}
	}

	@Override
	public int regenerationBonus(Char chr) {
		if (script() == null) {
			return 0;
		}
		return script().runOptional("regenerationBonus", 0, chr);
	}

	@Override
	public int manaRegenerationBonus(Char chr) {
		if (script() == null) {
			return 0;
		}
		return script().runOptional("manaRegenerationBonus", 0, chr);
	}

	@Override
	public void charAct(Char chr) {
		if (script() != null) {
			script().runOptionalNoRet("charAct", chr);
		}
	}

	@Override
	public void spellCasted(Char caster, Spell spell) {
		if (script() != null) {
			script().runOptionalNoRet("spellCasted", caster, spell);
		}
	}

	@Override
	public int dewBonus(Char chr) {
		if (script() == null) {
			return 0;
		}
		return script().runOptional("dewBonus", 0, chr);
	}

	@Override
	public int defenceSkillBonus(Char chr) {
		if (script() == null) {
			return 0;
		}
		return script().runOptional("defenceSkillBonus", 0, chr);
	}

	@Override
	public int attackSkillBonus(Char chr) {
		if (script() == null) {
			return 0;
		}
		return script().runOptional("attackSkillBonus", 0, chr);
	}

	@Override
	public float hasteLevel(Char chr) {
		if (script() == null) {
			return 0;
		}
		return script().runOptional("hasteLevel", 0.f, chr);
	}

	@Override
	public Set<String> resistances(Char chr) {
		return resistances;
	}

	@Override
	public Set<String> immunities(Char chr) {
		return immunities;
	}

	@Override
	public CharSprite.State charSpriteStatus() {
		return CharSprite.State.NONE;
	}

	@Override
	public int icon() {
		return BuffIndicator.NONE;
	}

	@Override
	public String textureSmall() {
		return Assets.BUFFS_SMALL;
	}

	@Override
	public String textureLarge() {
		return Assets.BUFFS_LARGE;
	}

	@Override
	public Image smallIcon() {
		return null;
	}

	@Override
	public String name() {
		return kind;
	}

	@Override
	public String toString() {
		return name();
	}
}
