
package com.watabou.pixeldungeon.items.weapon;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.util.StringsManager;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.items.EquipableItem;
import com.watabou.pixeldungeon.items.KindEnchantment;
import com.watabou.pixeldungeon.utils.Utils;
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

	// lazy: <Kind>_Name 3 gender forms (the ctor must not read strings -
	// a field initializer would run before the kind lands)
	private String[] txtName;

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

	public String name(String weaponName, int gender) {
		if (txtName == null) {
			// lazy: <Kind>_Name 3 gender forms (the ctor must not read strings -
			// a field initializer would run before the kind lands)
			txtName = Utils.getClassParams(getEntityKind(), "Name", new String[]{Utils.EMPTY_STRING, Utils.EMPTY_STRING, Utils.EMPTY_STRING}, true);
		}
		try {
			return Utils.format(txtName[gender], weaponName);
		} catch (Exception e) {
			EventCollector.logException(e);
		}
		return weaponName;
	}
}
