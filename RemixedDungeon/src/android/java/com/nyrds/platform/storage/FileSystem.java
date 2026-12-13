package com.nyrds.platform.storage;

import android.content.Context;
import android.system.Os;
import com.nyrds.platform.app.RemixedDungeonApp;
import com.nyrds.platform.game.Game;
import com.nyrds.util.ModError;
import com.watabou.pixeldungeon.utils.GLog;
import java.io.File;
import java.io.FileFilter;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import lombok.SneakyThrows;
import org.jetbrains.annotations.NotNull;

public class FileSystem {

    static public @NotNull File getInternalStorageFile(String fileName) {
        File storageDir = getContext().getFilesDir();
        return new File(storageDir, fileName);
    }

    static public String getUserDataPath(String subPath) {
        return new File(getContext().getFilesDir(), subPath).getAbsolutePath();
    }

    static public String[] listInternalStorage() {
        File storageDir = getContext().getFilesDir();
        return storageDir.list();
    }

    @NotNull
    static public File[] listExternalStorage() {

        File storageDir = getExternalStorageFile(".");
        File[] ret = storageDir.listFiles();
        if (ret != null) {
            return ret;
        }

        return new File[0];
    }

    static public OutputStream getOutputStream(String filename) throws FileNotFoundException {
        File dir = new File(filename).getParentFile();
        if (dir != null && !dir.exists()) {
            dir.mkdirs();
        }

        return new FileOutputStream(FileSystem.getInternalStorageFile(filename));
    }

    /**
     * Save bytes to disk via temp file + rename inside the saves dir, so a crash
     * mid-write never replaces a good save with a truncated one (SaveIO phase C).
     */
	static public void writeSaveFileAtomic(String fileName, byte[] data) throws IOException {
		File dst = FileSystem.getInternalStorageFile(fileName);
		File parent = dst.getParentFile();
		if (parent != null && !parent.exists()) {
			parent.mkdirs();
		}
		File tmp = new File(parent, fileName + ".tmp");
		try (OutputStream out = new FileOutputStream(tmp)) {
			out.write(data);
			out.flush();
		}
		if (!atomicMove(tmp.getAbsolutePath(), dst.getAbsolutePath())) {
			// cross-device rename can fail - fall back to copy+delete
			copyFile(tmp.getAbsolutePath(), dst.getAbsolutePath());
			tmp.delete();
		}
	}

	/**
	 * Hardlink from -> to, same filesystem only. Pure metadata op: no data IO.
	 * False when unsupported or failed (EEXIST/EXDEV/EPERM/...) - callers fall
	 * back to copy.
	 */
	static public boolean createHardlink(String from, String to) {
		try {
			Os.link(from, to);
			return true;
		} catch (Exception ignored) {
			return false;
		}
	}

	/**
	 * Rename with replace semantics - POSIX rename replaces the destination
	 * atomically, unlike File.renameTo on some platforms.
	 */
	static public boolean atomicMove(String from, String to) {
		try {
			Os.rename(from, to);
			return true;
		} catch (Exception ignored) {
			return false;
		}
	}

    static public InputStream getInputStream(String filename) throws FileNotFoundException {
        return new FileInputStream(FileSystem.getInternalStorageFile(filename));
    }

    static public String getInternalStorageFileName(String fileName) {
        return getInternalStorageFile(fileName).getAbsolutePath();
    }

    static public File getExternalStorageFile(String fileName) {
        File storageDir = getContext().getExternalFilesDir(null);
        return new File(storageDir, fileName);
    }

    static public String getExternalStorageFileName(String fname) {
        return getExternalStorageFile(fname).getAbsolutePath();
    }

    static public File getFile(String fname) {
        return getInternalStorageFile(fname);
    }

    static public void deleteRecursive(File fileOrDirectory) {
        if (fileOrDirectory.isDirectory())
            for (File child : fileOrDirectory.listFiles())
                deleteRecursive(child);

        fileOrDirectory.delete();
    }

    @SneakyThrows
    static public void copyStream(InputStream in, OutputStream out) {
        byte[] buffer = new byte[4096];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        in.close();

        out.flush();
        out.close();
    }

    @SneakyThrows
    static public void copyFile(String inputFile, OutputStream out) {
        InputStream in = new FileInputStream(inputFile);
        copyStream(in, out);
    }

    @SneakyThrows
    static public void copyFile(String inputFile, String outputFile) {
        File dir = new File(outputFile).getParentFile();
        if (!dir.exists()) {
            dir.mkdirs();
        }

        copyFile(inputFile, new FileOutputStream(outputFile));
    }

    public static Map<String, Long> getFileTimestampMap(File directory, String pathPrefix) {
        Map<String, Long> ret = new HashMap<>();
        if (directory.isDirectory()) {
            for (File file : directory.listFiles()) {
                if (file.isDirectory()) {
                    ret.putAll(getFileTimestampMap(file, pathPrefix + file.getName() + File.separator));
                } else {
                    ret.put(pathPrefix + file.getName(), file.lastModified());
                }
            }
        }
        return ret;
    }

    public static void zipFolderTo(OutputStream out, File srcFolder, int depth, FileFilter filter) throws IOException {
        ZipOutputStream zip = new ZipOutputStream(out);
        addFolderToZip(srcFolder, srcFolder, depth, zip, filter);

        zip.flush();
        zip.close();
    }

    private static void addFolderToZip(File rootFolder, File srcFolder, int depth,
                                       ZipOutputStream zip, FileFilter filter) throws IOException {
        GLog.debug("dir=" + srcFolder.getAbsolutePath());
        var filesList = srcFolder.listFiles(filter);
        if (filesList == null || filesList.length == 0) {
            Game.toast("Trying to zip something strange");
            return;
        }

        for (File file : srcFolder.listFiles(filter)) {
            GLog.debug("file=" + file.getAbsolutePath());
            if (file.isFile()) {
                addFileToZip(rootFolder, file, zip);
                continue;
            }

            if (depth > 0 && file.isDirectory()) {
                //zip.putNextEntry(new ZipEntry(getRelativePath(file, rootFolder)));
                addFolderToZip(rootFolder, file, depth - 1, zip, filter);
                //zip.closeEntry();
            }
        }
    }

    private static void addFileToZip(File rootFolder, File file, ZipOutputStream zip) throws IOException {
        byte[] buf = new byte[4096];
        int len;
        try (FileInputStream in = new FileInputStream(file)) {
            GLog.debug("relpath=" + getRelativePath(file, rootFolder));
            zip.putNextEntry(new ZipEntry(getRelativePath(file, rootFolder)));
            while ((len = in.read(buf)) > 0) {
                zip.write(buf, 0, len);
            }
            zip.closeEntry();
        }
    }

    public static String getRelativePath(File file, File folder) {
        String filePath = file.getAbsolutePath();
        String folderPath = folder.getAbsolutePath();
        if (filePath.startsWith(folderPath)) {
            return filePath.substring(folderPath.length() + 1);
        } else {
            return null;
        }
    }

    static Context getContext() {
        return RemixedDungeonApp.getContext();
    }

    public static void ensureDir(String dir) {
        File f = new File(dir);

        if (f.exists() && f.isDirectory()) {
            return;
        }

        if (f.exists() && !f.delete()) {
            throw new ModError("Can't cleanup:" + dir);
        }

        if (!f.mkdirs()) {
            throw new ModError("Can't create directory:" + dir);
        }
    }


}
