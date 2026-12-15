package com.nyrds.platform.storage;

import com.github.xpenatan.gdx.backends.teavm.TeaFileHandle;
import com.github.xpenatan.gdx.backends.teavm.filesystem.FileData;
import com.github.xpenatan.gdx.backends.teavm.filesystem.MemoryFileStorage;
import com.nyrds.platform.EventCollector;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.Set;
import org.teavm.jso.JSBody;
import org.teavm.jso.JSFunctor;
import org.teavm.jso.JSObject;
import org.teavm.jso.browser.Storage;

/**
 * MemoryFileStorage mirrored into window.localStorage AND IndexedDB (bd 827).
 *
 * The TeaVM backend's local file storage is a plain in-memory map - reads
 * always come from memory; every insert/remove is mirrored to two durable
 * stores:
 *
 *  - localStorage ("rdg_file_" + path keys, base64 values): the synchronous
 *    boot-restore store. Fast, but small (~5MB per origin) and iOS Safari's
 *    ITP purges it after 7 days without user interaction.
 *  - IndexedDB (window.__rdIdb helper in index.html, "remixed-dungeon-files"
 *    store): the durable shadow copy - hundreds of MB, only evicted in
 *    private mode, survives ITP once the app is installed as a PWA.
 *
 * Boot sequence: sync-restore from localStorage (immediate functionality),
 * then one async getAll from IndexedDB merges back anything localStorage
 * lost (eviction, quota), guarded by the session-writes set (paths the game
 * already wrote this session are never overwritten by the merge). If IDB
 * comes back empty, the localStorage vault is imported into it once, so the
 * durable mirror starts populated for existing players.
 *
 * Listing goes through {@link #knownPaths}, tracked at every hook point
 * (the backend routes all mutations - write/append/delete/deleteDirectory/
 * rename/mkdirs - through the putFile/removeFile hooks with already-
 * normalized paths). localStorage keys alone are NOT the complete picture
 * once the IDB merge has restored entries that LS eviction dropped.
 */
public class PersistedFileStorage extends MemoryFileStorage {

	private static final String KEY_PREFIX = "rdg_file_";
	private static final String DIR_MARKER = "\u0000D";

	private final Storage storage;
	private boolean loading;
	private boolean quotaLogged;

	/** Every path present in the memory map, including directory entries. */
	private final Set<String> knownPaths = new LinkedHashSet<>();

	/** Paths mutated this session - the IDB restore-merge must not overwrite them. */
	private final Set<String> sessionWrites = new LinkedHashSet<>();

	/** Set once the async IDB merge finished (for the ?debug=1 overlay). */
	private static volatile boolean idbMergeDone;
	private static volatile int idbMergedEntries;
	private static volatile int idbHealedEntries;
	private static volatile int idbImportedEntries;

	private static PersistedFileStorage liveInstance;

	public PersistedFileStorage() {
		liveInstance = this;
		Storage s = null;
		try {
			s = Storage.getLocalStorage();
		} catch (Exception e) {
			EventCollector.logException(e, "localStorage unavailable");
		}
		storage = s;
		if (storage != null) {
			loading = true;
			try {
				restoreAll();
			} finally {
				loading = false;
			}
		}
		kickIdbMerge();
	}

	private void restoreAll() {
		try {
			for (int i = storage.getLength() - 1; i >= 0; i--) {
				String key = storage.key(i);
				if (key == null || !key.startsWith(KEY_PREFIX)) {
					continue;
				}
				String path = key.substring(KEY_PREFIX.length());
				String value = storage.getItem(key);
				if (value == null) {
					continue;
				}
				if (value.equals(DIR_MARKER)) {
					putFolderInternal(path);
				} else {
					putFileInternal(path, Base64.getDecoder().decode(value));
				}
				knownPaths.add(path);
			}
		} catch (Exception e) {
			EventCollector.logException(e, "restore saved files");
		}
	}

