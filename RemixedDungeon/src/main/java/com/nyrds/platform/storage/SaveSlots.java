package com.nyrds.platform.storage;

import com.watabou.pixeldungeon.utils.GLog;

import java.io.File;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Slot snapshots via hardlinks (bd xrmz/7i13): a slot directory is a set of
 * links to the root save files, so pushing a snapshot is pure metadata IO -
 * no data is copied on any platform with link support. The beta.8 on-disk
 * structure is unchanged: slot dirs keep the same names and the links are
 * indistinguishable from regular files to any reader or older build.
 *
 * Link creation can fail per volume (FAT32/exFAT/ReFS on Windows, TeaVM's JS
 * filesystem) - everything then falls back to copies, but the swap protocol
 * below still holds, so a slot is either the old snapshot or the new one,
 * never a torn mix.
 *
 * Push protocol (crash-consistent, all steps are metadata ops):
 *   rebuild into "slot.swp" -> move current "slot" to "slot.old" ->
 *   move "slot.swp" to "slot" -> drop "slot.old".
 * A kill anywhere leaves the previous snapshot intact (recovery at the next
 * push: slot missing + .old present -> move back). "slot.swp"/"slot.old" are
 * siblings of the slot dir, so root-level file scans never see inside them.
 *
 * Pull is per-file: link to "file.swp", move onto the root name - root writes
 * stay replace-by-rename, so links to the previous root inode elsewhere stay
 * valid snapshots.
 *
 * Runs on the SaveIO worker (ordered after the durable writes); the methods
 * only touch files, never game locks.
 */
public class SaveSlots {

	private static final String SWAP_SUFFIX = ".swp";
	private static final String OLD_SUFFIX = ".old";
	private static final String DEREF_SUFFIX = ".drf";

	/**
	 * Test seam: false = this volume cannot link (FAT/TeaVM). Package-private,
	 * flipped by SaveSlotsTest to exercise the copy/stat-skip fallbacks.
	 */
	static boolean linksDisabledForTest = false;

	private static boolean link(File from, File to) {
		if (linksDisabledForTest) {
			return false;
		}
		return FileSystem.createHardlink(from.getAbsolutePath(), to.getAbsolutePath());
	}

	/**
	 * Publish the given root save files as the new snapshot of the slot.
	 * @param files relative names in the saves root (the isRelatedTo set)
	 */
	public static void pushSnapshot(String slotName, List<String> files) {
		File slotDir = FileSystem.getInternalStorageFile(slotName);
		File rootDir = slotDir.getParentFile();
		if (rootDir != null) {
			pushSnapshot(rootDir, slotDir, slotName, files);
		} else {
			// resolver cannot place the slot dir (headless sentinel paths) -
			// callers must use the explicit-root overload instead
			GLog.toFile("slotcopy: cannot resolve slot dir for %s - snapshot dropped", slotName);
		}
	}

	/**
	 * The testable core: explicit saves root. slotName is a single segment.
	 */
	static void pushSnapshot(File rootDir, String slotName, List<String> files) {
		pushSnapshot(rootDir, new File(rootDir, slotName), slotName, files);
	}

	private static void pushSnapshot(File rootDir, File slotDir, String slotName, List<String> files) {

		File swapDir = new File(rootDir, slotName + SWAP_SUFFIX);
		File oldDir = new File(rootDir, slotName + OLD_SUFFIX);

		FileSystem.deleteRecursive(swapDir);
		FileSystem.deleteRecursive(oldDir);

		// crash recovery: the previous swap died between the two moves
		if (!slotDir.exists() && oldDir.exists()) {
			FileSystem.atomicMove(oldDir.getAbsolutePath(), slotDir.getAbsolutePath());
		}

		boolean linked = buildSnapshotDir(rootDir, slotDir, swapDir, files, false);
		if (!linked) {
			buildSnapshotDir(rootDir, slotDir, swapDir, files, true);
		}

		// swap the directories in
		boolean swapped = true;
		if (slotDir.exists()) {
			swapped = FileSystem.atomicMove(slotDir.getAbsolutePath(), oldDir.getAbsolutePath());
		}
		if (swapped) {
			swapped = FileSystem.atomicMove(swapDir.getAbsolutePath(), slotDir.getAbsolutePath());
		}

		if (!swapped) {
			// dir moves refused (exotic fs) - the old per-file copy path
			FileSystem.deleteRecursive(swapDir);
			if (!slotDir.exists() && oldDir.exists()) {
				FileSystem.atomicMove(oldDir.getAbsolutePath(), slotDir.getAbsolutePath());
			}
			legacyCopyInto(slotDir, rootDir, files);
			return;
		}

		FileSystem.deleteRecursive(oldDir);
	}

