
package com.watabou.pixeldungeon;

import com.nyrds.platform.storage.FileSystem;
import com.nyrds.platform.storage.SaveUtils;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.actors.hero.HeroClass;
import java.io.File;
import java.util.HashMap;
import java.util.Map;
import lombok.val;

public class GamesInProgress {

	private static final Map<HeroClass, Info> state = new HashMap<>();

	// slot preview cache (bd 0hkh): the picker used to parse every slot game
	// file fully on each window open, ~20 gzip+bundle reads on the game thread.
	// Keyed on content identity (path+mtime+size), so a save invalidates its
	// own entry; missing/broken states are cached too - they are stable until
	// the file changes.
	private static final Map<String, Cached> fileCache = new HashMap<>();

	public static Info checkFile(String file) {
		return statFile(file).info;
	}

	/**
	 * The file exists but is not a readable save bundle - the picker offers
	 * delete on such slots instead of showing them as empty.
	 */
	public static boolean fileBroken(String file) {
		return statFile(file).broken;
	}

	private static Cached statFile(String file) {
		File f = FileSystem.getInternalStorageFile(file);
		// headless resolves unknown names to a parentless sentinel - its stat
		// cannot be trusted, there the parse runs uncached exactly as before
		boolean resolvable = f.getParentFile() != null;
		boolean exists = resolvable && f.isFile();
		String key = file + "|" + exists + "|" + f.lastModified() + "|" + f.length();

		synchronized (fileCache) {
			if (resolvable) {
				Cached cached = fileCache.get(key);
				if (cached != null) {
					return cached;
				}
			}

			Cached ret = new Cached();
			try {
				val bundle = Dungeon.gameBundle(file);
				if (bundle.isPresent()) {
					// Bundle.read never throws - unparseable data falls back
					// to an EMPTY bundle. A real save always carries the hero
					// node, so its absence on a non-empty file = broken.
					if (bundle.get().contains(Dungeon.HERO)) {
						Info info = new Info();
						SaveUtils.preview(info, bundle.get());
						if (exists) {
							info.timestamp = f.lastModified();
						}
						ret.info = info;
					} else {
						ret.broken = true;
					}
				}
			} catch (Exception e) {
				// read error mid-stream (FNFE is caught inside gameBundle)
				ret.broken = true;
			}

			if (resolvable) {
				fileCache.put(key, ret);
			}
			return ret;
		}
	}

	private static final class Cached {
		Info info;
		boolean broken;
	}

	public static Info check( HeroClass cl ) {

		if (state.containsKey( cl )) {
			return state.get( cl );
		} else {
			Info info = checkFile(SaveUtils.gameFile( cl ));
			state.put( cl, info );
			return info;
		}
	}

	public static void set(Hero hero, int depth) {
		Info info = new Info();
		info.depth = depth;
		info.level = hero.lvl();
		info.difficulty = hero.getDifficulty();
		state.put( hero.getHeroClass(), info );
	}

	public static void delete( HeroClass cl ) {
		state.remove( cl);
	}

	public static class Info {
		public int depth;
		public int level;
		public int difficulty;
		// mtime of the save file the info came from (0 for live state)
		public long timestamp;
	}
}
