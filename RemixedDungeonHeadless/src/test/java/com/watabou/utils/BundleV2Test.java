package com.watabou.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import org.json.JSONObject;
import org.junit.Test;

/**
 * bundle-v2 contract tests (bd 12rw): the getter coercion rules must match
 * the old org.json backend exactly, v1 JSON saves must keep loading, and v2
 * saves must round-trip.
 */
public class BundleV2Test {

	// ------------------------------------------------------------ coercion

	@Test
	public void getIntTruncatesStoredDouble() {
		Bundle b = new Bundle();
		b.put("x", 3.0f);
		b.put("y", 3.9f);
		assertEquals(3, b.getInt("x"));
		assertEquals(3, b.getInt("y"));
		assertEquals(0, b.getInt("missing"));
	}

	@Test
	public void getFloatReadsStoredInt() {
		Bundle b = new Bundle();
		b.put("x", 3);
		assertEquals(3.0f, b.getFloat("x"), 0);
		// org.json optDouble default was NaN -> (float) NaN
		assertTrue(Float.isNaN(b.getFloat("missing")));
	}

	@Test
	public void optStringStringifiesScalars() {
		Bundle b = new Bundle();
		b.put("i", 3);
		b.put("f", 2.5f);
		b.put("bl", true);
		assertEquals("3", b.optString("i", "d"));
		assertEquals("2.5", b.optString("f", "d"));
		assertEquals("true", b.optString("bl", "d"));
		assertEquals("d", b.optString("missing", "d"));
	}

	@Test
	public void putNullStringRemovesKey() {
		Bundle b = new Bundle();
		b.put("x", "value");
		b.put("x", (String) null);
		assertFalse(b.contains("x"));
	}

	@Test
	public void getBooleanForms() {
		Bundle b = new Bundle();
		b.put("t", true);
		b.put("f", false);
		b.put("s", "TRUE");
		assertEquals(true, b.getBoolean("t"));
		assertEquals(false, b.getBoolean("f"));
		assertEquals(true, b.optBoolean("s", false));
		assertEquals(false, b.getBoolean("missing"));
	}

	@Test
	public void getBundleMissingIsNullBundle() {
		Bundle b = new Bundle();
		b.put("child", new Bundle());
		assertTrue(b.getBundle("child").isNull() == false);
		assertTrue(b.getBundle("missing").isNull());
		assertEquals("", b.getBundle("missing").getString("anything"));
	}

	@Test
	public void typedArraysAndLegacyArrayCoercion() {
		Bundle b = new Bundle();
		int[] ints = {1, -2, 3};
		b.put("ints", ints);
		b.put("bools", new boolean[]{true, false});
		b.put("strs", new String[]{"a", "b"});

		assertEquals(3, b.getIntArray("ints").length);
		assertEquals(-2, b.getIntArray("ints")[1]);
		assertEquals(2, b.getBooleanArray("bools").length);
		assertEquals("b", b.getStringArray("strs")[1]);

		// legacy array-of-doubles coerces per element like org.json did
		Bundle legacy = new Bundle("{\"arr\":[1.9,\"7\",true]}");
		int[] coerced = legacy.getIntArray("arr");
		assertEquals(3, coerced.length);
		assertEquals(1, coerced[0]);
		assertEquals(7, coerced[1]);
		assertEquals(0, coerced[2]);
	}

	@Test
	public void stringArrayWithNullReadsEmptyLikeLegacy() {
		Bundle b = new Bundle();
		b.put("strs", new String[]{"a", null, "c"});
		assertEquals(0, b.getStringArray("strs").length);
	}

	@Test
	public void getMapBoxesJsonNatives() {
		Bundle b = new Bundle();
		Map<String, Number> usage = new HashMap<>();
		usage.put("bolt", 3);
		usage.put("fire", 1.5);
		b.put("usage", usage);

		Map<String, Number> out = b.getMap("usage");
		assertEquals(3, out.get("bolt").intValue());
		assertEquals(1.5, out.get("fire").doubleValue(), 0);
		assertTrue(out.get("bolt") instanceof Integer);
	}

