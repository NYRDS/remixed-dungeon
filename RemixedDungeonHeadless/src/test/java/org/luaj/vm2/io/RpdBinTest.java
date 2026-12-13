package org.luaj.vm2.io;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class RpdBinTest {

	@Test
	public void scalarsRoundTrip() {
		BinNode root = BinNode.object(8);
		root.put("i", BinNode.of(42));
		root.put("neg", BinNode.of(-7));
		root.put("big", BinNode.of(Long.MAX_VALUE));
		root.put("d", BinNode.of(3.14159));
		root.put("nan", BinNode.of(Double.NaN));
		root.put("inf", BinNode.of(Double.POSITIVE_INFINITY));
		root.put("t", BinNode.of(true));
		root.put("f", BinNode.of(false));
		root.put("s", BinNode.of("hello"));
		root.put("empty", BinNode.object(0));

		BinNode out = RpdBin.decode(RpdBin.encode(root));
		assertEquals(42, out.get("i").i, 0);
		assertEquals(-7, out.get("neg").i, 0);
		assertEquals(Long.MAX_VALUE, out.get("big").i);
		assertEquals(3.14159, out.get("d").d, 0);
		assertEquals(Double.NaN, out.get("nan").d, 0);
		assertEquals(Double.POSITIVE_INFINITY, out.get("inf").d, 0);
		assertEquals(true, out.get("t").tag == BinNode.T_TRUE);
		assertEquals(false, out.get("f").tag == BinNode.T_TRUE);
		assertEquals("hello", out.get("s").str);
		assertEquals(0, out.get("empty").count);
	}

	@Test
	public void keyDictionaryIsStableAcrossRepeats() {
		BinNode root = BinNode.object(64);
		for (int i = 0; i < 64; i++) {
			root.put("key" + (i % 8), BinNode.of(i)); // 8 distinct keys reused
		}
		assertEquals(8, root.count); // put overwrites same keys
		BinNode out = RpdBin.decode(RpdBin.encode(root));
		assertEquals(8, out.count);
		assertEquals(56, out.get("key0").i);
	}

	@Test
	public void utf8StringsRoundTrip() {
		BinNode root = BinNode.object(2);
		root.put("cyr", BinNode.of("Привет мир"));
		root.put("esc", BinNode.of("quote\"back\\slash\nnewline\t\u0001ctl"));

		BinNode out = RpdBin.decode(RpdBin.encode(root));
		assertEquals("Привет мир", out.get("cyr").str);
		assertEquals("quote\"back\\slash\nnewline\t\u0001ctl", out.get("esc").str);
	}

	@Test
	public void typedArraysRoundTrip() {
		int[] ia = {1, -2, 3, Integer.MIN_VALUE, Integer.MAX_VALUE};
		boolean[] ba = {true, false, true};
		String[] sa = {"a", "b", "c"};

		BinNode built = BinNode.object(3);
		BinNode na = new BinNode();
		na.tag = BinNode.T_INT_ARRAY;
		na.ia = ia;
		built.put("ia", na);
		BinNode nb = new BinNode();
		nb.tag = BinNode.T_BOOL_ARRAY;
		nb.ba = ba;
		built.put("ba", nb);
		BinNode ns = new BinNode();
		ns.tag = BinNode.T_STRING_ARRAY;
		ns.sa = sa;
		built.put("nsa", ns);

		BinNode out = RpdBin.decode(RpdBin.encode(built));
		assertEquals(ia.length, out.get("ia").ia.length);
		assertEquals(Integer.MIN_VALUE, out.get("ia").ia[3]);
		assertEquals(true, out.get("ba").ba[0]);
		assertEquals("c", out.get("nsa").sa[2]);
	}

	@Test
	public void nestedObjectsAndArrays() {
		BinNode root = BinNode.object(1);
		BinNode inner = BinNode.object(2);
		inner.put("x", BinNode.of(1));
		inner.put("y", BinNode.of(2));
		BinNode list = BinNode.array(3);
		list.add(BinNode.of(10));
		list.add(BinNode.of(20));
		list.add(inner);
		root.put("list", list);

		BinNode out = RpdBin.decode(RpdBin.encode(root));
		assertEquals(3, out.get("list").itemCount);
		assertEquals(20, out.get("list").items[1].i);
		assertEquals(2, out.get("list").items[2].get("y").i);
	}

	@Test
	public void badMagicReturnsNull() {
		assertNull(RpdBin.decode("not binary at all".getBytes()));
		assertNull(RpdBin.decode(new byte[0]));
		assertNull(RpdBin.decode(null));
		byte[] corrupt = RpdBin.encode(BinNode.object(1));
		corrupt[4] = 99; // bad version
		assertNull(RpdBin.decode(corrupt));
	}

	@Test
	public void entityShapeIsCompactAgainstJson() {
		// 50 mobs x 8 keys of dictionary-encoded names + varint values
		BinNode root = BinNode.object(50);
		String[] keys = {"hp", "pos", "str", "def", "rng", "exp", "lvl", "tier"};
		for (int e = 0; e < 50; e++) {
			BinNode mob = BinNode.object(8);
			for (int k = 0; k < 8; k++) {
				mob.put(keys[k], BinNode.of(e * 10 + k));
			}
			root.put("mob" + e, mob);
		}
		int binary = RpdBin.encode(root).length;
		// equivalent json text: every key spelled out, decimal values
		StringBuilder json = new StringBuilder();
		for (int e = 0; e < 50; e++) {
			for (int k = 0; k < 8; k++) {
				json.append('"').append(keys[k]).append("\":").append(e * 10 + k);
			}
		}
		assertTrue("binary " + binary + " should beat json " + json.length(),
				binary < json.length());
	}
}
