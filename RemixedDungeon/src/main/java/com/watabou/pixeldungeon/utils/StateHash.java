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

	// FIPS 180-4 round constants
	private static final int[] SHA256_K = {
			0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
			0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
			0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
			0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
			0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
			0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
			0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
			0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2
	};

	/**
	 * Pure-java SHA-256. The TeaVM classlib has no java.security, and the det
	 * soak needs the same hash on every platform - one tiny implementation used
	 * everywhere beats MessageDigest-here/custom-there drift (diagnostic path,
	 * not a hot loop, so the plain-Java speed is fine).
	 */
	// public: VKPlayEntitlements' PKCE S256 challenge shares this implementation
	// (same TeaVM no-java.security constraint); see also sha256Hex below
	public static byte[] sha256(byte[] message) {
		int msgLen = message.length;
		int totalLen = ((msgLen + 9 + 63) / 64) * 64;
		byte[] padded = new byte[totalLen];
		System.arraycopy(message, 0, padded, 0, msgLen);
		padded[msgLen] = (byte) 0x80;
		long bits = (long) msgLen << 3;
		for (int i = 0; i < 8; i++) {
			padded[totalLen - 1 - i] = (byte) (bits >>> (8 * i));
		}

		int[] h = {0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a,
				0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19};
		int[] w = new int[64];

		for (int off = 0; off < totalLen; off += 64) {
			for (int t = 0; t < 16; t++) {
				int j = off + t * 4;
				w[t] = ((padded[j] & 0xff) << 24) | ((padded[j + 1] & 0xff) << 16)
						| ((padded[j + 2] & 0xff) << 8) | (padded[j + 3] & 0xff);
			}
			for (int t = 16; t < 64; t++) {
				int s0 = Integer.rotateRight(w[t - 15], 7) ^ Integer.rotateRight(w[t - 15], 18) ^ (w[t - 15] >>> 3);
				int s1 = Integer.rotateRight(w[t - 2], 17) ^ Integer.rotateRight(w[t - 2], 19) ^ (w[t - 2] >>> 10);
				w[t] = w[t - 16] + s0 + w[t - 7] + s1;
			}

			int a = h[0], b = h[1], c = h[2], d = h[3];
			int e = h[4], f = h[5], g = h[6], hh = h[7];
			for (int t = 0; t < 64; t++) {
				int S1 = Integer.rotateRight(e, 6) ^ Integer.rotateRight(e, 11) ^ Integer.rotateRight(e, 25);
				int ch = (e & f) ^ (~e & g);
				int temp1 = hh + S1 + ch + SHA256_K[t] + w[t];
				int S0 = Integer.rotateRight(a, 2) ^ Integer.rotateRight(a, 13) ^ Integer.rotateRight(a, 22);
				int maj = (a & b) ^ (a & c) ^ (b & c);
				int temp2 = S0 + maj;
				hh = g; g = f; f = e; e = d + temp1;
				d = c; c = b; b = a; a = temp1 + temp2;
			}
			h[0] += a; h[1] += b; h[2] += c; h[3] += d;
			h[4] += e; h[5] += f; h[6] += g; h[7] += hh;
		}

		byte[] out = new byte[32];
		for (int i = 0; i < 8; i++) {
			out[i * 4] = (byte) (h[i] >>> 24);
			out[i * 4 + 1] = (byte) (h[i] >>> 16);
			out[i * 4 + 2] = (byte) (h[i] >>> 8);
			out[i * 4 + 3] = (byte) h[i];
		}
		return out;
	}

	private static String sha256Hex(String text) {
		byte[] sum = sha256(text.getBytes(StandardCharsets.UTF_8));
		StringBuilder hex = new StringBuilder(sum.length * 2);
		for (byte b : sum) {
			hex.append(Character.forDigit((b >> 4) & 0xF, 16));
			hex.append(Character.forDigit(b & 0xF, 16));
		}
		return hex.toString();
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
		// sorted by (time, seqKey). seqKey IS hashed (v2): allocation order is
		// pinned by the vfs4 fix (deterministic fill in nextActor + deterministic
		// candidate snapshots), so a future regression in tie-break bookkeeping
		// must fail the twin compare loudly instead of hiding behind equal-time
		// equal-class row interchangeability (v1 measured 118-vs-114 splits on
		// seed 777 with every game-state row identical).
		actors.sort(Comparator.comparingDouble((Actor a) -> a.time)
			.thenComparingInt(Actor::getSeqKey));
		b.append("actors=");
		for (int i = 0; i < actors.size(); i++) {
			if (i > 0) {
				b.append(';');
			}
			Actor actor = actors.get(i);
			b.append(actor.getClass().getSimpleName())
			 .append('@').append(actor.time)
			 .append('#').append(actor.getSeqKey());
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
