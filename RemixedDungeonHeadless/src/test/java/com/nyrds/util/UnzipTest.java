package com.nyrds.util;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Unzip entry atomicity (bd ibmi): entries land via temp+rename, so an
 * extract over hardlinked files (Play Games slot restore) renames onto the
 * link instead of truncating through it, and no .uzp temp files survive.
 */
public class UnzipTest extends Assert {

	private Path root;
	private Path tgt;

	@Before
	public void setUp() throws Exception {
		root = Files.createTempDirectory("rpd_unzip_test");
		tgt = root.resolve("tgt");
	}

	@After
	public void tearDown() {
		deleteRec(root.toFile());
	}

	private static void deleteRec(File f) {
		File[] c = f.listFiles();
		if (c != null) {
			for (File x : c) deleteRec(x);
		}
		f.delete();
	}

	private static byte[] zip(String... nameContentPairs) throws Exception {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (ZipOutputStream zout = new ZipOutputStream(bytes)) {
			for (int i = 0; i < nameContentPairs.length; i += 2) {
				zout.putNextEntry(new ZipEntry(nameContentPairs[i]));
				zout.write(nameContentPairs[i + 1].getBytes("UTF-8"));
				zout.closeEntry();
			}
		}
		return bytes.toByteArray();
	}

	private String read(File f) throws Exception {
		return new String(Files.readAllBytes(f.toPath()), "UTF-8");
	}

	@Test
	public void extractCreatesEntriesCleanly() throws Exception {
		assertTrue(Unzip.unzipStream(new ByteArrayInputStream(
				zip("a.txt", "A1", "sub/b.txt", "B1")), tgt.toString(), null));

		assertEquals("A1", read(tgt.resolve("a.txt").toFile()));
		assertEquals("B1", read(tgt.resolve("sub/b.txt").toFile()));
		assertEquals(2, tgt.toFile().list().length);
	}

	@Test
	public void overwriteDoesNotTruncateThroughHardlink() throws Exception {
		Files.createDirectories(tgt);
		// the slot-restore shape: existing dir/a.txt is a hardlink to the
		// live root save - the old in-place write would corrupt it
		Path rootSave = root.resolve("live.dat");
		Files.write(rootSave, "LIVE".getBytes("UTF-8"));
		Path linked = tgt.resolve("a.txt");
		Files.createLink(linked, rootSave);

		assertTrue(Unzip.unzipStream(new ByteArrayInputStream(
				zip("a.txt", "A2")), tgt.toString(), null));

		assertEquals("A2", read(linked.toFile()));
		assertEquals("LIVE", read(rootSave.toFile()));
		assertFalse(Files.isSameFile(linked, rootSave));
		// no extract temp left behind
		assertFalse(Files.exists(Paths.get(tgt.toString(), "a.txt.uzp")));
	}
}
