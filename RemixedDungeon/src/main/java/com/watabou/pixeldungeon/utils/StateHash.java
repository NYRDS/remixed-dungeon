package com.watabou.pixeldungeon.utils;

import com.nyrds.LuaInterface;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.Statistics;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.blobs.Blob;
import com.watabou.pixeldungeon.actors.buffs.Buff;
import com.watabou.pixeldungeon.actors.hero.Belongings;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.items.Heap;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.utils.Random;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import lombok.val;

/**
 * Canonical state hash for the lockstep work (bd vlzi step 8 groundwork):
 * SHA-256 over a deterministic text dump of the whole simulation state.
 * Two healthy lockstep clients at the same order-log position must produce
 * the same hash; a mismatch pins the first divergent run.
 *
 * The hash is engine-state only: game RNG stream position + out-of-scope draw
 * count, terrain, heaps, chars (mobs + party heroes) with buffs/equipment/
 * inventory, blobs, level objects, the actor queue (class@time rows), dungeon
 * counters and Statistics. Presentation caches (visible/mapped/fieldOfView)
 * are deliberately NOT hashed - they are derived (bd 1mwx) and per-viewer
 * (bd 5mmz). Lua script save-data is not walked; its effects surface through
 * the hashed fields.
 *
 * Entity ids are NOT hashed yet (bd xmop: reload shifts ids of entities
 * generated after a restore) - kind|pos|hp rows stand in until xmop lands.
 *
 * Must be called on the game thread (state consistency); the debug endpoint
 * and the detTest bot both do. Actor.time values are formatted via
 * String.valueOf(float) - bit-identical float math across JVM/Android/TeaVM
 * is the vlzi step-6 precondition for cross-platform hash exchange.
 */
@LuaInterface
public class StateHash {

