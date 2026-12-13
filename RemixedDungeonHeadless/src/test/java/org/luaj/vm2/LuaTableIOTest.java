package org.luaj.vm2;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.fail;

/**
 * Round-trip + legacy-fallback coverage for the save-data serializer
 * (bd v6cc): the wire contract shared by storage.lua SCRIPTS_DATA and the
 * item/levelObject/buff scriptData strings.
 */
public class LuaTableIOTest {

	private static LuaTable roundTrip(LuaTable in) {
		return LuaTableIO.decode(LuaTableIO.encode(in));
	}

	private static void assertDoublesEqual(double expected, double actual) {
		if (Double.isNaN(expected)) {
			assertTrue("expected NaN", Double.isNaN(actual));
		} else {
			assertEquals(expected, actual, 0.0);
		}
	}

	@Test
	public void binaryPrefixMarksTheFormat() {
		LuaTable t = new LuaTable();
		t.rawset("x", LuaInteger.valueOf(1));
		String wire = LuaTableIO.encode(t);
		assertEquals('\u0001', wire.charAt(0));
	}

	@Test
	public void legacyJsonV1EnvelopeStillDecodes() {
		LuaTable t = new LuaTable();
		t.rawset("a", LuaInteger.valueOf(5));
		String v1 = LuaTableIO.encodeJson(t); // the pre-binary writer
		assertTrue(v1.startsWith(LuaTableIO.ENVELOPE_HEAD));
		LuaTable out = LuaTableIO.decode(v1);
		assertEquals(5, out.rawget("a").toint());
	}

	@Test
	public void plainStringKeysRoundTrip() {
		LuaTable t = new LuaTable();
		t.rawset("charges", LuaInteger.valueOf(50));
		t.rawset("activated", LuaValue.FALSE);
		t.rawset("who", LuaString.valueOf("npc_7"));

		LuaTable out = roundTrip(t);
		assertEquals(50, out.rawget("charges").toint());
		assertEquals(false, out.rawget("activated").toboolean());
		assertEquals("npc_7", out.rawget("who").tojstring());
	}

	@Test
	public void emptyTableIsAnObjectNotAnArray() {
		// the old json.encode({}) -> [] gotcha must not come back
		LuaTable out = roundTrip(new LuaTable());
		assertEquals(0, out.length());
		assertFalse(out.get(1) != null && !out.get(1).isnil());
	}

	@Test
	public void contiguousSequenceIsAnArray() {
		LuaTable t = new LuaTable();
		for (int i = 1; i <= 5; i++) {
			t.rawset(i, LuaInteger.valueOf(i * i));
		}
		LuaTable out = roundTrip(t);
		assertEquals(5, out.length());
		for (int i = 1; i <= 5; i++) {
			assertEquals(i * i, out.rawget(i).toint());
		}
	}

	@Test
	public void sparseIntegerKeysSurvive() {
		LuaTable t = new LuaTable();
		t.rawset(1, LuaString.valueOf("a"));
		t.rawset(3, LuaString.valueOf("c"));

		LuaTable out = roundTrip(t);
		assertEquals("a", out.rawget(1).tojstring());
		assertEquals("c", out.rawget(3).tojstring());
		assertTrue("missing key must be nil", out.rawget(2).isnil());
	}

	@Test
	public void nestedTablesAndDepth() {
		LuaTable inner = new LuaTable();
		inner.rawset("stage", LuaInteger.valueOf(4));
		inner.rawset("turns", LuaInteger.valueOf(28));
		LuaTable t = new LuaTable();
		t.rawset("quest", inner);
		t.rawset("done", LuaValue.TRUE);

		LuaTable out = roundTrip(t);
		assertEquals(4, out.rawget("quest").get("stage").toint());
		assertEquals(28, out.rawget("quest").get("turns").toint());
		assertEquals(true, out.rawget("done").toboolean());
	}

	@Test
	public void doublesRoundTripExactly() {
		LuaTable t = new LuaTable();
		double[] values = {0.5, -0.5, 1e-300, 1e300, Math.PI, -12345.6789, 3.0};
		for (int i = 0; i < values.length; i++) {
			t.rawset(i + 1, LuaValue.valueOf(values[i]));
		}
		LuaTable out = roundTrip(t);
		for (int i = 0; i < values.length; i++) {
			assertDoublesEqual(values[i], out.rawget(i + 1).todouble());
		}
	}