	/**
	 * Materialize one slot file onto the root save path as a link (copy
	 * fallback). The temp file lives next to dst, never inside a slot dir.
	 */
	public static boolean pullFile(File src, File dst) {
		File tmp = new File(dst.getParentFile(), dst.getName() + SWAP_SUFFIX);
		tmp.delete();

		if (link(src, tmp) && FileSystem.atomicMove(tmp.getAbsolutePath(), dst.getAbsolutePath())) {
			return true;
		}
		tmp.delete();
		return copyFile(src, dst);
	}

	/**
	 * Replace any hardlinks inside dir with private copies - before an
	 * external writer (the Play Games snapshot unzip) truncates files in
	 * place, which would write through the links into shared root inodes.
	 */
	public static void dereferenceDir(File dir) {
		File[] files = dir.listFiles();
		if (files == null) {
			return;
		}
		for (File file : files) {
			if (file.isDirectory()) {
				dereferenceDir(file);
				continue;
			}
			File tmp = new File(file.getParentFile(), file.getName() + DEREF_SUFFIX);
			tmp.delete();
			if (copyFile(file, tmp)
					&& FileSystem.atomicMove(tmp.getAbsolutePath(), file.getAbsolutePath())) {
				continue;
			}
			tmp.delete();
		}
	}

	/**
	 * @param copyMode false: hardlink everything, report false on the first
	 *                 link failure. true: copy, with a stat-equal shortcut that
	 *                 re-links the unchanged file already in the slot.
	 */
	private static boolean buildSnapshotDir(File rootDir, File slotDir, File swapDir,
											List<String> files, boolean copyMode) {
		FileSystem.ensureDir(swapDir.getAbsolutePath());
		if (!swapDir.isDirectory()) {
			return false;
		}

		for (String name : files) {
			File src = new File(rootDir, name);
			if (!src.isFile()) {
				continue; // vanished since the caller listed the root
			}
			File dst = new File(swapDir, name);
			File dstParent = dst.getParentFile();
			if (dstParent != null && !dstParent.isDirectory()) {
				FileSystem.ensureDir(dstParent.getAbsolutePath());
			}

			boolean ok;
			if (!copyMode) {
				ok = link(src, dst);
			} else {
				ok = false;
				File prev = new File(slotDir, name);
				if (statEqual(src, prev)) {
					// unchanged since the last sweep - re-link the slot's own
					// bytes, zero data IO even on volumes without root links
					ok = link(prev, dst);
				}
				if (!ok) {
					ok = copyFile(src, dst);
				}
			}
			if (!ok) {
				return false;
			}
		}
		return true;
	}

	/**
	 * The old delete-then-copy sweep, for filesystems that refuse directory
	 * moves. Also drops slot files the caller's related-set no longer covers.
	 */
	private static void legacyCopyInto(File slotDir, File rootDir, List<String> files) {
		Set<String> keep = new HashSet<>(files);
		File[] stale = slotDir.listFiles();
		if (stale != null) {
			for (File file : stale) {
				if (!keep.contains(file.getName()) && !file.delete()) {
					GLog.toFile("Failed to delete stale slot file: %s", file.getName());
				}
			}
		}
		for (String name : files) {
			File src = new File(rootDir, name);
			if (src.isFile()) {
				FileSystem.copyFile(src.getAbsolutePath(), new File(slotDir, name).getAbsolutePath());
			}
		}
	}

	/**
	 * FileSystem.copyFile is void on most platforms - verify by result.
	 */
	private static boolean copyFile(File src, File dst) {
		try {
			FileSystem.copyFile(src.getAbsolutePath(), dst.getAbsolutePath());
		} catch (Exception ignored) {
			return false;
		}
		return dst.isFile() && dst.length() == src.length();
	}

	private static boolean statEqual(File a, File b) {
		if (!a.isFile() || !b.isFile()) {
			return false;
		}
		if (a.length() != b.length()) {
			return false;
		}
		// lastModified granularity can be coarse (FAT 2s, some Android fs 1s)
		return Math.abs(a.lastModified() - b.lastModified()) <= 1500;
	}
}