	// --- IndexedDB bridge (helper lives in index.html: window.__rdIdb) ---

	@JSFunctor
	public interface IdbEntriesCallback extends JSObject {
		void invoke(String entries);
	}

	/**
	 * Pull every stored entry as one "path\tvalue\n..." string (values are
	 * base64 or the dir marker - neither contains \t or \n). Empty string on
	 * failure or an empty store (indistinguishable: both trigger the legacy
	 * import, and failed writes surface in the page's __rdIdb stats).
	 */
	@JSBody(params = "cb", script =
			"if (!window.__rdIdb) { cb(''); return; }"
			+ "window.__rdIdb.getAll().then(function(r) {"
			+ "  var keys = r.keys, vals = r.vals, out = [];"
			+ "  for (var i = 0; i < keys.length; i++) {"
			+ "    out.push(keys[i] + '\\t' + vals[i]);"
			+ "  }"
			+ "  cb(out.join('\\n'));"
			+ "}, function(e) {"
			+ "  console.error('rdIdb getAll failed: ' + e);"
			+ "  cb('');"
			+ "})")
	private static native void jsIdbGetAll(IdbEntriesCallback cb);

	@JSBody(params = {"path", "value"}, script =
			"if (window.__rdIdb) { window.__rdIdb.set(path, value); }")
	private static native void jsIdbSet(String path, String value);

	@JSBody(params = "path", script =
			"if (window.__rdIdb) { window.__rdIdb.del(path); }")
	private static native void jsIdbDel(String path);

	private void kickIdbMerge() {
		try {
			// loading=true while ingesting IDB data: putFileInternal routes
			// through the putFile hook, which would otherwise re-mirror every
			// merged entry back to LS+IDB (the merge heals LS explicitly)
			loading = true;
			jsIdbGetAll(this::mergeIdbEntries);
		} catch (Exception e) {
			loading = false;
			EventCollector.logException(e, "idb merge kick");
		}
	}

	private void mergeIdbEntries(String entries) {
		try {
			if (entries == null || entries.isEmpty()) {
				importLegacyToIdb();
				return;
			}
			int merged = 0, healed = 0;
			for (String line : entries.split("\n")) {
				int tab = line.indexOf('\t');
				if (tab <= 0) {
					continue;
				}
				String path = line.substring(0, tab);
				String value = line.substring(tab + 1);
				if (sessionWrites.contains(path) || containsKeyInternal(path)) {
					continue; // game wrote a newer value, or LS already restored it
				}
				if (DIR_MARKER.equals(value)) {
					putFolderInternal(path);
				} else {
					putFileInternal(path, Base64.getDecoder().decode(value));
				}
				knownPaths.add(path);
				merged++;
				// heal localStorage from IDB (it lost this entry to eviction/quota)
				if (storage != null && storage.getItem(KEY_PREFIX + path) == null) {
					try {
						storage.setItem(KEY_PREFIX + path, value);
						healed++;
					} catch (Exception e) {
						// LS may still be over quota - IDB keeps the data
					}
				}
			}
			idbMergedEntries = merged;
			idbHealedEntries = healed;
			if (merged > 0 || healed > 0) {
				EventCollector.logEvent("idb_restore", "merged=" + merged, "healed=" + healed);
			}
		} catch (Exception e) {
			EventCollector.logException(e, "idb merge");
		} finally {
			loading = false;
			idbMergeDone = true;
		}
	}

	/**
	 * First run against an empty IDB: push the whole localStorage vault into
	 * the durable mirror so existing players are covered from now on.
	 */
	private void importLegacyToIdb() {
		if (storage == null) {
			return;
		}
		int n = 0;
		try {
			for (int i = storage.getLength() - 1; i >= 0; i--) {
				String key = storage.key(i);
				if (key == null || !key.startsWith(KEY_PREFIX)) {
					continue;
				}
				String value = storage.getItem(key);
				if (value == null) {
					continue;
				}
				jsIdbSet(key.substring(KEY_PREFIX.length()), value);
				n++;
			}
		} catch (Exception e) {
			EventCollector.logException(e, "idb legacy import");
		}
		idbImportedEntries = n;
		if (n > 0) {
			EventCollector.logEvent("idb_legacy_import", "entries=" + n);
		}
	}

