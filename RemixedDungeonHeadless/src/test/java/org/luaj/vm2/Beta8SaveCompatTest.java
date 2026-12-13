package org.luaj.vm2;

import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.zip.GZIPInputStream;
import org.junit.Test;
import com.watabou.utils.Bundle;

/**
 * beta.8-era save compatibility (bd ttjc): saves written before the
 * LuaTableIO swap carry serpent SCRIPTS_DATA inside gzipped-JSON v1 bundle
 * files. This test pins the whole chain against a REAL save file when one
 * is present on the machine (skips on CI without the fixture):
 * Bundle.read must load the v1 JSON bundle, and the SCRIPTS_DATA string must
 * route past the binary and JSON-v1 envelopes to the serpent fallback.
 */
public class Beta8SaveCompatTest {

	private static final String OLD_SAVE =
			System.getProperty("user.home") + "/StudioProjects/remixed-dungeon/rundir2/saves/doctor.dat";

	@Test
	public void beta8EraSaveChain() throws Exception {
		File f = new File(OLD_SAVE);
		assumeTrue("real beta.8-era save not present on this machine", f.isFile());

		byte[] all = java.nio.file.Files.readAllBytes(f.toPath());
		GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(all));
		byte[] json = readAll(gz);

		// v1 bundle wire: JSON text, no RPDB magic
		assertTrue(json[0] == '{');
		Bundle bundle = Bundle.read(new ByteArrayInputStream(all));
		String scriptsData = bundle.optString("scripts_data", "");
		assertTrue("save carries scripts_data", !scriptsData.isEmpty());

		// the string is serpent text, not binary, not the JSON v1 envelope:
		// LuaTableIO.decode must return null so saveDecode falls through to
		// serpent.load
		assertTrue(scriptsData.startsWith("do local") || scriptsData.startsWith("local")
				|| scriptsData.startsWith("{"));
		assertTrue("must not be binary", scriptsData.charAt(0) != '\u0001');
		assertTrue("must not be json v1", !scriptsData.startsWith(LuaTableIO.ENVELOPE_HEAD));
		assertTrue("lua wire reader defers it to serpent",
				LuaTableIO.decode(scriptsData) == null);
	}

	private static byte[] readAll(java.io.InputStream in) throws Exception {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		byte[] buf = new byte[4096];
		int n;
		while ((n = in.read(buf)) > 0) {
			out.write(buf, 0, n);
		}
		in.close();
		return out.toByteArray();
	}
}
