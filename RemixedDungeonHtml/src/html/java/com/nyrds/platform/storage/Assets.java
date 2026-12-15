package com.nyrds.platform.storage;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import java.util.HashSet;
import java.util.Set;

/**
 * HTML version of Assets
 */
public class Assets {

    public static FileHandle getFile(String asset) {
        return Gdx.files.internal(asset);
    }

    // paths listed in the shipped index.lst - every path the webapp serves,
    // regardless of whether its bytes reached the in-memory FS yet (bd nc4c:
    // deferred assets - sound/, non-en locales - exist on the server before
    // they are fetched)
    private static volatile Set<String> indexedPaths = null;

    /**
     * Loads the shipped path index. MUST be called once from the game thread
     * (Game.create) - TeaVM file reads are suspension points and die with
     * "suspension point reached from non-threading context" when invoked from
     * native JS contexts; exists() itself must stay suspension-free because
     * callers hit it from those contexts too (audio hooks, lua callbacks).
     */
    public static void initIndex() {
        Set<String> out = new HashSet<>();
        try {
            String text = Gdx.files.internal("index.lst").readString();
            for (String line : text.split("\n")) {
                line = line.trim();
                if (!line.isEmpty()) {
                    out.add(line);
                }
            }
        } catch (Exception e) {
            // index.lst is boot-preloaded; a failure leaves only the memory FS
        }
        indexedPaths = out;
    }

    public static boolean exists(String asset) {
        if (Gdx.files.internal(asset).exists()) {
            return true;
        }
        // not in the in-memory FS: check the preloaded path index so callers
        // (isSoundExists music selection, locale resolution, item script
        // probes) see deferred assets as present and take their async fetch
        // paths instead of treating them as absent. Pure set lookup - no IO
        // (see initIndex).
        Set<String> paths = indexedPaths;
        return paths != null && paths.contains(asset);
    }

    public static String getText(String asset) {
        return Gdx.files.internal(asset).readString();
    }
}
