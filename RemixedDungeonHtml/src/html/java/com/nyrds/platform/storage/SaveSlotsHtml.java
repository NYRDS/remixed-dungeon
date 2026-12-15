package com.nyrds.platform.storage;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import com.watabou.pixeldungeon.utils.GLog;
import java.util.List;

/**
 * Web twin of SaveSlots (bd i1l0): the desktop slot machinery is
 * java.io.File-based and the TeaVM File facade is fake (exists()=false,
 * list()=null), so snapshots never materialized. This twin drives the same
 * swap protocol through FileHandles on the persisted memory FS
 * (PersistedFileStorage mirrors everything to localStorage + IndexedDB).
 *
 * Differences from the desktop twin, both fine on the web:
 *  - no hardlinks - everything is a copy (FileSystem.createHardlink is a
 *    stub that already reports false there);
 *  - "atomic" dir moves are copy+delete under the hood (the memory FS has
 *    no rename) - the swap protocol still holds: a page kill between the
 *    two swaps leaves slot missing + slot.old present, and the next push
 *    recovers it exactly like the desktop path does. A kill mid-swap-copy
 *    can leave a torn slot (impossible to avoid without an atomic rename);
 *    root saves are untouched and the next push rebuilds the snapshot.
 */
public class SaveSlotsHtml {

	private static final String SWAP_SUFFIX = ".swp";
	private static final String OLD_SUFFIX = ".old";

	private static FileHandle local(String path) {
		return Gdx.files.local(path);
	}

	/**
	 * Publish the given root save files as the new snapshot of the slot.
	 * @param files relative names in the saves root (the isRelatedTo set)
	 */
	public static void pushSnapshot(String slotName, List<String> files) {
		try {
			FileHandle slotDir = local(slotName);
			FileHandle swapDir = local(slotName + SWAP_SUFFIX);
			FileHandle oldDir = local(slotName + OLD_SUFFIX);

			deleteDir(swapDir);
			deleteDir(oldDir);

			// crash recovery: the previous swap died between the two swaps
			if (!slotDir.exists() && oldDir.exists()) {
				moveDir(oldDir, slotDir);
			}

			buildSnapshot(slotDir, swapDir, files);

			if (slotDir.exists()) {
				moveDir(slotDir, oldDir);
			}
			moveDir(swapDir, slotDir);

			deleteDir(oldDir);
		} catch (Exception e) {
			GLog.toFile("slotcopy: html pushSnapshot %s failed: %s", slotName, e);
		}
	}

	/**
	 * Materialize one slot file onto the root save path (replace-by-rename
	 * semantics via the .swp temp, mirroring the desktop pullFile).
	 */
	public static boolean pullFile(String srcPath, String dstPath) {
		try {
			FileHandle src = local(srcPath);
			if (!src.exists() || src.isDirectory()) {
				return false;
			}
			FileHandle dst = local(dstPath);
			FileHandle tmp = local(dstPath + SWAP_SUFFIX);
			deleteDir(tmp);

			// explicit copy chain - TeaFileHandle.moveTo delegates to storage
			// rename with its own (less predictable) file/dir handling
			src.copyTo(tmp);
			if (!tmp.exists() || tmp.length() != src.length()) {
				deleteDir(tmp);
				return false;
			}
			deleteDir(dst);
			tmp.copyTo(dst);
			deleteDir(tmp);
			return dst.exists();
		} catch (Exception e) {
			GLog.toFile("slotcopy: html pullFile %s -> %s failed: %s", srcPath, dstPath, e);
			return false;
		}
	}

	private static void buildSnapshot(FileHandle slotDir, FileHandle swapDir, List<String> files) {
		swapDir.mkdirs();
		for (String name : files) {
			FileHandle src = local(name);
			if (!src.exists() || src.isDirectory()) {
				continue; // vanished since the caller listed the root
			}
			FileHandle dst = swapDir.child(name);
			FileHandle dstParent = dst.parent();
			if (!dstParent.exists()) {
				dstParent.mkdirs();
			}
			src.copyTo(dst);
		}
	}

	/**
	 * Move a directory on the memory FS: recursive copy + delete. "Atomic"
	 * only in the protocol sense described in the class doc.
	 */
	private static void moveDir(FileHandle from, FileHandle to) {
		deleteDir(to);
		copyContents(from, to);
		deleteDir(from);
	}

	/**
	 * Copy one directory's CONTENTS into an existing target dir. TeaFileHandle
	 * copyTo cannot be used for this: its directory branch copies the source
	 * dir INTO dst.child(name()) when dst exists as a directory (observed:
	 * slot ended up as slot/swap.swp/file.dat), unlike libGDX's documented
	 * copy-contents semantics.
	 */
	private static void copyContents(FileHandle fromDir, FileHandle toDir) {
		toDir.mkdirs();
		for (FileHandle child : fromDir.list()) {
			FileHandle dst = toDir.child(SaveUtils.fileName(child));
			if (child.isDirectory()) {
				copyContents(child, dst);
			} else {
				child.copyTo(dst);
			}
		}
	}

	private static void deleteDir(FileHandle dir) {
		try {
			if (!dir.exists()) {
				return;
			}
			if (!dir.delete()) {
				// the TeaVM memory FS refuses plain delete() on directories
				// (returns false silently) - only deleteDirectory() removes
				// them (marker + direct children)
				dir.deleteDirectory();
			}
		} catch (Exception e) {
			GLog.toFile("slotcopy: html delete %s failed: %s", dir, e);
		}
	}
}
