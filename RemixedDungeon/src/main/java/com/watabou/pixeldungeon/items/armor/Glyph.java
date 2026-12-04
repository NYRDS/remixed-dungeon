
package com.watabou.pixeldungeon.items.armor;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.mechanics.LuaScript;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKind;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.ModdingMode;
import com.watabou.pixeldungeon.Badges;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.ResultDescriptions;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.buffs.Buff;
import com.watabou.pixeldungeon.actors.hero.Doom;
import com.watabou.pixeldungeon.items.EquipableItem;
import com.watabou.pixeldungeon.sprites.Glowing;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.utils.Bundlable;
import com.watabou.utils.Random;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.luaj.vm2.LuaValue;

/**
 * Armor glyph kinds are data (scripts/glyphs/&lt;Kind&gt;.lua, 2026-11-27):
 * one kind-parameterized framework, hooks per script, weights from desc
 * chance. Was Armor.Glyph - top level since the armor fold into
 * EquipableItem (slice c), same pattern as the weapon Enchantment.
 */
@LuaInterface
public class Glyph extends Buff implements Bundlable, NamedEntityKind, Doom {

	// inscribeable kinds (every script module in scripts/glyphs) and the
	// random-pool weights (desc chance, 0/absent = inscribe-by-kind only)
	private static final Set<String> allKinds = new LinkedHashSet<>();
	private static final Map<String, Float> pool = new LinkedHashMap<>();
	private static boolean kindsLoaded;

	private final String kind;
	private final transient LuaScript kindScript;
	private final Glowing glow;

	public Glyph(@NotNull String kind) {
		this.kind = kind;
		kindScript = new LuaScript("scripts/glyphs/" + kind, "scripts/lib/emptykind", this);

		Glowing parsed = null;
		if (kindScript.hasMethod("desc")) {
			LuaValue desc = kindScript.run("desc").checktable();
			LuaValue glowDesc = desc.rawget("glowing");
			if (!glowDesc.isnil()) {
				parsed = new Glowing(glowDesc.rawget("color").optint(0xFFFFFF),
						(float) glowDesc.rawget("period").optdouble(1f));
			}
		}
		glow = parsed;
	}

	@Override
	public String getEntityKind() {
		return kind;
	}

	@Override
	public String getEntitySystem() {
		return "glyph";
	}

	private static synchronized void loadKinds() {
		if (kindsLoaded) {
			return;
		}
		kindsLoaded = true;
		for (String file : ModdingMode.listResources("scripts/glyphs", (dir, name) -> name.endsWith(".lua"))) {
			String kind = file.replace(".lua", Utils.EMPTY_STRING);
			allKinds.add(kind);
			float chance = (float) readChance("scripts/glyphs/" + kind);
			if (chance > 0) {
				pool.put(kind, chance);
			}
		}
	}

	private static double readChance(String path) {
		LuaScript script = new LuaScript(path, null);
		if (!script.hasMethod("desc")) {
			return 0;
		}
		LuaValue desc = script.run("desc").checktable();
		return desc.rawget("chance").optdouble(0);
	}

	public static boolean hasKind(String kind) {
		loadKinds();
		return allKinds.contains(kind);
	}

	@Nullable
	public static Glyph byKind(String kind) {
		if (!hasKind(kind)) {
			return null;
		}
		return new Glyph(kind);
	}

	public static Glyph random() {
		loadKinds();
		float[] chances = new float[pool.size()];
		int i = 0;
		for (float v : pool.values()) {
			chances[i++] = v;
		}
		int idx = Random.chances(chances);
		if (idx < 0) {
			return null;
		}
		return new Glyph(new ArrayList<>(pool.keySet()).get(idx));
	}

	public int defenceProc(EquipableItem armor, Char attacker, Char defender, int damage) {
		return kindScript.runOptional("defenceProc", damage, armor, attacker, defender, damage);
	}

	public String name() {
		return name(StringsManager.getVar(R.string.Armor_Glyph));
	}

	public String name(String armorName) {
		return kindScript.runOptional("name",
				Utils.format(StringsManager.maybeId(kind + "_Txt"), armorName), armorName);
	}

	public Glowing glowing() {
		return glow != null ? glow : Glowing.WHITE;
	}

	@Override
	public void onHeroDeath() {
		Badges.validateDeathFromGlyph();
		Dungeon.fail(Utils.format(ResultDescriptions.getDescription(ResultDescriptions.Reason.GLYPH),name(), Dungeon.depth));
		GLog.n(StringsManager.getVars(R.array.Char_Kill)[Utils.MASCULINE], name());
	}
}
