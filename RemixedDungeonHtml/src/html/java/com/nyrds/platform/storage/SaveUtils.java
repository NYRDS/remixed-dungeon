package com.nyrds.platform.storage;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.util.ModdingBase;
import com.watabou.pixeldungeon.Bones;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.GamesInProgress;
import com.watabou.pixeldungeon.GamesInProgress.Info;
import com.watabou.pixeldungeon.Statistics;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.actors.hero.HeroClass;
import com.watabou.pixeldungeon.scenes.InterlevelScene;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.utils.Bundle;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class SaveUtils {

    private static final String AUTO_SAVE = "autoSave";

    // state as of the last destructive switch (slot load / new game) - the
    // Undo row restores it; gameOver purges it with the rest (bd 4g9v)
    private static final String PRE_LOAD = "preLoad";
    // one generation back: the state as of the PREVIOUS save - rescue falls
    // here when the newest save is corrupt (bd 0hkh)
    private static final String PREV_SAVE = "prevSave";

    // The html FileSystem (used by Dungeon/Badges/Library for the actual
    // save writes) does NOT prefix SAVES_PATH - game files live at the
    // storage root. Point the slot machinery there too, or it looks under
    // ./saves// where nothing is ever written. (Desktop FileSystem does
    // prepend SAVES_PATH, so this divergence is web-only.)
    static FileHandle local(String filename) {
        return Gdx.files.local(filename);
    }

    // TeaVM backend canonicalizes paths to /dir/name/ (leading AND trailing
    // slash) and TeaFileHandle.name() then returns "" - the desktop-style
    // name/path matching below never matched and the whole save-slot
    // machinery silently no-oped. Strip the slashes and match on that.
    static String fileName(FileHandle file) {
        return plain(file.path()).substring(plain(file.path()).lastIndexOf('/') + 1);
    }

    static String plain(String path) {
        String p = path;
        while (p.startsWith("/") && p.length() > 1) {
            p = p.substring(1);
        }
        while (p.endsWith("/") && p.length() > 1) {
            p = p.substring(0, p.length() - 1);
        }
        return p;
    }
    
    public static boolean saveGame(String fileName) {
        try {
            Dungeon.saveGame(fileName);
            return true;
        } catch (IOException e) {
            GLog.toFile("Failed to save game to " + fileName, e);
            return false;
        }
    }
    
    public static void loadGame(String slot, HeroClass heroClass) {
        GLog.toFile("Loading: class :%s slot: %s", heroClass.toString(), slot);
        // destructive switch: keep the abandoned run one undo away
        if (!slot.equals(getPreLoad())) {
            stashPreLoad(heroClass);
        }
        Dungeon.deleteGame(true);
        copyFromSaveSlot(slot, heroClass);

        InterlevelScene.Do(InterlevelScene.Mode.CONTINUE);

        Dungeon.heroClass = heroClass;
    }
    
    public static boolean loadGame(String fileName) {
        try {
            FileHandle file = local(fileName);
            if (!file.exists()) {
                return false;
            }
            
            // Use the existing Dungeon load mechanism
            Dungeon.loadGame();
            return true;
        } catch (Exception e) {
            GLog.toFile("Failed to load game from " + fileName, e);
            return false;
        }
    }
    
    public static Info slotInfo(String slot, HeroClass cl) {
        if(slotUsed(slot, cl)) {
            
            String localName = slot +"/"+ gameFile(cl);
            
            return GamesInProgress.checkFile(localName);
        }
        
        return null;
    }
    
    public static boolean slotUsed(String slot, HeroClass cl) {
        FileHandle[] slotFiles = local(slot).list();
        if (slotFiles == null) {
            return false;
        }

        for (FileHandle file : slotFiles) {
            if (fileName(file).endsWith(gameFile(cl))) {
                return true;
            }
        }

        return false;
    }

    public static boolean isRelatedTo(String path,HeroClass cl) {
        String p = plain(path);
        return ( p.endsWith(".dat") && hasClassTag(cl, p) ) || p.endsWith(gameFile(cl)) || p.endsWith(Bones.getBonesFile());
    }
    
    public static void copyAllClassesToSlot(String slot) {
        for(HeroClass hc: HeroClass.values()) {
            copySaveToSlot(slot,hc);
        }
    }
    
    public static void copyAllClassesFromSlot(String slot) {
        for(HeroClass hc: HeroClass.values()) {
            copyFromSaveSlot(slot,hc);
        }
    }
    
    public static void deleteGameAllClasses() {
        SaveIO.flush(3000); // pending writes must land before the purge, else they resurrect deleted saves
        for(HeroClass hc: HeroClass.values()) {
            deleteLevels(hc);
            deleteGameFile(hc);
        }
    }
    
    private static void copyFromSaveSlot(String slot, HeroClass heroClass) {
        FileHandle[] files = local(slot).list();

        if(files == null) {
            return;
        }

        for (FileHandle file : files) {
            String name = fileName(file);
            if (isRelatedTo(name, heroClass)) {

                // java.io.File-based SaveSlots is fake on web (bd i1l0) -
                // route through the FileHandle twin
                SaveSlotsHtml.pullFile(slot + '/' + name, name);
            }
        }
    }

    public static void deleteSaveFromSlot(String slot, HeroClass cl) {

        FileHandle slotDir = local(slot);

        FileHandle[] slotFiles = slotDir.list();

        if (slotFiles != null) {
            for (FileHandle file : slotFiles) {
                String name = fileName(file);
                if (isRelatedTo(name, cl)) {
                    if(!file.delete()) {
                        GLog.toFile("Failed to delete file: %s !", name);
                    }
                }
            }
        }
    }

    public static void copySaveToSlot(String slot, HeroClass cl) {
        List<String> files = new ArrayList<>();
        FileHandle[] handles = local("").list();

        if (handles != null) {
            for (FileHandle file : handles) {
                String name = fileName(file);
                if (isRelatedTo(name, cl)) {
                    files.add(name);
                }
            }
        }
        SaveSlotsHtml.pushSnapshot(slot, files);
    }
    
    public static boolean deleteGameFile(String fileName) {
        try {
            FileHandle file = local(fileName);
            return file.delete();
        } catch (Exception e) {
            GLog.toFile("Failed to delete game file " + fileName, e);
            return false;
        }
    }
    
    public static void deleteGameFile(HeroClass cl) {
        String gameFile = gameFile(cl);
        local("").child(gameFile).delete();
    }
    
    public static boolean deleteLevels(HeroClass cl) {
        FileHandle[] files = local("").list();

        if (files != null) {
            for (FileHandle file : files) {
                String path = plain(file.path());
                if (path.endsWith(".dat") && hasClassTag(cl, path)) {
                    file.delete();
                }
            }
        }
        return false;
    }
    
    static private boolean hasClassTag(HeroClass cl, String fname) {
        return fname.contains(cl.tag());
    }
    
    static public String gameFile(HeroClass cl) {
        return cl.tag()+".dat";
    }
    
    static public String modDataFile() {
        return "ModDataFor_"+ ModdingBase.activeMod() + ".dat";
    }
    
    static public String depthFileForSave(HeroClass heroClass, int levelDepth, String levelKind, String levelId) {
        return Utils.format(levelKind + "_" + levelId + "_" + _depthFile(heroClass), levelDepth);
    }
    
    private static String _depthFile(HeroClass cl) {
        return cl.tag()+"%d.dat";
    }
    
    public static boolean gameFileExists(String fileName) {
        try {
            FileHandle file = local(fileName);
            return file.exists();
        } catch (Exception e) {
            return false;
        }
    }
    
    public static String getAutoSave() {
        return getAutoSave(GameLoop.getDifficulty());
    }

    public static String getPreLoad() {
        return getPreLoad(GameLoop.getDifficulty());
    }

    public static String getPreLoad(int dif) {
        return buildSlotFromTag(PRE_LOAD, dif);
    }

    /**
     * Snapshot the live root saves into the preLoad slot (the Undo row).
     */
    public static void stashPreLoad(HeroClass cl) {
        List<String> files = new ArrayList<>();
        FileHandle[] handles = local("").list();
        if (handles != null) {
            for (FileHandle file : handles) {
                String name = fileName(file);
                if (isRelatedTo(name, cl)) {
                    files.add(name);
                }
            }
        }
        SaveSlotsHtml.pushSnapshot(getPreLoad(), files);
    }

    public static String getPrevSave() {
        return buildSlotFromTag(PREV_SAVE, GameLoop.getDifficulty());
    }

    public static String getAutoSave(int dif) {
        return buildSlotFromTag(AUTO_SAVE, dif);
    }

    static public String buildSlotFromTag(String tag, int difficulty)  {
        return ModdingBase.activeMod() + "_" + tag + "_" + difficulty;
    }
    
    public static void preview(Info info, Bundle bundle) {
        info.depth = bundle.getInt(Dungeon.DEPTH);
        if (info.depth == -1) {
            info.depth = bundle.getInt(Statistics.DEEPEST); // FIXME
        }

        Bundle heroBundle = bundle.getBundle(Dungeon.HERO);
        info.level = heroBundle.getInt(Char.LEVEL);
        info.difficulty  = heroBundle.getInt(Hero.DIFFICULTY);
    }
}