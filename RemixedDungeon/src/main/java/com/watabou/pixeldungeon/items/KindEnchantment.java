package com.watabou.pixeldungeon.items;

import com.nyrds.pixeldungeon.mechanics.LuaScript;
import com.nyrds.platform.EventCollector;
import com.nyrds.util.ModdingMode;
import com.watabou.pixeldungeon.actors.buffs.Buff;
import com.watabou.pixeldungeon.sprites.Glowing;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.utils.Bundlable;
import com.watabou.utils.Random;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.luaj.vm2.LuaValue;

/**
 * Shared framework for weapon enchantments (scripts/enchants) and armor
 * glyphs (scripts/glyphs), 2026-12-18: one kind-parameterized buff machinery,
 * per-script proc hooks, random-pool weights from desc chance. The two
 * subclasses keep their class names - saves restore them through the
 * "glyph" entity resolver, which constructs by kind (Dungeon static init).
 * The random-pool drift is unified here: an empty pool (mods only) yields
 * null from randomKind instead of Enchantment's old index-0 crash.
 */
public abstract class KindEnchantment extends Buff implements Bundlable {

	// kind sets + pools live per script dir (one registry slot each for
	// scripts/enchants and scripts/glyphs)
	private static final Map<String, Set<String>> allKindsByDir  = new HashMap<>();
	private static final Map<String, Map<String, Float>> poolsByDir = new HashMap<>();

	private final String scriptDir;
	private final String kind;
	private final transient LuaScript kindScript;
	private final Glowing glow;

	protected KindEnchantment(@NotNull String scriptDir, @NotNull String kind) {
		this.scriptDir = scriptDir;
		this.kind = kind;
		kindScript = new LuaScript(scriptDir + "/" + kind, "scripts/lib/emptykind", this);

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

	// glyph first in the bundle resolver priority - enchantment kinds are
	// nested in item bundles and must never lose a name collision with an
	// item/mob kind
	@Override
	public String getEntitySystem() {
		return "glyph";
	}

	protected static synchronized void loadKinds(String scriptDir) {
		if (allKindsByDir.containsKey(scriptDir)) {
			return;
		}
		Set<String> allKinds = new LinkedHashSet<>();
		Map<String, Float> pool = new LinkedHashMap<>();
		allKindsByDir.put(scriptDir, allKinds);
		poolsByDir.put(scriptDir, pool);

		for (String file : ModdingMode.listResources(scriptDir, (dir, name) -> name.endsWith(".lua"))) {
			String kind = file.replace(".lua", Utils.EMPTY_STRING);
			allKinds.add(kind);
			float chance = (float) readChance(scriptDir + "/" + kind);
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

	protected static boolean hasKind(String scriptDir, String kind) {
		loadKinds(scriptDir);
		return allKindsByDir.get(scriptDir).contains(kind);
	}

	@Nullable
	protected static String randomKind(String scriptDir) {
		loadKinds(scriptDir);
		Map<String, Float> pool = poolsByDir.get(scriptDir);
		float[] chances = new float[pool.size()];
		int i = 0;
		for (float v : pool.values()) {
			chances[i++] = v;
		}
		int idx = Random.chances(chances);
		if (idx < 0) {
			// empty pool (mods only) - callers keep the java no-kind semantics
			return null;
		}
		return new ArrayList<>(pool.keySet()).get(idx);
	}

	protected LuaScript kindScript() {
		return kindScript;
	}

	public Glowing glowing() {
		return glow != null ? glow : Glowing.WHITE;
	}
}
