package com.nyrds.platform.app;

import com.nyrds.lua.LuaEngine;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.mobs.common.MobFactory;
import com.nyrds.pixeldungeon.utils.ModDesc;
import com.nyrds.platform.game.RemixedDungeon;
import com.nyrds.platform.storage.FileSystem;
import com.nyrds.platform.storage.SaveUtils;
import com.nyrds.util.JsonHelper;
import com.nyrds.util.ModdingBase;
import com.nyrds.util.ModdingMode;
import com.nyrds.util.Mods;
import com.nyrds.util.Util;
import com.watabou.pixeldungeon.DungeonTilemap;
import com.watabou.pixeldungeon.levels.Terrain;
import com.watabou.pixeldungeon.utils.GLog;
import fi.iki.elonen.NanoHTTPD;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Mod-scoped API for the built-in mod editor web app.
 *
 * The legacy save endpoints (/api/save-json and friends) write into the
 * ACTIVE mod only - an editor must target any installed mod, so every
 * handler here is scoped by an explicit mod dir under the storage root.
 * Guards mirror BaseWebServer: safe relative paths, absolute containment,
 * main Remixed mod read-only unless the platform allows dev writes.
 */
public class ModEditorEndpoints {

    private static final String PREFIX = "/api/mods/";

    // files copied verbatim from assets on /api/mods/create; version.json is
    // generated from the create payload instead, so it is not listed here
    private static final String[] TEMPLATE_FILES = {
        "mobsDesc/ExampleMob.json",
        "levelsDesc/Dungeon.json",
        "levelsDesc/Start.json",
        "strings_en.json",
    };

    private static final String TEMPLATE_DIR = "mod_editor_template";

    // caveman: NEW mod dirs become file names and zip entry roots - keep the
    // charset tight, no dots (kills ".."), no separators, no spaces
    private static boolean isValidModName(String name) {
        return name != null && !name.isEmpty() && name.length() <= 64
            && name.matches("[A-Za-z0-9_-]+")
            && !name.equals(ModdingBase.REMIXED)
            && !name.equals("tmp");
    }

    // an INSTALLED mod dir, addressed by its real on-disk name. Downloaded
    // mods unzip to whatever the packager named the root dir ("Remixed RPG",
    // "D.U.N.G.E.O.N") - the game lists and runs those, so the editor must
    // too. Accept any single path segment (no separators, no "..", no
    // absolute names) that resolves to a dir inside the storage root;
    // traversal is already dead here, containment is the belt-and-braces.
    private static boolean isInstalledModDir(String name) {
        if (name == null || name.isEmpty() || name.length() > 64
            || name.equals("..") || name.equals(".")
            || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0
            || name.indexOf('\0') >= 0
            || new File(name).isAbsolute()) {
            return false;
        }
        File dir = modDir(name);
        return containedInMod(dir) && dir.isDirectory();
    }

