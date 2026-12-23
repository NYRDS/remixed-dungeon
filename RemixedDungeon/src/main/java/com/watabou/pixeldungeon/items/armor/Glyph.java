
package com.watabou.pixeldungeon.items.armor;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.util.StringsManager;
import com.watabou.pixeldungeon.Badges;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.ResultDescriptions;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.hero.Doom;
import com.watabou.pixeldungeon.items.EquipableItem;
import com.watabou.pixeldungeon.items.KindEnchantment;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Nlg;
import com.watabou.pixeldungeon.utils.Utils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Armor glyph kinds are data (scripts/glyphs/&lt;Kind&gt;.lua, 2026-11-27):
 * one kind-parameterized framework, hooks per script, weights from desc
 * chance. Was Armor.Glyph - top level since the armor fold into
 * EquipableItem (slice c), same pattern as the weapon Enchantment; shared
 * machinery lives on KindEnchantment since 12-18.
 */
@LuaInterface
public class Glyph extends KindEnchantment implements Doom, Nlg.Formed {

	private static final String SCRIPT_DIR = "scripts/glyphs";

	public Glyph(@NotNull String kind) {
		super(SCRIPT_DIR, kind);
	}

	public static boolean hasKind(String kind) {
		return hasKind(SCRIPT_DIR, kind);
	}

	@Nullable
	public static Glyph byKind(String kind) {
		if (!hasKind(kind)) {
			return null;
		}
		return new Glyph(kind);
	}

	public static Glyph random() {
		String kind = randomKind(SCRIPT_DIR);
		if (kind == null) {
			return null;
		}
		return new Glyph(kind);
	}

	public int defenceProc(EquipableItem armor, Char attacker, Char defender, int damage) {
		return kindScript().runOptional("defenceProc", damage, armor, attacker, defender, damage);
	}

	public String name() {
		return name(StringsManager.getVar(R.string.Armor_Glyph));
	}

	public String name(String armorName) {
		return kindScript().runOptional("name",
				Utils.format(StringsManager.maybeId(getEntityKind() + "_Txt"), armorName), armorName);
	}

	/** The glyph name in a grammatical role, see {@link Nlg.Formed}: the
	 * compound name is the nominative, stored {@code <Kind>_Name_<Role>}
	 * forms win, otherwise the regular rules of the language apply. */
	@Override
	public String nameForm(String role) {
		return Nlg.entityForm(getEntityKind(), name(), role, features());
	}

	/** The glyph has a name, not a Char gender: the kind may still carry a
	 * {@code <Kind>_Gender}, the neuter verb is the fallback over a compound
	 * name. */
	@NotNull
	@Override
	public Nlg.Features features() {
		return new Nlg.Features(
				Utils.genderFromString(StringsManager.getVar(getEntityKind() + "_Gender")), false, false);
	}

	@Override
	public void onHeroDeath() {
		Badges.validateDeathFromGlyph();
		Dungeon.fail(Utils.format(ResultDescriptions.getDescription(ResultDescriptions.Reason.GLYPH),name(), Dungeon.depth));
		// the glyph has a name, not a Char gender: the kind may still carry a
		// <Kind>_Gender, the neuter verb is the fallback over a compound name
		int gender = Utils.genderFromString(StringsManager.getVar(getEntityKind() + "_Gender"));
		GLog.n(Nlg.msg("Char_Kill", gender, name()));
	}
}
