
package com.watabou.pixeldungeon.items.weapon;

import com.nyrds.LuaInterface;
import com.nyrds.platform.EventCollector;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.items.EquipableItem;
import com.watabou.pixeldungeon.items.KindEnchantment;
import com.watabou.pixeldungeon.utils.Nlg;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Weapon enchantment kinds are data (scripts/enchants/&lt;Kind&gt;.lua,
 * 2026-11-27): one kind-parameterized framework, proc hook per script,
 * weights from desc chance (vanilla: Fire 10, Poison 10, Death 1, Paralysis
 * 2, Leech 1, Slow 2, Swing 3, Piercing 3, Instability 3, Horror 2, Luck 2).
 * Was Weapon.Enchantment before the item framework fold; the shared
 * machinery lives on KindEnchantment since 12-18 (Glyph twin).
 */
@LuaInterface
public class Enchantment extends KindEnchantment {

	private static final String SCRIPT_DIR = "scripts/enchants";

	// kind constants for the java-side kind checks (Char/Mob Death
	// resist/immunity, MissileWeapon boomerang reroll)
	public static final String KIND_DEATH    = "Death";
	public static final String KIND_PIERCING = "Piercing";
	public static final String KIND_SWING    = "Swing";

	public Enchantment(@NotNull String kind) {
		super(SCRIPT_DIR, kind);
	}

	public static boolean hasKind(String kind) {
		return hasKind(SCRIPT_DIR, kind);
	}

	@Nullable
	public static Enchantment byKind(String kind) {
		if (!hasKind(kind)) {
			return null;
		}
		return new Enchantment(kind);
	}

	@Nullable
	@LuaInterface
	public static Enchantment random() {
		String kind = randomKind(SCRIPT_DIR);
		if (kind == null) {
			// empty pool (mods only) - unified with the Glyph null semantics
			return null;
		}
		return new Enchantment(kind);
	}

	public boolean proc(EquipableItem weapon, Char attacker, Char defender, int damage) {
		return kindScript().runOptional("proc", false, weapon, attacker, defender, damage);
	}

	/**
	 * The compound name: {@code <Kind>_Name} agrees with the weapon's gender
	 * (the Slavic adjective: Искрящий / Искрящая) - the closest variant of the
	 * live locale: {@code _n/_f}, the base, then the legacy {@code _0/_1/_2}
	 * array a mod kind may still ship. Resolved on every call, never cached:
	 * the ctor must not read strings (the kind lands after it).
	 */
	public String name(String weaponName, int gender) {
		try {
			String name = Nlg.msg(getEntityKind() + "_Name", gender, weaponName);
			return name.isEmpty() ? weaponName : name;
		} catch (Exception e) {
			EventCollector.logException(e);
		}
		return weaponName;
	}
}