	// --- mutation hooks: memory map (super) + localStorage + IndexedDB ---

	@Override
	protected void putFile(String path, FileData data) {
		super.putFile(path, data);
		if (loading) {
			return;
		}
		knownPaths.add(path);
		sessionWrites.add(path);
		String value = data.isDirectory()
				? DIR_MARKER
				: Base64.getEncoder().encodeToString(data.getBytes());
		if (storage != null) {
			try {
				storage.setItem(KEY_PREFIX + path, value);
			} catch (Exception e) {
				// quota errors repeat on every subsequent write - log once
				if (!quotaLogged) {
					quotaLogged = true;
					EventCollector.logException(e, "persisting " + path);
					EventCollector.logEvent("localStorage_quota_exceeded");
				}
			}
		}
		jsIdbSet(path, value);
	}

	@Override
	protected void removeFile(String path) {
		super.removeFile(path);
		if (loading) {
			return;
		}
		// drop the subtree from the tracking set (dir deletes remove the
		// marker; children were removed by their own removeFile calls)
		knownPaths.remove(path);
		String dirPrefix = path.endsWith("/") ? path : path + "/";
		knownPaths.removeIf(p -> p.startsWith(dirPrefix));
		sessionWrites.add(path);
		if (storage != null) {
			storage.removeItem(KEY_PREFIX + path);
		}
		jsIdbDel(path);
	}

	// --- debug overlay state (?debug=1) ---

	public static boolean idbMergeDone() {
		return idbMergeDone;
	}

	public static String idbStats() {
		return "merged=" + idbMergedEntries + " healed=" + idbHealedEntries
				+ " imported=" + idbImportedEntries
				+ " entries=" + (liveInstance != null ? liveInstance.knownPaths.size() : 0);
	}

	/**
	 * The backend's own listing walks every entry's TeaFileHandle.parent(),
	 * but with canonical /dir/name/ paths parent("/dir/name/") is the entry
	 * itself - so list() returns nothing and the whole save-slot machinery
	 * (autosave copies, GamesInProgress, slot deletes) sees an empty vault.
	 * List direct children straight from the tracked paths instead.
	 * Results are relative-ish paths ("name" under root, "dir/name" under
	 * "/"), matching what FileDB.list feeds back into new file handles.
	 */
	@Override
	protected String[] paths(TeaFileHandle handle) {
		Set<String> out = new LinkedHashSet<>();
		String base = fixPath(handle.path());
		collectChildren(out, base, knownPaths);
		if (storage != null) {
			// boot gap: between the sync LS restore and the IDB merge the LS
			// keys are the same picture knownPaths already holds, but keep the
			// scan so a hook race can never leave an entry unlisted
			for (int i = storage.getLength() - 1; i >= 0; i--) {
				String key = storage.key(i);
				if (key == null || !key.startsWith(KEY_PREFIX)) {
					continue;
				}
				collectChild(out, base, key.substring(KEY_PREFIX.length()));
			}
		}
		return out.toArray(new String[0]);
	}

	private static void collectChildren(Set<String> out, String base, Set<String> paths) {
		for (String path : paths) {
			collectChild(out, base, path);
		}
	}

	private static void collectChild(Set<String> out, String base, String path) {
		if (!path.startsWith(base) || path.equals(base)) {
			return;
		}
		String rel = path.substring(base.length());
		if (rel.endsWith("/")) {
			rel = rel.substring(0, rel.length() - 1);
		}
		if (rel.isEmpty() || rel.contains("/")) {
			return; // direct children only
		}
		out.add(base.equals("/") ? rel : base.substring(1) + rel);
	}
}