	@Test
	public void mergeWithOverlay() {
		Bundle b = new Bundle();
		b.put("a", 1);
		JSONObject overlay = new JSONObject("{\"b\":\"x\",\"a\":9}");
		b.mergeWith(overlay);
		assertEquals(9, b.getInt("a"));
		assertEquals("x", b.getString("b"));
	}

	@Test
	public void jsonTextConstructorParses() {
		Bundle b = new Bundle("{\"num\":7,\"s\":\"txt\",\"nested\":{\"in\":1}}");
		assertEquals(7, b.getInt("num"));
		assertEquals("txt", b.getString("s"));
		assertEquals(1, b.getBundle("nested").getInt("in"));
	}

	@Test
	public void bundleStringPutKeepsChildAliasing() {
		Bundle child = new Bundle();
		child.put("v", 1);
		Bundle parent = new Bundle();
		parent.put("c", child);
		child.put("v", 2); // mutation after put: aliased tree must reflect it
		assertEquals(2, parent.getBundle("c").getInt("v"));
	}

	// ------------------------------------------------------------ migration

	@Test
	public void legacyJsonSaveStillLoads() throws Exception {
		// what a v1 save looked like on the wire: gzipped JSON text
		String json = "{\"__className\":\"com.watabou.pixeldungeon.items.Gold\",\"value\":250,\"note\":\"stack\"}";
		ByteArrayOutputStream gz = new ByteArrayOutputStream();
		GZIPOutputStream g = new GZIPOutputStream(gz);
		g.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
		g.close();

		Bundle b = Bundle.read(new ByteArrayInputStream(gz.toByteArray()));
		assertEquals(250, b.getInt("value"));
		assertEquals("stack", b.getString("note"));
	}

	@Test
	public void cleartextLegacyJsonStillLoads() throws Exception {
		String json = "{\"hp\":15}";
		Bundle b = Bundle.read(new ByteArrayInputStream(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
		assertEquals(15, b.getInt("hp"));
	}

	@Test
	public void v2RoundTripThroughStreams() throws Exception {
		Bundle b = new Bundle();
		b.put("hp", 42);
		b.put("name", "Rat");
		b.put("ratio", 0.75f);
		b.put("flags", new boolean[]{true, false, true});
		b.put("path", new int[]{5, 6, 7});
		Bundle child = new Bundle();
		child.put("kind", "rat_king");
		b.put("child", child);

		ByteArrayOutputStream out = new ByteArrayOutputStream();
		Bundle.write(b, out);
		Bundle back = Bundle.read(new ByteArrayInputStream(out.toByteArray()));

		assertEquals(42, back.getInt("hp"));
		assertEquals("Rat", back.getString("name"));
		assertEquals(0.75f, back.getFloat("ratio"), 1e-6f);
		assertEquals(3, back.getBooleanArray("flags").length);
		assertEquals(7, back.getIntArray("path")[2]);
		assertEquals("rat_king", back.getBundle("child").getString("kind"));
	}

	@Test
	public void v2WriteBytesRoundTrip() {
		Bundle b = new Bundle();
		b.put("x", -123456);
		b.put("s", "значение");
		b.put("d", 2.5f);

		byte[] bytes = Bundle.writeBytes(b);
		Bundle back = Bundle.read(new ByteArrayInputStream(bytes));
		assertEquals(-123456, back.getInt("x"));
		assertEquals("значение", back.getString("s"));
		assertEquals(2.5, back.getFloat("d"), 0);
	}

	@Test
	public void bundledableRoundTripViaResolver() {
		Bundle b = new Bundle();
		Gold gold = new Gold();
		gold.quantity = 250;
		b.put("gold", gold);

		byte[] bytes = Bundle.writeBytes(b);
		Bundle back = Bundle.read(new ByteArrayInputStream(bytes));
		Gold restored = back.opt("gold", null);
		assertEquals(250, restored.quantity);
	}

	// a minimal Bundlable exercising the class-name path (no entityKind)
	public static class Gold implements Bundlable {
		public int quantity;

		@Override
		public boolean dontPack() {
			return false;
		}

		@Override
		public void restoreFromBundle(Bundle bundle) {
			quantity = bundle.getInt("quantity");
		}

		@Override
		public void storeInBundle(Bundle bundle) {
			bundle.put("quantity", quantity);
		}

	}
}