	@Test
	public void nonFiniteNumbersSurvive() {
		LuaTable t = new LuaTable();
		t.rawset("inf", LuaValue.valueOf(Double.POSITIVE_INFINITY));
		t.rawset("ninf", LuaValue.valueOf(Double.NEGATIVE_INFINITY));
		t.rawset("nan", LuaValue.valueOf(Double.NaN));

		LuaTable out = roundTrip(t);
		assertDoublesEqual(Double.POSITIVE_INFINITY, out.rawget("inf").todouble());
		assertDoublesEqual(Double.NEGATIVE_INFINITY, out.rawget("ninf").todouble());
		assertDoublesEqual(Double.NaN, out.rawget("nan").todouble());
	}

	@Test
	public void byteStringsRoundTripByteExact() {
		LuaTable t = new LuaTable();
		byte[] raw = new byte[256];
		for (int i = 0; i < 256; i++) {
			raw[i] = (byte) i;
		}
		t.rawset("bytes", LuaString.valueOf(raw));
		t.rawset("cyr", LuaString.valueOf("Привет"));
		t.rawset("esc", LuaString.valueOf("quote\"back\\slash\nnewline\ttab"));

		LuaTable out = roundTrip(t);
		LuaString bytes = (LuaString) out.rawget("bytes");
		assertEquals(256, bytes.m_length);
		for (int i = 0; i < 256; i++) {
			assertEquals((byte) i, bytes.m_bytes[bytes.m_offset + i]);
		}
		assertEquals("Привет", out.rawget("cyr").tojstring());
		assertEquals("quote\"back\\slash\nnewline\ttab", out.rawget("esc").tojstring());
	}

	@Test
	public void markerStringsRoundTripInBinary() {
		// binary has no reserved value strings - JSON v1 markers round-trip
		// as plain strings now
		LuaTable t = new LuaTable();
		t.rawset("sneaky", LuaString.valueOf("#~inf"));
		LuaTable out = roundTrip(t);
		assertEquals("#~inf", out.rawget("sneaky").tojstring());
	}

	@Test
	public void hashKeyPrefixStillRejected() {
		LuaTable k = new LuaTable();
		k.rawset("#7", LuaInteger.valueOf(1));
		try {
			LuaTableIO.encode(k);
			fail("reserved key prefix must be rejected");
		} catch (LuaError expected) {
		}
	}

	@Test
	public void functionsAreRejectedLikeSerpent() {
		LuaTable t = new LuaTable();
		t.rawset("ud", new LuaUserdata(new Object()));
		try {
			LuaTableIO.encode(t);
			fail("non-data values must be rejected");
		} catch (LuaError expected) {
		}
	}

	@Test
	public void selfReferenceIsRejected() {
		LuaTable t = new LuaTable();
		t.rawset("self", t);
		try {
			LuaTableIO.encode(t);
			fail("cycles must be rejected");
		} catch (LuaError expected) {
		}
	}

	@Test
	public void legacySerpentTextReturnsNull() {
		// what serpent.dump({charges = 50}) looks like
		assertNull(LuaTableIO.decode("{charges = 50}"));
		assertNull(LuaTableIO.decode("return {charges = 50}"));
		assertNull(LuaTableIO.decode("garbage"));
		assertNull(LuaTableIO.decode(null));
	}

	@Test
	public void corruptBinaryReturnsNullForFallback() {
		// binary marker but broken container -> caller falls to serpent path
		assertFalse(LuaTableIO.decode("\u0001" + "garbage-not-rpdb") != null);
		assertNull(LuaTableIO.decode("\u0001garbage"));
	}

	@Test
	public void decodeOfHandWrittenEnvelope() {
		// simulate a wire produced elsewhere: sequence + int keys + escapes
		String wire = "{\"~rpd_save_v1\":1,\"d\":{\"a\":[1,2,3],\"#9\":\"nine\",\"b\":{\"c\":\"x\\u0001y\"}}}";
		LuaTable out = LuaTableIO.decode(wire);
		assertEquals(3, out.rawget("a").get(3).toint());
		assertEquals("nine", out.rawget(9).tojstring());
		assertEquals("x\u0001y", out.rawget("b").get("c").tojstring());
	}
}
