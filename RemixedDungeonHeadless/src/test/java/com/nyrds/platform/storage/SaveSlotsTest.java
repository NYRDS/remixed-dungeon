package com.nyrds.platform.storage;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * SaveSlots sweep tests on the real desktop filesystem (bd j8zm).
 * Exercises the link snapshot protocol and every fallback branch.
 */
public class SaveSlotsTest extends Assert {

	private Path root;
	private String slotName;
	private File slotDir;

	@Before
	public void setUp() throws IOException {
		root = Files.createTempDirectory("rpd_slots_test");
		slotName = "slot1";
		slotDir = new File(root.toFile(), slotName);
		SaveSlots.linksDisabledForTest = false;
	}

	@After
	public void tearDown() {
		SaveSlots.linksDisabledForTest = false;
		deleteRec(root.toFile());
	}

	private static void deleteRec(File f) {
		File[] c = f.listFiles();
		if (c != null) {
			for (File x : c) deleteRec(x);
		}
		f.delete();
	}

	private List<String> names(String... n) {
		return new ArrayList<>(Arrays.asList(n));
	}

	private void write(File f, String content) throws IOException {
		f.getParentFile().mkdirs();
		Files.write(f.toPath(), content.getBytes("UTF-8"));
	}

	private String read(File f) throws IOException {
		return new String(Files.readAllBytes(f.toPath()), "UTF-8");
	}

	private void assertLinked(File a, File b) throws IOException {
		assertTrue(Files.isSameFile(a.toPath(), b.toPath()));
	}

	@Test
	public void pushLinksRootFiles() throws IOException {
		write(new File(root.toFile(), "a.dat"), "A1");
		write(new File(root.toFile(), "b.dat"), "B1");

		SaveSlots.pushSnapshot(root.toFile(), slotName, names("a.dat", "b.dat"));

		assertTrue(slotDir.isDirectory());
		assertLinked(new File(slotDir, "a.dat"), new File(root.toFile(), "a.dat"));
		assertLinked(new File(slotDir, "b.dat"), new File(root.toFile(), "b.dat"));
		// no leftover swap siblings
		assertFalse(new File(root.toFile(), slotName + ".swp").exists());
		assertFalse(new File(root.toFile(), slotName + ".old").exists());
	}

	@Test
	public void pushPublishesNewGeneration() throws IOException {
		write(new File(root.toFile(), "a.dat"), "A1");
		write(new File(root.toFile(), "gone.dat"), "G1");

		SaveSlots.pushSnapshot(root.toFile(), slotName, names("a.dat", "gone.dat"));
		assertEquals("A1", read(new File(slotDir, "a.dat")));

		// run advances: a changes, gone.dat vanishes, new.dat appears
		write(new File(root.toFile(), "a.dat"), "A2");
		assertTrue(new File(root.toFile(), "gone.dat").delete());
		write(new File(root.toFile(), "new.dat"), "N1");

		SaveSlots.pushSnapshot(root.toFile(), slotName, names("a.dat", "new.dat"));

		assertEquals("A2", read(new File(slotDir, "a.dat")));
		assertFalse(new File(slotDir, "gone.dat").exists());
		assertLinked(new File(slotDir, "new.dat"), new File(root.toFile(), "new.dat"));
	}

	@Test
	public void pullRestoresRootFromSlot() throws IOException {
		write(new File(root.toFile(), "a.dat"), "A1");
		SaveSlots.pushSnapshot(root.toFile(), slotName, names("a.dat"));

		File dst = new File(root.toFile(), "a.dat");
		assertTrue(dst.delete());
		assertTrue(SaveSlots.pullFile(new File(slotDir, "a.dat"), dst));
		assertLinked(dst, new File(slotDir, "a.dat"));
		assertFalse(new File(root.toFile(), "a.dat.swp").exists());
	}

