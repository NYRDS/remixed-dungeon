package com.nyrds.util;

import com.nyrds.pixeldungeon.utils.ModDesc;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.storage.FileSystem;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Utils;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;



public class Unzip {

	private static final int    BUFFER_SIZE = 16384;

	static public ModDesc inspectMod(InputStream fin) {
		ModDesc ret = new ModDesc();
		ret.name = Utils.EMPTY_STRING;

		try {
			ZipInputStream zin = new ZipInputStream(fin);
			ZipEntry ze;

			while ((ze = zin.getNextEntry()) != null) {

				if (ze.isDirectory() && ret.installDir.isEmpty()) {
					ret.installDir = ze.getName().replace("/","");
				} else {
					if(ze.getName().contains("version.json")) {
						var modVersion = JsonHelper.readJsonFromStream(zin, ze.getName());
						ModDesc.fromJson(ret, modVersion);
					}
					zin.closeEntry();
				}

			}
			zin.close();
		} catch (Exception e) {
			EventCollector.logException(e);
			return ret;
		}

		return ret;
	}

	static public boolean unzipStream(InputStream fin, String tgtDir, @Nullable UnzipStateListener listener) {
		FileSystem.ensureDir(tgtDir);
		try {
			ZipInputStream zin = new ZipInputStream(fin);
			ZipEntry ze;

			byte[] data = new byte[BUFFER_SIZE];

			int entriesProcessed = 0;

			while ((ze = zin.getNextEntry()) != null) {
				entriesProcessed = entriesProcessed + 1;
				if(listener!=null) {
					listener.UnzipProgress(entriesProcessed);
				}

				GLog.debug( "Unzipping " + ze.getName());

				String exPath = sanitizeExtractPath(tgtDir, ze);

				if (ze.isDirectory()) {
					FileSystem.ensureDir(exPath);
				} else {
					// entry-at-a-time atomic replace (bd ibmi): a crash
					// mid-extract never leaves a half-written file, and a
					// hardlinked target (Play Games slot restore) is renamed
					// over instead of truncated through the shared inode
					File exFile = new File(exPath);
					File exParent = exFile.getParentFile();
					// not all zips carry directory entries before their files
					if (exParent != null && !exParent.isDirectory()) {
						FileSystem.ensureDir(exParent.getAbsolutePath());
					}
					File tmp = new File(exPath + ".uzp");
					boolean written = false;
					try (FileOutputStream fout = new FileOutputStream(tmp)) {
						int bytesRead;
						while ((bytesRead = zin.read(data)) != -1) {
							fout.write(data, 0, bytesRead);
						}
						written = true;
					} finally {
						if (!written) {
							tmp.delete();
						}
					}
					if (!FileSystem.atomicMove(tmp.getAbsolutePath(), exPath)) {
						// no atomic replace on this platform - old in-place copy
						FileSystem.copyFile(tmp.getAbsolutePath(), exPath);
						tmp.delete();
					}
				}
				Thread.yield();
			}
			zin.close();

			if(listener!=null) {
				listener.UnzipComplete(true);
			}

		} catch (Exception e) {
			EventCollector.logException(e);
			if(listener!=null) {
				listener.UnzipComplete(false);
			}
			return false;
		}

		return true;
	}

	@NotNull
	public static String sanitizeExtractPath(String tgtDir, ZipEntry ze) {
		try {
			// canonical paths, not the literal string: getAbsolutePath keeps
			// "..", so a plain startsWith(tgtDir) let "../x" through (the
			// literal still begins with tgtDir) and extracted outside the dir.
			// String comparison, not java.nio.file.Path - the TeaVM classlib
			// has no File.toPath()
			File exFile = new File(tgtDir, ze.getName()).getCanonicalFile();
			File baseDir = new File(tgtDir).getCanonicalFile();
			String base = baseDir.getPath();
			String exPath = exFile.getPath();
			if(!exPath.equals(base) && !exPath.startsWith(base + File.separator)) {
				throw new ModError("Zip traversal attack attempt: " + exFile);
			}
			return exFile.getAbsolutePath();
		} catch (ModError e) {
			throw e;
		} catch (Exception e) {
			throw new ModError("Zip entry path error: " + ze.getName());
		}
	}

	static public boolean unzip(String zipFile, String tgtDir, @Nullable UnzipStateListener listener) {
		try {
			return unzipStream(new FileInputStream(zipFile), tgtDir, listener);
		} catch (FileNotFoundException e) {
			return false;
		}
	}
}