	// non-secret, non-hex formatting concerns only - one shared digest instance
	// per call is fine (this is a diagnostic path, not a hot loop)
	private static String sha256Hex(String text) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			byte[] sum = digest.digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
			StringBuilder hex = new StringBuilder(sum.length * 2);
			for (byte b : sum) {
				hex.append(Character.forDigit((b >> 4) & 0xF, 16));
				hex.append(Character.forDigit(b & 0xF, 16));
			}
			return hex.toString();
		} catch (NoSuchAlgorithmException e) {
			// every JVM ships SHA-256
			throw new RuntimeException(e);
		}
	}

	/**
	 * The full canonical text - what the hash is taken over. Returned by
	 * /debug/state_hash?verbose=1 so twin mismatches can be diffed line by line.
	 */
	@LuaInterface
	public static String text() {
		StringBuilder b = new StringBuilder(1 << 16);

		b.append("v=1\n");
		b.append("seed=").append(Dungeon.getRngSeed()).append('\n');
		b.append("rng=").append(Dungeon.getRngState()).append('\n');
		b.append("leaks=").append(Random.getOutOfScopeDraws()).append('\n');

		Level level = Dungeon.level;
		if (level == null) {
			b.append("level=null\n");
			appendActors(b);
			return b.toString();
		}

		b.append("depth=").append(Dungeon.depth)
		 .append(" lid=").append(level.levelId)
		 .append(" w=").append(level.getWidth())
		 .append(" l=").append(level.getLength())
		 .append(" feel=").append(level.getFeeling()).append('\n');

		// terrain: the full array, comma-separated - the bulkiest line but the
		// cheapest way to be exhaustive
		int[] map = level.map;
		for (int i = 0; i < map.length; i++) {
			if (i > 0) {
				b.append(',');
			}
			b.append(map[i]);
		}
		b.append('\n');

		appendHeaps(b, level);
		appendMobs(b, level);
		appendHeroes(b);
		appendBlobs(b, level);
		appendObjects(b, level);
		appendChaptersAndChasm(b);
		appendActors(b);
		appendStatistics(b);

		return b.toString();
	}

	/**
	 * The state hash itself.
	 */
	@LuaInterface
	public static String hash() {
		return sha256Hex(text());
	}

	private static String buffRow(Char ch) {
		List<Buff> buffs = new ArrayList<>(ch.buffs());
		buffs.sort(Comparator.comparing(Buff::getEntityKind));
		StringBuilder row = new StringBuilder();
		for (Buff buff : buffs) {
			if (row.length() > 0) {
				row.append(',');
			}
			row.append(buff.getEntityKind()).append('@').append(buff.time);
		}
		return row.toString();
	}

	private static String charRow(Char ch) {
		return ch.getEntityKind()
			+ "|" + ch.getPos()
			+ "|" + ch.hp()
			+ "|" + ch.getState().getTag()
			+ "|pet=" + (ch.isPet() ? 1 : 0)
			+ "|b=" + buffRow(ch);
	}

	private static String itemRow(Item item) {
		return item.getEntityKind() + "," + item.quantity() + "," + item.level();
	}

	private static void appendHeaps(StringBuilder b, Level level) {
		val heaps = new ArrayList<Heap>(level.allHeaps());
		heaps.sort(Comparator.comparingInt(Heap::getPos));
		b.append("heaps=");
		boolean firstHeap = true;
		for (Heap heap : heaps) {
			if (!firstHeap) {
				b.append(';');
			}
			firstHeap = false;
			b.append(heap.getPos()).append('|');
			val items = new ArrayList<Item>(heap.items);
			items.sort(Comparator.comparing(Item::getEntityKind));
			boolean firstItem = true;
			for (Item item : items) {
				if (!firstItem) {
					b.append(',');
				}
				firstItem = false;
				b.append(itemRow(item));
			}
		}
		b.append('\n');
	}

	private static void appendMobs(StringBuilder b, Level level) {
		val mobs = new ArrayList<Mob>(level.mobs);
		mobs.sort(Comparator.comparing(Mob::getEntityKind)
			.thenComparingInt(Mob::getPos)
			.thenComparingInt(Mob::hp));
		b.append("mobs=");
		for (int i = 0; i < mobs.size(); i++) {
			if (i > 0) {
				b.append(';');
			}
			b.append(charRow(mobs.get(i)));
		}
		b.append('\n');
	}

	private static void appendHeroes(StringBuilder b) {
		b.append("heroes=");
		val heroes = Dungeon.heroes();
		for (int i = 0; i < heroes.size(); i++) {
			if (i > 0) {
				b.append(';');
			}
			Hero hero = heroes.get(i);
			b.append(charRow(hero))
			  .append("|gold=").append(hero.gold());

			Belongings belongings = hero.getBelongings();
			b.append("|eq=").append(belongings.weapon.getEntityKind()).append(',').append(belongings.weapon.level())
			  .append(',').append(belongings.armor.getEntityKind()).append(',').append(belongings.armor.level())
			  .append(',').append(belongings.ring1.getEntityKind()).append(',').append(belongings.ring2.getEntityKind());

			b.append("|bag=");
			Iterator<Item> bagItems = belongings.backpack.items.iterator();
			while (bagItems.hasNext()) {
				b.append(itemRow(bagItems.next()));
				if (bagItems.hasNext()) {
					b.append(',');
				}
			}
		}
		b.append('\n');
	}

	private static void appendBlobs(StringBuilder b, Level level) {
		Map<String, Blob> blobs = new TreeMap<>(level.blobs);
		b.append("blobs=");
		boolean first = true;
		for (val entry : blobs.entrySet()) {
			if (!first) {
				b.append(';');
			}
			first = false;
			Blob blob = entry.getValue();
			b.append(entry.getKey()).append(',').append(blob.getVolume()).append(',');
			int[] cur = blob.cur;
			int written = 0;
			for (int cell = 0; cell < cur.length; cell++) {
				if (cur[cell] != 0) {
					if (written > 0) {
						b.append(',');
					}
					b.append(cell).append(':').append(cur[cell]);
					written++;
				}
			}
		}
		b.append('\n');
	}

	private static void appendObjects(StringBuilder b, Level level) {
		// cell -> sorted object kinds, both the per-cell object map and the top layer
		// (both maps keep null entries for removed objects - skip them)
		TreeMap<Integer, List<String>> byCell = new TreeMap<>();
		for (val entry : level.objects.entrySet()) {
			for (val obj : entry.getValue().values()) {
				if (obj != null) {
					byCell.computeIfAbsent(entry.getKey(), k -> new ArrayList<>())
					      .add(obj.getEntityKind());
				}
			}
		}
		for (val entry : level.top_objects.entrySet()) {
			if (entry.getValue() != null) {
				byCell.computeIfAbsent(entry.getKey(), k -> new ArrayList<>())
				      .add(entry.getValue().getEntityKind());
			}
		}
		b.append("objects=");
		boolean first = true;
		for (val entry : byCell.entrySet()) {
			if (!first) {
				b.append(';');
			}
			first = false;
			val kinds = entry.getValue();
			kinds.sort(String::compareTo);
			b.append(entry.getKey()).append('|').append(String.join("+", kinds));
		}
		b.append('\n');
	}

	private static void appendChaptersAndChasm(StringBuilder b) {
		val chapters = new ArrayList<Integer>(Dungeon.chapters);
		chapters.sort(Integer::compareTo);
		b.append("chapters=").append(chapters).append('\n');

		b.append("chasm=");
		for (int i = 0; i < Dungeon.chasmItems.size(); i++) {
			if (i > 0) {
				b.append(',');
			}
			b.append(Dungeon.chasmItems.get(i).getEntityKind())
			 .append('@').append(Dungeon.chasmItemDepths.get(i));
		}
		b.append('\n');
	}

	private static void appendActors(StringBuilder b) {
		val actors = new ArrayList<Actor>(Actor.all());
		// sorted by (time, class): equal-time equal-class rows are interchangeable
		// so the text stays stable. seqKey is deliberately NOT hashed (v1): the
		// allocation order of re-attached actors within one tick differs across
		// runs without touching any observable state (measured: det_soak pair on
		// seed 777 - re-prolonged buff actors got seq 118 vs 114, every
		// game-state row identical all run). The scheduling tie-break risk that
		// leaves is tracked in bd (mp-actor-seq-key) and seqKeys return to the
		// hash once allocation order is pinned.
		actors.sort(Comparator.comparingDouble((Actor a) -> a.time)
			.thenComparing(a -> a.getClass().getSimpleName()));
		b.append("actors=");
		for (int i = 0; i < actors.size(); i++) {
			if (i > 0) {
				b.append(';');
			}
			Actor actor = actors.get(i);
			b.append(actor.getClass().getSimpleName())
			 .append('@').append(actor.time);
		}
		b.append('\n');
	}

	private static void appendStatistics(StringBuilder b) {
		b.append("stats=").append(Statistics.goldCollected)
		 .append(',').append(Statistics.deepestFloor)
		 .append(',').append(Statistics.enemiesSlain)
		 .append(',').append(Statistics.foodEaten)
		 .append(',').append(Statistics.potionsCooked)
		 .append(',').append(Statistics.piranhasKilled)
		 .append(',').append(Statistics.nightHunt)
		 .append(',').append(Statistics.ankhsUsed)
		 .append(',').append(Statistics.duration).append('\n');
	}
}