    private static NanoHTTPD.Response ok(JSONObject body) {
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
            body.toString());
    }

    private static NanoHTTPD.Response err(NanoHTTPD.Response.IStatus status, String message) {
        try {
            JSONObject body = new JSONObject();
            body.put("error", message);
            return NanoHTTPD.newFixedLengthResponse(status, "application/json", body.toString());
        } catch (JSONException e) {
            return NanoHTTPD.newFixedLengthResponse(status, "application/json",
                "{\"error\":\"failed to build error response\"}");
        }
    }

    private static File modDir(String modName) {
        return FileSystem.getExternalStorageFile(modName);
    }

    private static boolean modExists(String modName) {
        File dir = modDir(modName);
        return dir.exists() && dir.isDirectory();
    }

    // the built-in Remixed mod is content, not a user mod - dev platforms
    // may opt in via canWriteMainMod (same gate as sprite saves)
    private static boolean writableMod(String modName) {
        return !modName.equals(ModdingMode.REMIXED) || BaseWebServer.instance.canWriteMainMod();
    }

    // every mod-relative write target passes through here
    private static File modFile(String modName, String path) {
        return FileSystem.getExternalStorageFile(modName + "/" + path);
    }

    private static boolean containedInMod(File file) {
        return BaseWebServer.isInsideStorageRootAbs(file);
    }

    // ------------------------------------------------------------------
    // GET endpoints - registered in the BaseWebServer exact-match map
    // ------------------------------------------------------------------

    public static NanoHTTPD.Response handleModsList(NanoHTTPD.IHTTPSession session) {
        try {
            String active = ModdingMode.activeMod();
            List<JSONObject> mods = new ArrayList<>();

            for (Map.Entry<String, ModDesc> entry : Mods.getInstalledModsList().entrySet()) {
                ModDesc desc = entry.getValue();
                JSONObject m = new JSONObject();
                m.put("installDir", desc.installDir);
                m.put("name", desc.name);
                m.put("author", desc.author);
                m.put("description", desc.description);
                m.put("version", desc.version);
                m.put("hrVersion", desc.hrVersion);
                m.put("rpdVersion", desc.rpdVersion);
                m.put("url", desc.url);
                m.put("active", desc.installDir.equals(active));
                m.put("builtin", desc.installDir.equals(ModdingBase.REMIXED));
                mods.add(m);
            }

            mods.sort((a, b) -> a.optString("installDir").compareTo(b.optString("installDir")));

            // the built-in mod is content, not an installed dir - synthesize a
            // row so the dashboard can show/switch back to it (WndModSelect
            // parity), unless a dev install already listed it
            boolean hasBuiltin = false;
            for (JSONObject m : mods) {
                if (ModdingBase.REMIXED.equals(m.optString("installDir"))) {
                    hasBuiltin = true;
                    break;
                }
            }
            if (!hasBuiltin) {
                JSONObject m = new JSONObject();
                m.put("installDir", ModdingBase.REMIXED);
                m.put("name", "Remixed Dungeon");
                m.put("author", "NYRDS");
                m.put("description", "built-in");
                m.put("hrVersion", "");
                m.put("active", ModdingBase.REMIXED.equals(active));
                m.put("builtin", true);
                mods.add(0, m);
            }

            JSONObject result = new JSONObject();
            result.put("mods", new JSONArray(mods));
            result.put("activeMod", active);
            return ok(result);
        } catch (Exception e) {
            return err(NanoHTTPD.Response.Status.INTERNAL_ERROR, e.getMessage());
        }
    }

    public static NanoHTTPD.Response handleModsFiles(NanoHTTPD.IHTTPSession session) {
        try {
            String modName = BaseWebServer.queryParam(session, "mod");
            String path = BaseWebServer.queryParam(session, "path");
            boolean builtin = "1".equals(BaseWebServer.queryParam(session, "builtin"));

            if (path == null) {
                path = "";
            }
            if (!BaseWebServer.isSafeResourcePath(path)) {
                return BaseWebServer.forbiddenPath();
            }

            JSONObject result = new JSONObject();
            JSONArray entries = new JSONArray();

            if (builtin) {
                // reference listing through the resource overlay (builtin
                // assets + active mod) - for picking templates/tilesets
                List<String> resources = ModdingMode.listResources(path,
                    (dir, name) -> true);
                for (String resource : resources) {
                    JSONObject e = new JSONObject();
                    e.put("name", resource);
                    e.put("dir", resource.contains("/"));
                    entries.put(e);
                }
            } else {
                if (!isInstalledModDir(modName)) {
                    return err(NanoHTTPD.Response.Status.NOT_FOUND, "Unknown mod: " + modName);
                }
                File dir = modFile(modName, path);
                if (!containedInMod(dir)) {
                    return BaseWebServer.forbiddenPath();
                }
                File[] files = dir.listFiles();
                if (files != null) {
                    Arrays.sort(files, Comparator.comparing(f -> f.getName().toLowerCase()));
                    for (File file : files) {
                        JSONObject e = new JSONObject();
                        e.put("name", file.getName());
                        e.put("dir", file.isDirectory());
                        e.put("size", file.length());
                        entries.put(e);
                    }
                }
            }

            result.put("path", path);
            result.put("entries", entries);
            return ok(result);
        } catch (Exception e) {
            return err(NanoHTTPD.Response.Status.INTERNAL_ERROR, e.getMessage());
        }
    }

    // text read: mod file first, builtin asset fallback (template picking).
    // binary reads for <img>/<canvas> go through /api/mods/raw instead.
    public static NanoHTTPD.Response handleModsRead(NanoHTTPD.IHTTPSession session) {
        try {
            String modName = BaseWebServer.queryParam(session, "mod");
            String file = BaseWebServer.queryParam(session, "file");
            boolean builtin = "1".equals(BaseWebServer.queryParam(session, "builtin"));

            if (!BaseWebServer.isSafeResourcePath(file) || file.isEmpty()) {
                return BaseWebServer.forbiddenPath();
            }

            byte[] data = null;
            String source = null;

            if (!builtin && isInstalledModDir(modName)) {
                File f = modFile(modName, file);
                if (containedInMod(f) && f.isFile()) {
                    data = readFile(f);
                    source = "mod";
                }
            }

            if (data == null) {
                // getInputStream throws on missing resources, it does not
                // return null - treat any failure as not-found
                try (InputStream in = ModdingMode.getInputStream(file)) {
                    data = readStream(in);
                    source = "builtin";
                } catch (Exception ignored) {
                    data = null;
                }
            }

            if (data == null) {
                return err(NanoHTTPD.Response.Status.NOT_FOUND, "Not found: " + file);
            }
            if (data.length > 2 * 1024 * 1024) {
                return err(NanoHTTPD.Response.Status.BAD_REQUEST, "File too large for text read");
            }

            JSONObject result = new JSONObject();
            result.put("content", new String(data, StandardCharsets.UTF_8));
            result.put("size", data.length);
            result.put("source", source);
            return ok(result);
        } catch (Exception e) {
            return err(NanoHTTPD.Response.Status.INTERNAL_ERROR, e.getMessage());
        }
    }

    // raw bytes with a mime type, mod file first then builtin fallback -
    // the sprite/level canvas workloads need this, not base64 in json
    public static NanoHTTPD.Response handleModsRaw(NanoHTTPD.IHTTPSession session) {
        try {
            String modName = BaseWebServer.queryParam(session, "mod");
            String file = BaseWebServer.queryParam(session, "file");
            boolean builtin = "1".equals(BaseWebServer.queryParam(session, "builtin"));

            if (!BaseWebServer.isSafeResourcePath(file) || file.isEmpty()) {
                return BaseWebServer.forbiddenPath();
            }

            if (!builtin && isInstalledModDir(modName)) {
                File f = modFile(modName, file);
                if (containedInMod(f) && f.isFile()) {
                    return NanoHTTPD.newChunkedResponse(NanoHTTPD.Response.Status.OK,
                        mimeFor(file), new FileInputStream(f));
                }
            }

            // buffer the bytes before building the response: NanoHTTPD reads
            // the stream lazily at serve time, so a try-with-resources stream
            // is already closed when it gets handed over (0-byte body)
            byte[] data;
            try (InputStream in = ModdingMode.getInputStream(file)) {
                data = readStream(in);
            } catch (Exception e) {
                return err(NanoHTTPD.Response.Status.NOT_FOUND, "Not found: " + file);
            }
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK,
                mimeFor(file), new ByteArrayInputStream(data), data.length);
        } catch (Exception e) {
            return err(NanoHTTPD.Response.Status.INTERNAL_ERROR, e.getMessage());
        }
    }

    private static String mimeFor(String file) {
        String lower = file.toLowerCase();
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".json")) {
            return "application/json";
        }
        if (lower.endsWith(".lua")) {
            return "text/plain";
        }
        if (lower.endsWith(".mp3")) {
            return "audio/mpeg";
        }
        if (lower.endsWith(".ogg")) {
            return "audio/ogg";
        }
        if (lower.endsWith(".wav")) {
            return "audio/wav";
        }
        return "application/octet-stream";
    }

    // binary assets a mod may carry: sprite/item/effect sheets, the sound
    // files mods ship in sound/, fonts/ overrides (loaded through the
    // ModdingMode overlay) and jpg artwork
    private static boolean isBinaryAssetName(String file) {
        String lower = file.toLowerCase();
        return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
            || lower.endsWith(".ttf") || lower.endsWith(".otf")
            || lower.endsWith(".ogg") || lower.endsWith(".mp3") || lower.endsWith(".wav");
    }

    // null = payload matches its extension. Sniffed, not trusted - the
    // extension only picks WHICH magic we expect.
    private static String binaryMagicProblem(String file, byte[] bytes) {
        String lower = file.toLowerCase();
        if (bytes.length < 4) {
            return "Payload too small to be a valid asset";
        }
        if (lower.endsWith(".png")) {
            if ((bytes[0] & 0xFF) != 0x89 || bytes[1] != 'P' || bytes[2] != 'N' || bytes[3] != 'G') {
                return "Not a PNG payload";
            }
            return null;
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            // JPEG SOI marker (+ the third byte of a usual JFIF/EXIF header)
            if ((bytes[0] & 0xFF) != 0xFF || (bytes[1] & 0xFF) != 0xD8 || (bytes[2] & 0xFF) != 0xFF) {
                return "Not a JPEG payload";
            }
            return null;
        }
        if (lower.endsWith(".ttf") || lower.endsWith(".otf")) {
            // sfnt wrappers: 0x00010000 (ttf), 'OTTO' (otf), 'true', 'ttcf'
            boolean ttf  = bytes[0] == 0x00 && bytes[1] == 0x01 && bytes[2] == 0x00 && bytes[3] == 0x00;
            boolean otto = bytes[0] == 'O' && bytes[1] == 'T' && bytes[2] == 'T' && bytes[3] == 'O';
            boolean tru  = bytes[0] == 't' && bytes[1] == 'r' && bytes[2] == 'u' && bytes[3] == 'e';
            boolean coll = bytes[0] == 't' && bytes[1] == 't' && bytes[2] == 'c' && bytes[3] == 'f';
            if (!ttf && !otto && !tru && !coll) {
                return "Not a TrueType/OpenType payload";
            }
            return null;
        }
        if (lower.endsWith(".ogg")) {
            if (bytes[0] != 'O' || bytes[1] != 'g' || bytes[2] != 'g' || bytes[3] != 'S') {
                return "Not an OGG payload";
            }
            return null;
        }
        if (lower.endsWith(".wav")) {
            if (bytes[0] != 'R' || bytes[1] != 'I' || bytes[2] != 'F' || bytes[3] != 'F') {
                return "Not a RIFF/WAV payload";
            }
            return null;
        }
        if (lower.endsWith(".mp3")) {
            // ID3v2 tag or a bare MPEG frame sync (0xFFEx)
            boolean id3 = bytes[0] == 'I' && bytes[1] == 'D' && bytes[2] == '3';
            boolean sync = (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xE0) == 0xE0;
            if (!id3 && !sync) {
                return "Not an MP3 payload";
            }
            return null;
        }
        return "Unsupported binary asset: " + file;
    }

    // zip with a top-level <modName>/ dir - exactly what UnzipTask expects,
    // so an exported zip reinstalls through the regular mod install flow
    public static NanoHTTPD.Response handleModsExport(NanoHTTPD.IHTTPSession session) {
        try {
            String modName = BaseWebServer.queryParam(session, "mod");

        if (!isInstalledModDir(modName)) {
            return err(NanoHTTPD.Response.Status.NOT_FOUND, "Unknown mod: " + modName);
        }

        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
                zipDir(modDir(modName), modName, zip, new int[]{0});
            }

            byte[] bytes = buffer.toByteArray();
            NanoHTTPD.Response response = NanoHTTPD.newFixedLengthResponse(
                NanoHTTPD.Response.Status.OK, "application/zip",
                new ByteArrayInputStream(bytes), bytes.length);
            response.addHeader("Content-Disposition",
                "attachment; filename=\"" + modName + ".zip\"");
            return response;
        } catch (Exception e) {
            return err(NanoHTTPD.Response.Status.INTERNAL_ERROR, e.getMessage());
        }
    }

    private static void zipDir(File dir, String entryPrefix, ZipOutputStream zip, int[] count) throws IOException {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (count[0]++ > 5000) {
                throw new IOException("too many files to zip");
            }
            String entryName = entryPrefix + "/" + file.getName();
            if (file.isDirectory()) {
                zipDir(file, entryName, zip, count);
            } else {
                zip.putNextEntry(new ZipEntry(entryName));
                try (FileInputStream in = new FileInputStream(file)) {
                    byte[] chunk = new byte[8192];
                    int n;
                    while ((n = in.read(chunk)) > 0) {
                        zip.write(chunk, 0, n);
                    }
                }
                zip.closeEntry();
            }
        }
    }

    // terrain table for the level editor - straight from the constants, so
    // the editor never ships a stale copy
    public static NanoHTTPD.Response handleTerrain(NanoHTTPD.IHTTPSession session) {
        try {
            List<Field> fields = new ArrayList<>();
            for (Field field : Terrain.class.getFields()) {
                if (field.getType() == int.class) {
                    fields.add(field);
                }
            }
            fields.sort(Comparator.comparingInt(f -> {
                try {
                    return f.getInt(null);
                } catch (IllegalAccessException e) {
                    return 0;
                }
            }));

            JSONArray terrains = new JSONArray();
            for (Field field : fields) {
                JSONObject t = new JSONObject();
                t.put("name", field.getName());
                t.put("value", field.getInt(null));
                terrains.put(t);
            }

            JSONObject result = new JSONObject();
            result.put("terrain", terrains);
            result.put("tileSize", DungeonTilemap.SIZE);
            return ok(result);
        } catch (Exception e) {
            return err(NanoHTTPD.Response.Status.INTERNAL_ERROR, e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // POST endpoints - dispatched from the BaseWebServer POST chain so
    // every response gets Connection: close (nanohttpd 2.3.1 drain bug)
    // ------------------------------------------------------------------

    // returns null for unknown sub-paths, so the caller falls through to 404
    public static NanoHTTPD.Response handlePost(String uri, NanoHTTPD.IHTTPSession session) {
        String action = uri.substring(PREFIX.length());
        try {
            switch (action) {
                case "create":
                    return handleCreate(session);
                case "duplicate":
                    return handleDuplicate(session);
                case "clone_builtin":
                    return handleCloneBuiltin(session);
                case "delete":
                    return handleDelete(session);
                case "save":
                    return handleSave(session);
                case "save_binary":
                    return handleSaveBinary(session);
                case "delete_file":
                    return handleDeleteFile(session);
                case "rename_file":
                    return handleRenameFile(session);
                case "select":
                    return handleSelect(session);
                case "validate":
                    return handleValidate(session);
                default:
                    return null;
            }
        } catch (JSONException e) {
            return err(NanoHTTPD.Response.Status.BAD_REQUEST, "Invalid JSON payload: " + e.getMessage());
        } catch (Exception e) {
            GLog.debug("ModEditor " + action + " failed: " + e.getMessage());
            return err(NanoHTTPD.Response.Status.INTERNAL_ERROR, e.getMessage());
        }
    }

    private static JSONObject body(NanoHTTPD.IHTTPSession session) throws IOException, JSONException {
        String json = BaseWebServer.instance.readPostBody(session);
        if (json == null || json.isEmpty()) {
            throw new JSONException("empty request body");
        }
        return new JSONObject(json);
    }

    private static NanoHTTPD.Response handleCreate(NanoHTTPD.IHTTPSession session) throws Exception {
        JSONObject payload = body(session);
        String name = payload.optString("name", "");
        String title = payload.optString("title", name);
        String author = payload.optString("author", "Unknown");
        String description = payload.optString("description", "");

        if (!isValidModName(name)) {
            return err(NanoHTTPD.Response.Status.BAD_REQUEST,
                "Bad mod name (use letters, digits, '-' and '_'): " + name);
        }
        if (modExists(name)) {
            return err(NanoHTTPD.Response.Status.CONFLICT, "Mod already exists: " + name);
        }

        File target = modDir(name);
        if (!target.mkdirs() && !target.exists()) {
            return err(NanoHTTPD.Response.Status.INTERNAL_ERROR, "Cannot create mod dir");
        }

        List<String> copied = new ArrayList<>();
        for (String templateFile : TEMPLATE_FILES) {
            copyTemplateAsset(templateFile, modFile(name, templateFile));
            copied.add(templateFile);
        }

        // fresh manifest - never copied from the template. written directly,
        // not via JsonHelper.writeJson (that appends .json and swallows errors)
        JSONObject version = new JSONObject();
        version.put("version", 1);
        version.put("name", title);
        version.put("author", author);
        version.put("description", description);
        version.put("url", "");
        version.put("hr_version", "1");
        version.put("rpd_version", GameLoop.versionCode % 2000);
        try (FileOutputStream out = new FileOutputStream(modFile(name, "version.json"))) {
            out.write(version.toString(2).getBytes(StandardCharsets.UTF_8));
        }

        JSONObject result = new JSONObject();
        result.put("success", true);
        result.put("mod", name);
        result.put("files", new JSONArray(copied));
        return ok(result);
    }

    private static void copyTemplateAsset(String templateFile, File dest) throws IOException {
        try (InputStream in = ModdingMode.getInputStream(TEMPLATE_DIR + "/" + templateFile)) {
            if (in == null) {
                throw new IOException("template asset missing: " + templateFile);
            }
            File parent = dest.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            try (FileOutputStream out = new FileOutputStream(dest)) {
                byte[] chunk = new byte[8192];
                int n;
                while ((n = in.read(chunk)) > 0) {
                    out.write(chunk, 0, n);
                }
            }
        }
    }

    private static NanoHTTPD.Response handleDuplicate(NanoHTTPD.IHTTPSession session) throws Exception {
        JSONObject payload = body(session);
        String from = payload.optString("from", "");
        String to = payload.optString("to", "");

        if (!isInstalledModDir(from)) {
            return err(NanoHTTPD.Response.Status.NOT_FOUND, "Unknown mod: " + from);
        }
        if (!isValidModName(to)) {
            return err(NanoHTTPD.Response.Status.BAD_REQUEST, "Bad target name: " + to);
        }
        if (modExists(to)) {
            return err(NanoHTTPD.Response.Status.CONFLICT, "Mod already exists: " + to);
        }

        copyTree(modDir(from), modDir(to), new int[]{0});

        JSONObject result = new JSONObject();
        result.put("success", true);
        result.put("mod", to);
        return ok(result);
    }

    // game-content roots of the builtin tree. The editor web apps
    // (web/), their template dir and the platform bootstrap assets
    // (html/, d_assets fonts, l10ns) are infrastructure, not moddable
    // content - a clone stays out of them by construction, which also
    // keeps the walk off the desktop/headless extra resource roots.
    private static final String[] CLONE_DIRS = {
        "effects", "hero", "hero_modern", "items", "levelObjects",
        "levelsDesc", "mobs", "mobsDesc", "plantsDesc", "scripts",
        "sound", "spellsIcons", "spritesDesc", "tilemapDesc", "tilesets",
        "ui",
    };

    // Copy the built-in game content into a new editable mod dir - "start
    // from the full game" instead of the minimal template. Walks the same
    // resource overlay the game reads (builtin + active-mod overrides), so
    // with Remixed active it is exactly the builtin tree.
    private static NanoHTTPD.Response handleCloneBuiltin(NanoHTTPD.IHTTPSession session) throws Exception {
        JSONObject payload = body(session);
        String to = payload.optString("to", "");
        String title = payload.optString("title", to);
        String author = payload.optString("author", "Unknown");

        if (!isValidModName(to)) {
            return err(NanoHTTPD.Response.Status.BAD_REQUEST, "Bad target name: " + to);
        }
        if (modExists(to)) {
            return err(NanoHTTPD.Response.Status.CONFLICT, "Mod already exists: " + to);
        }

        File target = modDir(to);
        if (!target.mkdirs() && !target.exists()) {
            return err(NanoHTTPD.Response.Status.INTERNAL_ERROR, "Cannot create mod dir");
        }

        int[] files = {0};
        long[] bytes = {0};
        try {
            for (String dir : CLONE_DIRS) {
                cloneResourceDir(dir, target, files, bytes, 0);
            }
            // loose root sheets: the classic mob textures and tile/water
            // pngs referenced as "rat.png" and friends. Accept-all listing
            // first (a REJECTING filter makes ModdingMode descend into the
            // rejected dirs - on headless that would walk ./mods, i.e. this
            // very clone), png filtering happens here on direct children.
            for (String name : ModdingMode.listResources("", (dir, name) -> true)) {
                if (name.isEmpty() || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0
                    || !name.toLowerCase().endsWith(".png")) {
                    continue;
                }
                if (!BaseWebServer.isSafeResourcePath(name)) {
                    continue;
                }
                File dest = new File(target, name);
                if (!BaseWebServer.isInsideStorageRootAbs(dest)) {
                    continue;
                }
                byte[] data;
                try (InputStream in = ModdingMode.getInputStream(name)) {
                    data = readStream(in);
                } catch (Exception ignored) {
                    continue;
                }
                try (FileOutputStream out = new FileOutputStream(dest)) {
                    out.write(data);
                }
                files[0]++;
                bytes[0] += data.length;
            }
        } catch (IOException e) {
            FileSystem.deleteRecursive(target);
            return err(NanoHTTPD.Response.Status.INTERNAL_ERROR, "Clone failed: " + e.getMessage());
        }

        // fresh manifest, like handleCreate - never copied from assets
        JSONObject version = new JSONObject();
        version.put("version", 1);
        version.put("name", title);
        version.put("author", author);
        version.put("description", "Cloned from built-in Remixed content");
        version.put("url", "");
        version.put("hr_version", "1");
        version.put("rpd_version", GameLoop.versionCode % 2000);
        try (FileOutputStream out = new FileOutputStream(modFile(to, "version.json"))) {
            out.write(version.toString(2).getBytes(StandardCharsets.UTF_8));
        }

        JSONObject result = new JSONObject();
        result.put("success", true);
        result.put("mod", to);
        result.put("files", files[0]);
        result.put("bytes", bytes[0]);
        return ok(result);
    }

    // recursive walk: listResources returns bare child names; a name that
    // opens as a stream is a file, anything else is a dir to recurse into.
    // Depth cap + budgets are the loop breakers (dev rundirs keep the
    // builtin tree as a symlink farm - no cycle may wedge the clone).
    private static void cloneResourceDir(String path, File targetDir, int[] files, long[] bytes, int depth) throws IOException {
        if (depth > 16 || files[0] > 5000 || bytes[0] > 128L * 1024 * 1024) {
            throw new IOException("builtin content too large to clone (budget exceeded)");
        }
        List<String> names = ModdingMode.listResources(path, (dir, name) -> true);
        for (String name : names) {
            if (name.isEmpty() || name.equals(".") || name.equals("..")) {
                continue;
            }
            String rel = path.isEmpty() ? name : path + "/" + name;
            if (!BaseWebServer.isSafeResourcePath(rel)) {
                continue;
            }
            File dest = new File(targetDir, rel);
            if (!BaseWebServer.isInsideStorageRootAbs(dest)) {
                continue;
            }

            byte[] data = null;
            try (InputStream in = ModdingMode.getInputStream(rel)) {
                data = readStream(in);
            } catch (Exception notAFile) {
                // dirs (and unreadable entries) fall through to recursion;
                // recursion on a real file lists nothing and stops there
            }

            if (data != null) {
                File parent = dest.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw new IOException("cannot create dir " + parent);
                }
                try (FileOutputStream out = new FileOutputStream(dest)) {
                    out.write(data);
                }
                files[0]++;
                bytes[0] += data.length;
            } else {
                cloneResourceDir(rel, targetDir, files, bytes, depth + 1);
            }
        }
    }

    private static void copyTree(File from, File to, int[] count) throws IOException {
        if (count[0]++ > 5000) {
            throw new IOException("too many files to copy");
        }
        if (from.isDirectory()) {
            if (!to.exists() && !to.mkdirs()) {
                throw new IOException("cannot create dir " + to);
            }
            File[] files = from.listFiles();
            if (files != null) {
                for (File file : files) {
                    copyTree(file, new File(to, file.getName()), count);
                }
            }
            return;
        }
        try (FileInputStream in = new FileInputStream(from);
             FileOutputStream out = new FileOutputStream(to)) {
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) > 0) {
                out.write(chunk, 0, n);
            }
        }
    }

    private static NanoHTTPD.Response handleDelete(NanoHTTPD.IHTTPSession session) throws Exception {
        JSONObject payload = body(session);
        String name = payload.optString("name", "");

        if (name.equals(ModdingBase.REMIXED)) {
            return err(NanoHTTPD.Response.Status.FORBIDDEN, "The built-in mod cannot be deleted");
        }
        if (!isInstalledModDir(name)) {
            return err(NanoHTTPD.Response.Status.NOT_FOUND, "Unknown mod: " + name);
        }

        // mirrors WndModSelect.onDelete: if the mod is active its saves go
        // with it - stash-restore to Remixed and restart, all on the game
        // thread. Restart happens AFTER the response is written (sleep).
        if (name.equals(GamePreferences.activeMod())) {
            GameLoop.pushUiTask(() -> {
                try {
                    Thread.sleep(250);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                FileSystem.deleteRecursive(modDir(name));
                SaveUtils.deleteGameAllClasses();
                SaveUtils.copyAllClassesFromSlot(ModdingBase.REMIXED);
                GamePreferences.activeMod(ModdingBase.REMIXED);
                RemixedDungeon.instance().doRestart();
            });
        } else {
            GameLoop.pushUiTask(() -> FileSystem.deleteRecursive(modDir(name)));
        }

        JSONObject result = new JSONObject();
        result.put("success", true);
        return ok(result);
    }

    private static NanoHTTPD.Response handleSave(NanoHTTPD.IHTTPSession session) throws Exception {
        JSONObject payload = body(session);
        String modName = payload.optString("mod", "");
        String file = payload.getString("file");
        String content = payload.getString("content");

        // main-mod check first: on non-dev builds mods/Remixed does not even
        // exist on disk, and "read-only" beats "unknown" as the error
        if (modName.equals(ModdingBase.REMIXED) && !writableMod(modName)) {
            return err(NanoHTTPD.Response.Status.FORBIDDEN,
                "The built-in mod is read-only on this build");
        }
        if (!isInstalledModDir(modName)) {
            return err(NanoHTTPD.Response.Status.NOT_FOUND, "Unknown mod: " + modName);
        }
        if (!BaseWebServer.isSafeResourcePath(file) || file.isEmpty()) {
            return BaseWebServer.forbiddenPath();
        }

        File dest = modFile(modName, file);
        if (!containedInMod(dest)) {
            return BaseWebServer.forbiddenPath();
        }

        String problem = validateContent(file, content);
        if (problem != null) {
            return err(NanoHTTPD.Response.Status.BAD_REQUEST, problem);
        }

        File parent = dest.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        try (FileOutputStream out = new FileOutputStream(dest)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }

        JSONObject result = new JSONObject();
        result.put("success", true);
        result.put("file", modName + "/" + file);
        return ok(result);
    }

    // per-type validation, matching what the loaders actually accept
    private static String validateContent(String file, String content) {
        String lower = file.toLowerCase();

        if (lower.endsWith(".lua")) {
            return validateLua(file, content);
        }

        if (lower.startsWith("strings_") && lower.endsWith(".json")) {
            return validateStringsFile(file, content);
        }

        if (lower.endsWith(".json")) {
            return validateJsonContent(file, content);
        }

        return null;
    }

    // strict json first, then the hjson-lenient path the loaders use -
    // JsonHelper.readJsonFromStream itself never fails (returns an empty
    // object), so validation needs the throwing parsers directly
    private static String validateJsonContent(String file, String content) {
        try {
            new JSONObject(content);
            return null;
        } catch (JSONException strict) {
            try {
                Util.sanitizeJson(content);
                return null;
            } catch (Exception lenient) {
                return "Invalid JSON in " + file + ": " + strict.getMessage();
            }
        }
    }

    private static String validateLua(String file, String content) {
        final String[] problem = new String[1];
        boolean ran = GameLoop.pushUiTaskAndWait(() -> {
            try {
                LuaEngine.getGlobals().load(
                    new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)),
                    "=validate:" + file, "t", LuaEngine.getGlobals());
            } catch (Exception e) {
                problem[0] = "Lua error in " + file + ": " + e.getMessage();
            }
        });
        if (!ran) {
            return "game thread busy - lua not validated (save refused)";
        }
        return problem[0];
    }

    // strings files are per-line ["key","value"] pairs, NOT one json doc
    private static String validateStringsFile(String file, String content) {
        int lineNo = 0;
        for (String line : content.split("\n", -1)) {
            lineNo++;
            line = line.trim();
            if (line.isEmpty()) {
                continue;
            }
            try {
                JSONArray entry = new JSONArray(line);
                if (entry.length() < 2) {
                    return file + ":" + lineNo + " pair needs at least 2 elements";
                }
                entry.getString(0);
                entry.getString(1);
            } catch (JSONException e) {
                return file + ":" + lineNo + " malformed: " + e.getMessage();
            }
        }
        return null;
    }

    private static NanoHTTPD.Response handleSaveBinary(NanoHTTPD.IHTTPSession session) throws Exception {
        JSONObject payload = body(session);
        String modName = payload.optString("mod", "");
        String file = payload.getString("file");
        // "image" is the legacy key from the png-only days; "data" is the
        // honest name now that audio rides the same endpoint
        String base64 = payload.has("data") ? payload.getString("data") : payload.getString("image");

        // main-mod check first: on non-dev builds mods/Remixed does not even
        // exist on disk, and "read-only" beats "unknown" as the error
        if (modName.equals(ModdingBase.REMIXED) && !writableMod(modName)) {
            return err(NanoHTTPD.Response.Status.FORBIDDEN,
                "The built-in mod is read-only on this build");
        }
        if (!isInstalledModDir(modName)) {
            return err(NanoHTTPD.Response.Status.NOT_FOUND, "Unknown mod: " + modName);
        }
        if (!BaseWebServer.isSafeResourcePath(file) || file.isEmpty()) {
            return BaseWebServer.forbiddenPath();
        }
        if (!isBinaryAssetName(file)) {
            return err(NanoHTTPD.Response.Status.BAD_REQUEST,
                "Only .png, .jpg, .ttf, .otf, .ogg, .mp3 and .wav files are accepted");
        }

        byte[] bytes = BaseWebServer.instance.base64Decode(base64);

        // caveman: real magic bytes or nothing - same checks as sprite saves,
        // extended to the audio formats mods ship in sound/
        String magic = binaryMagicProblem(file, bytes);
        if (magic != null) {
            return err(NanoHTTPD.Response.Status.BAD_REQUEST, magic);
        }

        File dest = modFile(modName, file);
        if (!containedInMod(dest)) {
            return BaseWebServer.forbiddenPath();
        }

        File parent = dest.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        try (FileOutputStream out = new FileOutputStream(dest)) {
            out.write(bytes);
        }

        JSONObject result = new JSONObject();
        result.put("success", true);
        result.put("file", modName + "/" + file);
        result.put("size", bytes.length);
        return ok(result);
    }

    private static NanoHTTPD.Response handleDeleteFile(NanoHTTPD.IHTTPSession session) throws Exception {
        JSONObject payload = body(session);
        String modName = payload.optString("mod", "");
        String file = payload.getString("file");

        // main-mod check first: on non-dev builds mods/Remixed does not even
        // exist on disk, and "read-only" beats "unknown" as the error
        if (modName.equals(ModdingBase.REMIXED) && !writableMod(modName)) {
            return err(NanoHTTPD.Response.Status.FORBIDDEN,
                "The built-in mod is read-only on this build");
        }
        if (!isInstalledModDir(modName)) {
            return err(NanoHTTPD.Response.Status.NOT_FOUND, "Unknown mod: " + modName);
        }
        if (!BaseWebServer.isSafeResourcePath(file) || file.isEmpty()) {
            return BaseWebServer.forbiddenPath();
        }

        File target = modFile(modName, file);
        if (!containedInMod(target)) {
            return BaseWebServer.forbiddenPath();
        }
        if (!target.exists()) {
            return err(NanoHTTPD.Response.Status.NOT_FOUND, "Not found: " + file);
        }

        FileSystem.deleteRecursive(target);

        JSONObject result = new JSONObject();
        result.put("success", true);
        return ok(result);
    }

    private static NanoHTTPD.Response handleRenameFile(NanoHTTPD.IHTTPSession session) throws Exception {
        JSONObject payload = body(session);
        String modName = payload.optString("mod", "");
        String from = payload.getString("from");
        String to = payload.getString("to");

        // main-mod check first: on non-dev builds mods/Remixed does not even
        // exist on disk, and "read-only" beats "unknown" as the error
        if (modName.equals(ModdingBase.REMIXED) && !writableMod(modName)) {
            return err(NanoHTTPD.Response.Status.FORBIDDEN,
                "The built-in mod is read-only on this build");
        }
        if (!isInstalledModDir(modName)) {
            return err(NanoHTTPD.Response.Status.NOT_FOUND, "Unknown mod: " + modName);
        }
        if (!BaseWebServer.isSafeResourcePath(from) || from.isEmpty()
            || !BaseWebServer.isSafeResourcePath(to) || to.isEmpty()) {
            return BaseWebServer.forbiddenPath();
        }

        File src = modFile(modName, from);
        File dst = modFile(modName, to);
        if (!containedInMod(src) || !containedInMod(dst)) {
            return BaseWebServer.forbiddenPath();
        }
        if (!src.exists()) {
            return err(NanoHTTPD.Response.Status.NOT_FOUND, "Not found: " + from);
        }
        if (dst.exists()) {
            return err(NanoHTTPD.Response.Status.CONFLICT, "Target exists: " + to);
        }

        File parent = dst.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        if (!src.renameTo(dst)) {
            return err(NanoHTTPD.Response.Status.INTERNAL_ERROR, "Rename failed");
        }

        JSONObject result = new JSONObject();
        result.put("success", true);
        return ok(result);
    }

    // mirrors WndModDescription's restart button: stash current saves to
    // their slot, bring the target mod's saves in, switch, restart. The
    // built-in Remixed mod is a valid switch target (like the mods window),
    // even though it has no writable dir.
    private static NanoHTTPD.Response handleSelect(NanoHTTPD.IHTTPSession session) throws Exception {
        JSONObject payload = body(session);
        final String name = payload.optString("name", "");

        boolean known = name.equals(ModdingBase.REMIXED) || isInstalledModDir(name);
        if (!known) {
            return err(NanoHTTPD.Response.Status.NOT_FOUND, "Unknown mod: " + name);
        }

        final String prevMod = GamePreferences.activeMod();
        if (name.equals(prevMod)) {
            JSONObject result = new JSONObject();
            result.put("success", true);
            result.put("alreadyActive", true);
            return ok(result);
        }

        // restart nukes the process scene - run it after the response had a
        // chance to hit the wire (caveman sleep inside the task)
        GameLoop.pushUiTask(() -> {
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            SaveUtils.copyAllClassesToSlot(prevMod);
            SaveUtils.deleteGameAllClasses();
            SaveUtils.copyAllClassesFromSlot(name);
            GamePreferences.activeMod(name);
            RemixedDungeon.instance().doRestart();
        });

        JSONObject result = new JSONObject();
        result.put("success", true);
        result.put("restarting", true);
        return ok(result);
    }

    // ------------------------------------------------------------------
    // validation
    // ------------------------------------------------------------------

    private static NanoHTTPD.Response handleValidate(NanoHTTPD.IHTTPSession session) throws Exception {
        JSONObject payload = body(session);
        String modName = payload.optString("name", "");

        if (!isInstalledModDir(modName)) {
            return err(NanoHTTPD.Response.Status.NOT_FOUND, "Unknown mod: " + modName);
        }

        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<File> luaFiles = new ArrayList<>();
        List<File> jsonFiles = new ArrayList<>();
        collectFiles(modDir(modName), luaFiles, jsonFiles, new int[]{0});

        JSONObject stats = new JSONObject();
        stats.put("luaFiles", luaFiles.size());
        stats.put("jsonFiles", jsonFiles.size());

        // json: parse the way the game parses (lenient), strings separately
        for (File file : jsonFiles) {
            String rel = relativeTo(modDir(modName), file);
            if (rel.toLowerCase().startsWith("strings_")) {
                String problem = validateStringsFile(rel, new String(readFile(file), StandardCharsets.UTF_8));
                if (problem != null) {
                    errors.add(problem);
                }
                continue;
            }
            try {
                String problem = validateJsonContent(rel,
                    new String(readFile(file), StandardCharsets.UTF_8));
                if (problem != null) {
                    errors.add(problem);
                }
            } catch (Exception e) {
                errors.add(rel + ": " + e.getMessage());
            }
        }

        // lua: compile everything in one shot on the game thread
        if (!luaFiles.isEmpty()) {
            final List<String> luaErrors = new ArrayList<>();
            boolean ran = GameLoop.pushUiTaskAndWait(() -> {
                for (File file : luaFiles) {
                    String rel = relativeTo(modDir(modName), file);
                    try {
                        LuaEngine.getGlobals().load(
                            new ByteArrayInputStream(readFile(file)),
                            "=validate:" + rel, "t", LuaEngine.getGlobals());
                    } catch (Exception e) {
                        luaErrors.add(rel + ": " + e.getMessage());
                    }
                }
            });
            if (!ran) {
                // never report success over files we could not check
                errors.add("game thread busy - " + luaFiles.size() + " lua file(s) NOT validated, try again");
            } else {
                errors.addAll(luaErrors);
            }
        }

        validateMobChains(modName, errors, warnings);
        validateLevels(modName, errors, warnings);
        validateTreasury(modName, errors, warnings);
        validateBestiary(modName, errors, warnings);
        validateHeroesDesc(modName, errors, warnings);

        JSONObject result = new JSONObject();
        result.put("success", errors.isEmpty());
        result.put("errors", new JSONArray(errors));
        result.put("warnings", new JSONArray(warnings));
        result.put("stats", stats);
        return ok(result);
    }

    private static void collectFiles(File dir, List<File> luaFiles, List<File> jsonFiles, int[] count) {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (count[0]++ > 5000) {
                return;
            }
            if (file.isDirectory()) {
                collectFiles(file, luaFiles, jsonFiles, count);
            } else if (file.getName().toLowerCase().endsWith(".lua")) {
                luaFiles.add(file);
            } else if (file.getName().toLowerCase().endsWith(".json")) {
                jsonFiles.add(file);
            }
        }
    }

    // mobsDesc/<Kind>.json -> spritesDesc/<Kind>.json -> texture png chain
    private static void validateMobChains(String modName, List<String> errors, List<String> warnings) {
        File mobsDir = modFile(modName, "mobsDesc");
        File[] files = mobsDir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (!file.getName().toLowerCase().endsWith(".json")) {
                continue;
            }
            String rel = "mobsDesc/" + file.getName();
            try {
                JSONObject mob = JsonHelper.readJsonFromStream(new FileInputStream(file), rel);
                if (mob.length() == 0) {
                    continue;
                }
                String spriteDesc = mob.optString("spriteDesc", "spritesDesc/" + file.getName());
                if (!modResourceExists(modName, spriteDesc)) {
                    if (mob.has("spriteDesc")) {
                        // the author pointed at a file that is not there
                        errors.add(rel + ": spriteDesc not found: " + spriteDesc);
                    } else {
                        // no authored spriteDesc and no default file either -
                        // builtin mobs like ArmoredStatue/Yog live with this
                        // (the engine supplies a java-side sprite)
                        warnings.add(rel + ": no spriteDesc and no spritesDesc/" + file.getName()
                            + " - the engine will use its fallback sprite (built-in mobs like Yog ship this way)");
                    }
                    continue;
                }
                // a mob silently wearing a builtin sprite is the #1 new-modder
                // confusion (their custom mob looks like a rat out of the box)
                if (!modFileExists(modName, spriteDesc)) {
                    warnings.add(rel + ": spriteDesc resolves to a builtin sprite (" + spriteDesc + ") - the mob will reuse existing art");
                }
                JSONObject sprite = JsonHelper.readJsonFromStream(
                    new ByteArrayInputStream(readModResource(modName, spriteDesc)), spriteDesc);
                String texture = sprite.optString("texture", "");
                if (!texture.isEmpty() && !modResourceExists(modName, texture)) {
                    errors.add(spriteDesc + ": texture not found: " + texture);
                }
                String scriptFile = mob.optString("scriptFile", "");
                if (!scriptFile.isEmpty() && !modResourceExists(modName, scriptFile)) {
                    errors.add(rel + ": scriptFile not found: " + scriptFile);
                }
            } catch (Exception e) {
                errors.add(rel + ": " + e.getMessage());
            }
        }
    }

    private static boolean modFileExists(String modName, String path) {
        return FileSystem.getExternalStorageFile(modName + "/" + path).isFile();
    }

    private static void validateLevels(String modName, List<String> errors, List<String> warnings) {
        File dungeonJson = modFile(modName, "levelsDesc/Dungeon.json");
        if (!dungeonJson.isFile()) {
            return;
        }
        try {
            JSONObject campaign = JsonHelper.readJsonFromStream(
                new FileInputStream(dungeonJson), "levelsDesc/Dungeon.json");
            if (campaign.length() == 0 || !campaign.has("Levels")) {
                warnings.add("levelsDesc/Dungeon.json has no Levels table");
                return;
            }
            JSONObject levels = campaign.getJSONObject("Levels");
            java.util.Set<String> referencedFiles = new java.util.HashSet<>();
            // exit cells per level id - the graph check needs them (bd igf)
            java.util.Map<String, Integer> exitCells = new java.util.HashMap<>();
            // keys(), not keySet(): android's org.json gains keySet only at
            // API 26, the minSdk is 23
            for (java.util.Iterator<String> it = levels.keys(); it.hasNext(); ) {
                String levelId = it.next();
                JSONObject level = levels.optJSONObject(levelId);
                if (level == null) {
                    continue;
                }
                String file = level.optString("file", "");
                if (file.isEmpty()) {
                    // PredesignedLevel and RandomLevel both construct from a
                    // level file - DungeonGenerator.getString("file") throws
                    // without one
                    String kind = level.optString("kind", "");
                    if ("PredesignedLevel".equals(kind) || "RandomLevel".equals(kind)) {
                        errors.add("level " + levelId + ": kind " + kind + " requires a \"file\"");
                    }
                    continue;
                }
                referencedFiles.add(file);
                if (!modResourceExists(modName, file)) {
                    errors.add("level " + levelId + ": file not found: " + file);
                    continue;
                }
                try {
                    JSONObject map = JsonHelper.readJsonFromStream(
                        new ByteArrayInputStream(readModResource(modName, file)), file);
                    if (map.length() == 0 || !map.has("map")) {
                        continue;
                    }
                    int w = map.optInt("width", 0);
                    int h = map.optInt("height", 0);
                    int expected = w * h;
                    int actual = map.getJSONArray("map").length();
                    if (expected != actual) {
                        errors.add(file + ": map length " + actual + " != width*height " + expected);
                    }
                    // physical linking capacity: exit i of the graph needs
                    // exit-cell i (exit + multiexit[]) in the map
                    int cells = map.has("exit") ? 1 : 0;
                    if (map.has("multiexit")) {
                        cells += map.getJSONArray("multiexit").length();
                    }
                    exitCells.put(levelId, cells);
                    validateLevelLinks(file, map, w, h, errors, warnings);
                } catch (Exception e) {
                    errors.add("level " + levelId + " (" + file + "): " + e.getMessage());
                }
            }
            warnOrphanLevels(modName, referencedFiles, warnings);
            validateCampaignGraph(levels, campaign.optJSONObject("Graph"), exitCells, errors, warnings);
        } catch (Exception e) {
            errors.add("levelsDesc/Dungeon.json: " + e.getMessage());
        }
    }

    // Graph wiring: dead ids and dangling edges dead-end navigation in play
    // (DungeonGenerator.descendOrAscend reports "There is no level X" and
    // leaves the player where they were). One-way edges - an exit without a
    // matching entered-from entry - are a legit design tool (builtin 10s->6s,
    // necro5->necro1) and are NOT flagged. Calibrated against builtin +
    // published mods 2026-11-17.
    private static void validateCampaignGraph(JSONObject levels, JSONObject graph,
            java.util.Map<String, Integer> exitCells, List<String> errors, List<String> warnings) {
        if (graph == null) {
            warnings.add("levelsDesc/Dungeon.json has no Graph table - no level can be reached by stairs");
            return;
        }
        for (Iterator<String> it = graph.keys(); it.hasNext(); ) {
            String id = it.next();
            if (!levels.has(id)) {
                errors.add("levelsDesc/Dungeon.json: Graph entry " + id + " is not defined in Levels");
                continue;
            }
            JSONArray pair = graph.optJSONArray(id);
            if (pair == null || pair.length() < 2) {
                errors.add("levelsDesc/Dungeon.json: Graph entry " + id + " must be [[exits],[entered from]]");
                continue;
            }
            // more exits than physical exit cells: the single physical door
            // leads to exits[0], the rest are unreachable for players (bd igf).
            // Levels without a read map (random levels place their own exits)
            // are not in exitCells and skip this check.
            JSONArray graphExits = pair.optJSONArray(0);
            Integer cells = exitCells.get(id);
            if (graphExits != null && cells != null && graphExits.length() > cells) {
                warnings.add("levelsDesc/Dungeon.json: level " + id + " has " + graphExits.length()
                    + " graph exit(s) but only " + cells + " physical exit cell(s) in its file - the extra exits are unreachable (paint more multiexit cells)");
            }
            for (int side = 0; side < 2; side++) {
                JSONArray targets = pair.optJSONArray(side);
                if (targets == null) {
                    continue;
                }
                for (int i = 0; i < targets.length(); i++) {
                    String target = targets.optString(i, "");
                    if (!target.isEmpty() && !levels.has(target)) {
                        errors.add("levelsDesc/Dungeon.json: Graph " + (side == 0 ? "exit" : "ascend")
                            + " " + id + " -> " + target + " points at a level that is not defined in Levels");
                    }
                }
            }
        }
        for (Iterator<String> it = levels.keys(); it.hasNext(); ) {
            String id = it.next();
            if (!graph.has(id)) {
                warnings.add("levelsDesc/Dungeon.json: level " + id + " has no Graph entry - its stairs are undefined (script-only access)");
            }
        }
    }

    // entrance/multiexit must be in bounds and not buried in wall/chasm -
    // the template pattern has proper ENTRANCE/EXIT terrain under them
    private static void validateLevelLinks(String file, JSONObject map, int w, int h, List<String> errors, List<String> warnings) {
        try {
            JSONArray mapArr = map.getJSONArray("map");
            if (map.has("entrance")) {
                checkLinkPos(file, "entrance", map.getJSONArray("entrance"), w, h, mapArr, warnings);
            }
            if (map.has("exit")) {
                checkLinkPos(file, "exit", map.getJSONArray("exit"), w, h, mapArr, warnings);
            }
            if (map.has("multiexit")) {
                JSONArray multiexit = map.getJSONArray("multiexit");
                for (int i = 0; i < multiexit.length(); i++) {
                    checkLinkPos(file, "multiexit[" + i + "]", multiexit.getJSONArray(i), w, h, mapArr, warnings);
                }
            }
        } catch (Exception ignored) {
            // malformed json shape is reported by the map length check above
        }
    }

    private static void checkLinkPos(String file, String what, JSONArray pos, int w, int h, JSONArray mapArr, List<String> warnings) throws JSONException {
        int x = pos.getInt(0);
        int y = pos.getInt(1);
        if (x < 0 || y < 0 || x >= w || y >= h) {
            warnings.add(file + ": " + what + " [" + x + "," + y + "] is outside the map");
            return;
        }
        int terrain = mapArr.optInt(y * w + x, -1);
        if (terrain == Terrain.WALL || terrain == Terrain.CHASM || terrain == Terrain.SECRET_DOOR) {
            warnings.add(file + ": " + what + " [" + x + "," + y + "] sits on " + terrainName(terrain) + " - put a floor/exit tile under it");
        }
    }

    private static String terrainName(int value) {
        try {
            for (Field field : Terrain.class.getFields()) {
                if (field.getType() == int.class && field.getInt(null) == value) {
                    return field.getName();
                }
            }
        } catch (IllegalAccessException ignored) {
        }
        return String.valueOf(value);
    }

    // level files nothing references can never be reached - classic leftover
    // after renaming or after wiring a new level into the campaign by hand
    private static void warnOrphanLevels(String modName, java.util.Set<String> referencedFiles, List<String> warnings) {
        File levelsDir = modFile(modName, "levelsDesc");
        File[] files = levelsDir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            String name = file.getName();
            if (!name.toLowerCase().endsWith(".json") || name.equals("Dungeon.json")) {
                continue;
            }
            String rel = "levelsDesc/" + name;
            if (!referencedFiles.contains(rel)) {
                warnings.add(rel + " is not referenced from Dungeon.json Levels (unreachable)");
            }
        }
    }

    // loot tables (levelsDesc/*Treasury.json, v0 and v1): non-numeric weights
    // crash the engine's getDouble and NaN decay/probabilities were a live
    // Crashlytics family - errors, while dead categories and v0 tables whose
    // categories lack categoryChance (misaligns the roll lists) warn
    private static void validateTreasury(String modName, List<String> errors, List<String> warnings) {
        File levelsDir = modFile(modName, "levelsDesc");
        File[] files = levelsDir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            String name = file.getName();
            if (!name.toLowerCase().endsWith("treasury.json")) {
                continue;
            }
            String rel = "levelsDesc/" + name;
            try {
                JSONObject treasury = JsonHelper.readJsonFromStream(new FileInputStream(file), rel);
                if (treasury.length() == 0) {
                    continue;
                }
                int version = treasury.optInt("version", 0);
                if (version == 1) {
                    JSONObject categories = treasury.optJSONObject("categories");
                    JSONObject settings = treasury.optJSONObject("settings");
                    if (categories == null || settings == null) {
                        errors.add(rel + ": v1 needs \"categories\" and \"settings\" objects");
                        continue;
                    }
                    if (settings.has("decayFactor") && !isFiniteNumber(settings.opt("decayFactor"))) {
                        errors.add(rel + ": settings.decayFactor is not a number");
                    }
                    JSONObject probabilities = settings.optJSONObject("probabilities");
                    for (java.util.Iterator<String> it = categories.keys(); it.hasNext(); ) {
                        String category = it.next();
                        JSONObject items = categories.optJSONObject(category);
                        if (items == null) {
                            errors.add(rel + ": category " + category + " is not an object");
                            continue;
                        }
                        validateWeights(rel + "/" + category, items, errors, warnings);
                        if (probabilities == null || !probabilities.has(category)) {
                            warnings.add(rel + ": category " + category + " has no settings.probabilities entry - it never rolls");
                        } else if (!isFiniteNumber(probabilities.opt(category))) {
                            errors.add(rel + ": probability of " + category + " is not a number");
                        } else if (((Number) probabilities.opt(category)).doubleValue() == 0) {
                            warnings.add(rel + ": category " + category + " has probability 0 - it never rolls");
                        }
                    }
                } else if (version == 0) {
                    for (java.util.Iterator<String> it = treasury.keys(); it.hasNext(); ) {
                        String category = it.next();
                        if (category.equals("version")) {
                            continue;
                        }
                        JSONObject items = treasury.optJSONObject(category);
                        if (items == null) {
                            errors.add(rel + ": category " + category + " is not an object");
                            continue;
                        }
                        if (items.has("categoryChance") && !isFiniteNumber(items.opt("categoryChance"))) {
                            errors.add(rel + "/" + category + ": categoryChance is not a number");
                        }
                        if (!items.has("categoryChance")) {
                            warnings.add(rel + "/" + category + ": v0 without categoryChance misaligns the roll table");
                        }
                        validateWeights(rel + "/" + category, items, errors, warnings);
                    }
                } else {
                    errors.add(rel + ": unknown treasury version " + version);
                }
            } catch (Exception e) {
                errors.add(rel + ": " + e.getMessage());
            }
        }
    }

    private static void validateWeights(String where, JSONObject items, List<String> errors, List<String> warnings) {
        boolean anyPositive = false;
        for (java.util.Iterator<String> it = items.keys(); it.hasNext(); ) {
            String item = it.next();
            if (item.equals("categoryChance")) {
                continue;
            }
            Object weight = items.opt(item);
            if (weight instanceof Number) {
                if (((Number) weight).doubleValue() > 0) {
                    anyPositive = true;
                }
            } else {
                errors.add(where + "/" + item + ": weight is not a number");
            }
        }
        if (!anyPositive && items.length() > (items.has("categoryChance") ? 1 : 0)) {
            warnings.add(where + ": every weight is 0 - the category never drops anything");
        }
    }

    // spawn tables (levelsDesc/Bestiary.json): weights must be numeric and
    // sections/depth maps must be objects; unknown mob kinds fall back to a
    // rat in game, so they warn instead of erroring
    private static void validateBestiary(String modName, List<String> errors, List<String> warnings) {
        File file = modFile(modName, "levelsDesc/Bestiary.json");
        if (!file.isFile()) {
            return;
        }
        String rel = "levelsDesc/Bestiary.json";
        try {
            JSONObject bestiary = JsonHelper.readJsonFromStream(new FileInputStream(file), rel);
            for (java.util.Iterator<String> it = bestiary.keys(); it.hasNext(); ) {
                String section = it.next();
                JSONObject depths = bestiary.optJSONObject(section);
                if (depths == null) {
                    errors.add(rel + ": " + section + " is not an object");
                    continue;
                }
                for (java.util.Iterator<String> dit = depths.keys(); dit.hasNext(); ) {
                    String depth = dit.next();
                    JSONObject mobs = depths.optJSONObject(depth);
                    if (mobs == null) {
                        if ("Feelings".equals(section) && depths.opt(depth) instanceof Number) {
                            continue; // Feelings.Chance is a plain number
                        }
                        errors.add(rel + ": " + section + "/" + depth + " is not an object");
                        continue;
                    }
                    for (java.util.Iterator<String> mit = mobs.keys(); mit.hasNext(); ) {
                        String mob = mit.next();
                        if (!(mobs.opt(mob) instanceof Number)) {
                            errors.add(rel + ": " + section + "/" + depth + "/" + mob + " weight is not a number");
                        } else if (!MobFactory.hasMob(mob)) {
                            warnings.add(rel + ": " + section + "/" + depth + "/" + mob
                                + " is not a known mob kind - the game falls back to a rat");
                        }
                    }
                }
            }
        } catch (Exception e) {
            errors.add(rel + ": " + e.getMessage());
        }
    }

    private static boolean isFiniteNumber(Object value) {
        if (!(value instanceof Number)) {
            return false;
        }
        double d = ((Number) value).doubleValue();
        return !Double.isNaN(d) && !Double.isInfinite(d);
    }

    // hero class/subclass registry entries (heroesDesc/<Kind>.json). The
    // registry mirrors the engine's data kinds: a subclass entry (one naming
    // "subClassOf") needs title/desc/subClassOf - HeroSubClass.fromDesc
    // getString-throws on a missing key, which crashes registry init, so
    // that trio is an ERROR. Class entries are all-optional; the playability
    // gate (HeroClass.allowed) is an initHeroes.json section, so its absence
    // warns. Parent kinds outside vanilla+this-mod can only warn - another
    // stacked mod may supply them.
    private static final String[] VANILLA_HERO_CLASSES = {
        "NONE", "WARRIOR", "MAGE", "ROGUE", "HUNTRESS",
        "ELF", "NECROMANCER", "GNOLL", "PRIEST", "DOCTOR"
    };

    private static void validateHeroesDesc(String modName, List<String> errors, List<String> warnings) {
        File dir = modFile(modName, "heroesDesc");
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }

        Set<String> knownClasses = new HashSet<>(Arrays.asList(VANILLA_HERO_CLASSES));
        Map<String, JSONObject> descKinds = new HashMap<>();
        for (File file : files) {
            if (!file.getName().toLowerCase().endsWith(".json")) {
                continue;
            }
            String kind = file.getName().substring(0, file.getName().length() - 5);
            String rel = "heroesDesc/" + file.getName();
            try {
                JSONObject desc = JsonHelper.readJsonFromStream(new FileInputStream(file), rel);
                descKinds.put(kind, desc);
                if (!desc.has("subClassOf")) {
                    knownClasses.add(kind);
                }
            } catch (Exception e) {
                // the generic json pass already reported the parse problem
            }
        }

        for (Map.Entry<String, JSONObject> entry : descKinds.entrySet()) {
            String kind = entry.getKey();
            JSONObject desc = entry.getValue();
            String rel = "heroesDesc/" + kind + ".json";

            if (desc.has("subClassOf")) {
                for (String required : new String[]{"title", "desc", "subClassOf"}) {
                    if (!desc.has(required)) {
                        errors.add(rel + ": subclass entry is missing \"" + required
                            + "\" - the registry throws on it at game start");
                    }
                }
                String parent = desc.optString("subClassOf", "");
                if (!knownClasses.contains(parent)) {
                    warnings.add(rel + ": subClassOf \"" + parent
                        + "\" is not a class of this mod (or vanilla) - needs the parent mod stacked to be selectable");
                }
            } else {
                boolean vanilla = Arrays.asList(VANILLA_HERO_CLASSES).contains(kind);
                if (!vanilla) {
                    File initHeroes = modFile(modName, "hero/initHeroes.json");
                    boolean hasSection = false;
                    if (initHeroes.isFile()) {
                        try {
                            JSONObject ih = JsonHelper.readJsonFromStream(
                                new FileInputStream(initHeroes), "hero/initHeroes.json");
                            hasSection = ih.has(kind);
                        } catch (Exception e) {
                            // unparseable initHeroes is the generic json pass's business
                        }
                    }
                    if (!hasSection) {
                        warnings.add(rel + ": class " + kind
                            + " has no hero/initHeroes.json section - it will not be selectable until one is added");
                    }
                }
            }
        }
    }

    // existence: mod dir first, then the builtin/active-mod resource
    // overlay. lua script refs resolve with an implicit ".lua" suffix
    // ("scripts/mobs/X" -> "scripts/mobs/X.lua"), like the script loader
    private static boolean modResourceExists(String modName, String path) {
        if (!BaseWebServer.isSafeResourcePath(path) || path.isEmpty()) {
            return false;
        }
        if (FileSystem.getExternalStorageFile(modName + "/" + path).isFile()) {
            return true;
        }
        if (!path.toLowerCase().endsWith(".lua")
            && FileSystem.getExternalStorageFile(modName + "/" + path + ".lua").isFile()) {
            return true;
        }
        try {
            return ModdingMode.isResourceExists(path);
        } catch (Exception e) {
            return false;
        }
    }

    // content: mod dir first, then the resource overlay stream
    private static byte[] readModResource(String modName, String path) throws IOException {
        File f = FileSystem.getExternalStorageFile(modName + "/" + path);
        if (f.isFile() && BaseWebServer.isInsideStorageRootAbs(f)) {
            return readFile(f);
        }
        try (InputStream in = ModdingMode.getInputStream(path)) {
            return readStream(in);
        } catch (Exception e) {
            throw new IOException("not found: " + path);
        }
    }

    // ------------------------------------------------------------------
    // io helpers
    // ------------------------------------------------------------------

    private static byte[] readFile(File file) throws IOException {
        return readStream(new FileInputStream(file));
    }

    private static byte[] readStream(InputStream in) throws IOException {
        try (ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) > 0) {
                buffer.write(chunk, 0, n);
            }
            return buffer.toByteArray();
        } finally {
            in.close();
        }
    }

    private static String relativeTo(File root, File file) {
        String rootPath = root.getAbsolutePath() + File.separator;
        String filePath = file.getAbsolutePath();
        if (filePath.startsWith(rootPath)) {
            return filePath.substring(rootPath.length());
        }
        return file.getName();
    }
}
