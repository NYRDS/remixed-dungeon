package com.nyrds.pixeldungeon.mechanics.spells;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.mechanics.LuaScript;
import com.watabou.pixeldungeon.Challenges;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.utils.Random;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import lombok.SneakyThrows;
import org.jetbrains.annotations.NotNull;
import org.luaj.vm2.LuaTable;


public class SpellFactory {

	// spell categories live in scripts/spells/CustomSpellsList.lua; every spell
	// is a script one - the former java class registry is gone (folded into Spell)
	static private final LuaScript script = new LuaScript("scripts/spells/SpellsByAffinity", null);

	static private final Set<String> forbiddenSpells = new HashSet<>();

	// loadSpells requires every spell module once, before any registry read
	// (same lazy ordering the old java class registry had)
	static private boolean spellsLoaded = false;

	private static void ensureSpellsLoaded() {
		if (!spellsLoaded) {
			spellsLoaded = true;
			script.run("loadSpells", null);
		}
	}

	public static boolean hasSpellForName (String name) {
		return getAllSpells().contains(name);
	}

	@NotNull
	@SneakyThrows
	@LuaInterface
	public static Spell getSpellByName(String name) {
		if(hasSpellForName(name)) {
			return new Spell(name);
		}
		return getSpellByName(Random.element(getSpellsByAffinity(SpellHelper.AFFINITY_COMMON)));
	}

	@NotNull
	@LuaInterface
	public static ArrayList<String> getSpellsByAffinity(String affinity) {
		ensureSpellsLoaded();
		LuaTable luaList = script.run("getSpellsList", affinity).checktable();

		ArrayList<String> spellList = new ArrayList<>();

		for (int i = 1;i<=luaList.length();i++) {
			spellList.add(luaList.rawget(i).checkjstring());
		}

		spellList.removeAll(forbiddenSpells);

		return spellList;
	}

	@NotNull
	@LuaInterface
	public static ArrayList<String> getAllSpells() {
		ensureSpellsLoaded();
		LuaTable luaList = script.run("getSpellsList").checktable();

		ArrayList<String> spellList = new ArrayList<>();

		for (int i = 1;i<=luaList.length();i++) {
			spellList.add(luaList.rawget(i).checkjstring());
		}

		spellList.removeAll(forbiddenSpells);

		return spellList;
	}

	@LuaInterface
	public static Spell getRandomSpell() {
		return getSpellByName(Random.element(getAllSpells()));
	}

	public static void forbid(String spell) {
		forbiddenSpells.add(spell);
	}

	public static void reset() {
		forbiddenSpells.clear();
		Challenges.forbidSpells(Dungeon.getChallenges());
	}
}