	@Test
	public void pullFromPlainBeta8Slot() throws IOException {
		// a slot written by an old build: plain copies, no links
		assertTrue(slotDir.mkdirs());
		write(new File(slotDir, "a.dat"), "OLD");

		File dst = new File(root.toFile(), "a.dat");
		assertTrue(SaveSlots.pullFile(new File(slotDir, "a.dat"), dst));
		assertEquals("OLD", read(dst));
	}

	@Test
	public void pushAdoptsPlainBeta8Slot() throws IOException {
		write(new File(root.toFile(), "a.dat"), "A1");
		assertTrue(slotDir.mkdirs());
		write(new File(slotDir, "a.dat"), "STALE");

		SaveSlots.pushSnapshot(root.toFile(), slotName, names("a.dat"));

		assertEquals("A1", read(new File(slotDir, "a.dat")));
		assertLinked(new File(slotDir, "a.dat"), new File(root.toFile(), "a.dat"));
	}

	@Test
	public void crashRecoveryRestoresOldFromPreviousSwap() throws IOException {
		write(new File(root.toFile(), "a.dat"), "A1");
		SaveSlots.pushSnapshot(root.toFile(), slotName, names("a.dat"));

		// simulate a kill between the two swap moves: slot moved aside, .swp gone
		File oldDir = new File(root.toFile(), slotName + ".old");
		assertTrue(slotDir.renameTo(oldDir));
		assertFalse(slotDir.exists());

		// next push recovers the previous snapshot, then publishes fresh state
		write(new File(root.toFile(), "a.dat"), "A2");
		SaveSlots.pushSnapshot(root.toFile(), slotName, names("a.dat"));

		assertEquals("A2", read(new File(slotDir, "a.dat")));
		assertFalse(oldDir.exists());
	}

	@Test
	public void copyFallbackWithoutLinks() throws IOException {
		SaveSlots.linksDisabledForTest = true;

		write(new File(root.toFile(), "a.dat"), "A1");
		SaveSlots.pushSnapshot(root.toFile(), slotName, names("a.dat"));

		// plain copies now
		File slotA = new File(slotDir, "a.dat");
		assertEquals("A1", read(slotA));
		assertFalse(Files.isSameFile(slotA.toPath(), new File(root.toFile(), "a.dat").toPath()));

		// second sweep re-copies on a no-link volume (the stat-equal re-link
		// shortcut needs links, which this mode simulates away) - content
		// must stay correct for unchanged files and update for changed ones
		write(new File(root.toFile(), "b.dat"), "B1");
		SaveSlots.pushSnapshot(root.toFile(), slotName, names("a.dat", "b.dat"));

		assertEquals("A1", read(slotA));
		assertFalse(Files.isSameFile(slotA.toPath(), new File(root.toFile(), "a.dat").toPath()));
		assertEquals("B1", read(new File(slotDir, "b.dat")));

		// changed file is republished
		write(new File(root.toFile(), "a.dat"), "A2");
		SaveSlots.pushSnapshot(root.toFile(), slotName, names("a.dat", "b.dat"));
		assertEquals("A2", read(slotA));
	}

	@Test
	public void dereferenceBreaksLinks() throws IOException {
		write(new File(root.toFile(), "a.dat"), "A1");
		SaveSlots.pushSnapshot(root.toFile(), slotName, names("a.dat"));
		File slotA = new File(slotDir, "a.dat");
		assertLinked(slotA, new File(root.toFile(), "a.dat"));

		SaveSlots.dereferenceDir(slotDir);

		assertEquals("A1", read(slotA));
		assertFalse(Files.isSameFile(slotA.toPath(), new File(root.toFile(), "a.dat").toPath()));
	}

	@Test
	public void atomicMoveReplacesExisting() throws IOException {
		write(new File(root.toFile(), "src.dat"), "SRC");
		write(new File(root.toFile(), "dst.dat"), "DST");

		assertTrue(FileSystem.atomicMove(
				new File(root.toFile(), "src.dat").getAbsolutePath(),
				new File(root.toFile(), "dst.dat").getAbsolutePath()));

		assertFalse(new File(root.toFile(), "src.dat").exists());
		assertEquals("SRC", read(new File(root.toFile(), "dst.dat")));
	}
}
