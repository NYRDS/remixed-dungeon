

package com.watabou.utils;

import com.nyrds.LuaInterface;
import com.nyrds.generated.BundleHelper;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.util.TrackedRuntimeException;
import com.nyrds.util.Util;
import com.watabou.pixeldungeon.utils.GLog;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import lombok.SneakyThrows;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.luaj.vm2.io.BinNode;
import org.luaj.vm2.io.RpdBin;

/**
 * Save-data bundle (bd 12rw, v2): the facade API is unchanged, but the
 * backend is a light typed tree (BinNode from the luaj fork) with an RPDB
 * binary wire instead of org.json + stringified JSON.
 *
 * Compat contract, same as always from the caller's view:
 * - reads accept RPDB containers AND legacy gzip/JSON saves AND cleartext
 *   JSON (magic detection in {@link #read(InputStream)});
 * - {@link #Bundle(String)} still parses JSON text (premium settings, legacy
 *   strings) through {@link #nodeFromJson(JSONObject)};
 * - getters replicate the org.json coercion rules the old backend had
 *   (getInt truncates doubles, optString stringifies scalars, put(key, null
 *   String) removes the key, floats store as doubles, getMap boxes to JSON
 *   natives);
 * - debug builds still write cleartext JSON (nodeToJson) so save files stay
 *   human-readable in dev.
 */
public class Bundle {

    private static final String CLASS_NAME     = "__className";
    private static final String ENTITY_KIND    = "entityKind";
    private static final String ENTITY_SYSTEM  = "entitySystem";

    private static final Map<String, String> aliases = new HashMap<>();

    // system tag -> kind resolver, filled at game boot by the entity factories
    private static final Map<String, Function<String, Bundlable>> entityResolvers = new HashMap<>();

    public static void registerEntityResolver(String system, Function<String, Bundlable> resolver) {
        entityResolvers.put(system, resolver);
    }

    private BinNode data;

    public Bundle() {
        data = BinNode.object(8);
    }

    public Bundle(String data) throws JSONException {
        this.data = nodeFromJson(Util.sanitizeJson(data));
    }

    public Bundle(JSONObject data) {
        this.data = nodeFromJson(data);
    }

    public Bundle(BinNode node) {
        this.data = node;
    }

    @SneakyThrows
    public void mergeWith(JSONObject data) {
        if (this.data == null) {
            this.data = BinNode.object(data.length());
        }
        BinNode merged = nodeFromJson(data);
        for (int i = 0; i < merged.count; i++) {
            this.data.put(merged.keys[i], merged.values[i]);
        }
    }

    public String serialize() {
        return nodeToJson(data, 0);
    }

    public String toJson() {
        return serialize();
    }

    public boolean isNull() {
        return data == null;
    }

    private BinNode child(String key) {
        if (data == null) {
            return null;
        }
        BinNode n = data.get(key);
        return n == null || n.isNull() ? null : n;
    }

    public boolean contains(String key) {
        return child(key) != null;
    }

    private static boolean asBoolean(BinNode n, boolean def) {
        if (n == null) {
            return def;
        }
        switch (n.tag) {
            case BinNode.T_TRUE:
                return true;
            case BinNode.T_FALSE:
                return false;
            case BinNode.T_STRING:
                return "true".equalsIgnoreCase(n.str);
            default:
                return def;
        }
    }

    private static double asDouble(BinNode n, double def) {
        if (n == null) {
            return def;
        }
        switch (n.tag) {
            case BinNode.T_INT:
            case BinNode.T_LONG:
                return n.i;
            case BinNode.T_DOUBLE:
                return n.d;
            case BinNode.T_STRING:
                try {
                    return Double.parseDouble(n.str);
                } catch (NumberFormatException e) {
                    return def;
                }
            default:
                return def;
        }
    }

    private static int asInt(BinNode n, int def) {
        if (n == null) {
            return def;
        }
        switch (n.tag) {
            case BinNode.T_INT:
                return (int) n.i;
            case BinNode.T_LONG:
                return (int) n.i;
            case BinNode.T_DOUBLE:
                return (int) n.d;
            case BinNode.T_STRING:
                try {
                    return Integer.parseInt(n.str.trim());
                } catch (NumberFormatException e) {
                    return def;
                }
            default:
                return def;
        }
    }

    private static String asString(BinNode n, String def) {
        if (n == null) {
            return def;
        }
        switch (n.tag) {
            case BinNode.T_STRING:
                return n.str;
            case BinNode.T_INT:
                return Integer.toString((int) n.i);
            case BinNode.T_LONG:
                return Long.toString(n.i);
            case BinNode.T_DOUBLE:
                return Double.toString(n.d);
            case BinNode.T_TRUE:
                return "true";
            case BinNode.T_FALSE:
                return "false";
            default:
                return def;
        }
    }

    public boolean getBoolean(String key) {
        return optBoolean(key, false);
    }

    public boolean optBoolean(String key, boolean val) {
        return asBoolean(child(key), val);
    }

    public int getInt(String key) {
        return optInt(key, 0);
    }

    public int optInt(String key, int val) {
        return asInt(child(key), val);
    }

    public float optFloat(String key, float val) {
        return (float) asDouble(child(key), val);
    }

    public float getFloat(String key) {
        return (float) asDouble(child(key), Double.NaN);
    }

    public String optString(String key, String defVal) {
        return asString(child(key), defVal);
    }

    /** entityKind tag this entry was saved with, null when absent. */
    public String entityKind() {
        return asString(child(ENTITY_KIND), null);
    }

    public String getString(String key) {
        return optString(key, "");
    }

    public Bundle getBundle(String key) {
        if (data == null) {
            return new Bundle((BinNode) null);
        }
        BinNode n = data.get(key);
        return new Bundle(n != null && n.tag == BinNode.T_OBJECT ? n : null);
    }

    @Nullable
    private Bundlable get() {
        String clName = "no_class";
        try {
            clName = optString(CLASS_NAME,clName);
            if (aliases.containsKey(clName)) {
                clName = aliases.get(clName);
            }

            restoring.set(restoring.get() + 1);
            try {
                Bundlable object = resolveByEntityKind();
                if (object == null) {
                    object = resolveByDerivedKind(clName);
                }
                if (object == null) {
                    object = (Bundlable) Class.forName(clName).newInstance();
                }

                BundleHelper.UnPack(object, this);
                object.restoreFromBundle(this);
                return object;
            } finally {
                restoring.set(restoring.get() - 1);
            }

        } catch (Exception e) {
            if(Util.isDebug()) {
                throw new TrackedRuntimeException(e);
            }
            EventCollector.logException(e, clName);
            return null;
        }
    }

    // nesting depth of objects being built from a bundle: a constructor that
    // rolls random stats (Mob level) must skip the roll here - the bundle
    // overwrites the stat anyway, and the draw would move the game RNG stream
    // by an amount that depends on how many objects a load happens to build.
    // ThreadLocal: the level loader thread and the logic thread can restore
    // at once - a plain shared counter would let one side's finally drop the
    // flag to 0 while the other is still building objects (bd swhl)
    private static final ThreadLocal<Integer> restoring = ThreadLocal.withInitial(() -> 0);

    public static boolean isRestoring() {
        return restoring.get() > 0;
    }

    @Nullable
    private Bundlable resolveByEntityKind() {
        String system = optString(ENTITY_SYSTEM, null);
        if (system == null) {
            return null;
        }
        String kind = optString(ENTITY_KIND, null);
        if (kind == null) {
            return null;
        }
        Function<String, Bundlable> resolver = entityResolvers.get(system);
        if (resolver == null) {
            return null;
        }
        return resolver.apply(kind);
    }

    // fixed priority for legacy (untagged) entries; systems with no cross-kind
    // collisions today, so any deterministic order is correct. "glyph" first:
    // glyph/enchantment kinds are nested in item bundles and must never lose a
    // name collision with an item/mob kind (sets are disjoint today).
    private static final String[] RESOLVER_PRIORITY = {"glyph", "mob", "item", "buff", "levelObject", "blob"};

    /**
     * Legacy bundles carry no entityKind: derive the kind from the stored FQN
     * (strip package, then nested-class tail) and try every system's resolver.
     * Resolvers are strictly gated - they return null for unknown kinds, never
     * a guess - so an unresolvable kind falls through to the FQN path.
     */
    @Nullable
    private Bundlable resolveByDerivedKind(String className) {
        // exact name first: addKindAlias targets are real kind strings with a
        // dot ("Sungrass.Seed") that must not read as a package separator in
        // the derivation below
        Bundlable exact = tryResolvers(className);
        if (exact != null) {
            return exact;
        }

        String kind;
        int lastDot = className.lastIndexOf('.');
        if (lastDot < 0) {
            // bare name: an addKindAlias target
            kind = className;
        } else {
            kind = className.substring(lastDot + 1);
        }
        int nested = kind.lastIndexOf('$');
        if (nested >= 0) {
            kind = kind.substring(nested + 1);
        }
        return tryResolvers(kind);
    }

    @Nullable
    private Bundlable tryResolvers(String kind) {
        for (String system : RESOLVER_PRIORITY) {
            Function<String, Bundlable> resolver = entityResolvers.get(system);
            if (resolver == null) {
                continue;
            }
            Bundlable resolved = resolver.apply(kind);
            if (resolved != null) {
                return resolved;
            }
        }
        return null;
    }

    @NotNull
    public <T extends Bundlable> T opt(String key, T defaultValue) {
        Object ret = get(key);
        if(ret != null) {
            return (T)ret;
        }

        return defaultValue;
    }

    @Nullable
    public Bundlable get(String key) {
        BinNode n = child(key);
        if (n != null && n.tag == BinNode.T_OBJECT) {
            return new Bundle(n).get();
        }
        return null;
    }


    public <E extends Enum<E>> E getEnum(String key, Class<E> enumClass, E defaultValue) {
        try {
            return Enum.valueOf(enumClass, optString(key, ""));
        } catch (Exception e) {
            EventCollector.logException(e);
            return defaultValue;
        }
    }

    public <E extends Enum<E>> E getEnum(String key, Class<E> enumClass) {
        return getEnum(key, enumClass, enumClass.getEnumConstants()[0]);
    }

    @NotNull
    public int[] getIntArray(String key) {
        BinNode n = child(key);
        if (n == null) {
            return new int[0];
        }
        if (n.tag == BinNode.T_INT_ARRAY) {
            return n.ia.clone();
        }
        if (n.tag == BinNode.T_ARRAY) {
            // org.json path coerced every element (optInt per index)
            int[] result = new int[n.itemCount];
            for (int i = 0; i < n.itemCount; i++) {
                result[i] = asInt(n.items[i], 0);
            }
            return result;
        }
        return new int[0];
    }

    @NotNull
    public boolean[] getBooleanArray(String key) {
        BinNode n = child(key);
        if (n == null) {
            return new boolean[0];
        }
        if (n.tag == BinNode.T_BOOL_ARRAY) {
            return n.ba.clone();
        }
        if (n.tag == BinNode.T_ARRAY) {
            boolean[] result = new boolean[n.itemCount];
            for (int i = 0; i < n.itemCount; i++) {
                result[i] = asBoolean(n.items[i], false);
            }
            return result;
        }
        return new boolean[0];
    }

    @NotNull
    public String[] getStringArray(String key) {
        BinNode n = child(key);
        if (n == null) {
            return new String[0];
        }
        if (n.tag == BinNode.T_STRING_ARRAY) {
            return n.sa.clone();
        }
        if (n.tag == BinNode.T_ARRAY) {
            // legacy JSON threw on a non-string element, discarding the whole
            // read - keep that shape
            String[] result = new String[n.itemCount];
            for (int i = 0; i < n.itemCount; i++) {
                BinNode e = n.items[i];
                if (e == null || e.tag != BinNode.T_STRING) {
                    return new String[0];
                }
                result[i] = e.str;
            }
            return result;
        }
        return new String[0];
    }

    @NotNull
    public <T extends Bundlable> Collection<T> getCollection(String key, Class<T> type) {
        List<T> list = new ArrayList<>();

        BinNode n = child(key);
        if (n == null || n.tag != BinNode.T_ARRAY) {
            return list;
        }
        // legacy JSON threw on a non-object element, discarding the whole read
        for (int i = 0; i < n.itemCount; i++) {
            BinNode e = n.items[i];
            if (e == null || e.tag != BinNode.T_OBJECT) {
                return new ArrayList<>();
            }
            Object storedObject = new Bundle(e).get();
            if (storedObject != null) {
                list.add(type.cast(storedObject));
            }
        }

        return list;
    }

    public void put(String key, boolean value) {
        data.put(key, BinNode.of(value));
    }

    public void put(String key, int value) {
        data.put(key, BinNode.of(value));
    }

    public void put(String key, float value) {
        if(Float.isInfinite(value)) {
            value = Util.BIG_FLOAT;
            //EventCollector.logException(key+" is infinity");
        }

        if(Float.isNaN(value)) {
            value = Util.BIG_FLOAT;
            //EventCollector.logException(key+" is NaN");
        }

        data.put(key, BinNode.of((double) value));
    }

    public void put(String key, String value) {
        if (value == null) {
            // org.json put(key, null) removed the key - keep that shape
            data.remove(key);
            return;
        }
        data.put(key, BinNode.of(value));
    }

    public void put(String key, Bundle bundle) {
        if (bundle == null || bundle.data == null) {
            data.remove(key);
            return;
        }
        data.put(key, bundle.data);
    }

    public void put(String key, Bundlable object) {
        if (object != null && !object.dontPack()) {
            data.put(key, bundleFor(object).data);
        }
    }

    @LuaInterface
    public void putEntity(String key, Bundlable object) {
        put(key,object);
    }

    public void put(String key, Enum<?> value) {
        if (value != null) {
            data.put(key, BinNode.of(value.name()));
        }
    }

    public void put(String key, Integer[] array) {
        BinNode n = new BinNode();
        n.tag = BinNode.T_INT_ARRAY;
        n.ia = new int[array.length];
        for (int i = 0; i < array.length; i++) {
            // org.json stored null entries as nulls, and optInt(i) read them
            // back as 0 - fold that here
            n.ia[i] = array[i] != null ? array[i] : 0;
        }
        data.put(key, n);
    }

    public void put(String key, int[] array) {
        BinNode n = new BinNode();
        n.tag = BinNode.T_INT_ARRAY;
        n.ia = array;
        data.put(key, n);
    }

    public void put(String key, boolean[] array) {
        BinNode n = new BinNode();
        n.tag = BinNode.T_BOOL_ARRAY;
        n.ba = array;
        data.put(key, n);
    }

    public void put(String key, String[] array) {
        boolean hasNull = false;
        for (String s : array) {
            if (s == null) {
                hasNull = true;
                break;
            }
        }
        if (hasNull) {
            // legacy: a null element made getStringArray() throw and return
            // empty - encode as a node array so the strict reader keeps that
            BinNode n = BinNode.array(array.length);
            for (String s : array) {
                n.add(s != null ? BinNode.of(s) : BinNode.nullNode());
            }
            data.put(key, n);
            return;
        }
        BinNode n = new BinNode();
        n.tag = BinNode.T_STRING_ARRAY;
        n.sa = array;
        data.put(key, n);
    }


    public void put(String key, Collection<? extends Bundlable> collection) {
        try {
            BinNode n = BinNode.array(collection.size());
            for (Bundlable object : collection) {
                if (!object.dontPack()) {
                    n.add(bundleFor(object).data);
                }
            }
            data.put(key, n);
        } catch (Exception e) {
            EventCollector.logException(e);
        }
    }

    @SneakyThrows
    private static Bundle bundleFor(Bundlable object) {
        Bundle bundle = new Bundle();
        bundle.put(CLASS_NAME, object.getClass().getName());

        String entityKind = object.getEntityKind();
        if (entityKind != null) {
            bundle.put(ENTITY_KIND, entityKind);
        }
        String entitySystem = object.getEntitySystem();
        if (entitySystem != null) {
            bundle.put(ENTITY_SYSTEM, entitySystem);
        }

        object.storeInBundle(bundle);
        BundleHelper.Pack(object, bundle);
        return bundle;
    }

    @SneakyThrows
    public <T> void put(String key, Map<String, T> map) {
        BinNode n = BinNode.object(map.size());
        for (Map.Entry<String,T> entry: map.entrySet()) {
            n.put(entry.getKey(), nodeFromObject(entry.getValue()));
        }
        data.put(key, n);
    }

    @SneakyThrows
    public <T> Map<String,T> getMap(String key) {
        Map<String,T> ret = new HashMap<>();

        BinNode n = child(key);
        if (n == null || n.tag != BinNode.T_OBJECT) {
            return ret;
        }

        for (int i = 0; i < n.count; i++) {
            BinNode v = n.values[i];
            Object boxed;
            switch (v.tag) {
                case BinNode.T_STRING:
                    boxed = v.str;
                    break;
                case BinNode.T_TRUE:
                case BinNode.T_FALSE:
                    boxed = v.tag == BinNode.T_TRUE;
                    break;
                case BinNode.T_INT:
                    boxed = (int) v.i;
                    break;
                case BinNode.T_LONG:
                    boxed = v.i;
                    break;
                case BinNode.T_DOUBLE:
                    boxed = v.d;
                    break;
                default:
                    boxed = v;
            }
            //noinspection unchecked
            ret.put(n.keys[i], (T) boxed);
        }

        return ret;
    }

    private static final int GZIP_BUFFER_SIZE = 4096;

    private static final byte[] GZIP_MAGIC = {(byte) 0x1f, (byte) 0x8b};

    public static Bundle read(InputStream stream) {
        try {
            java.io.PushbackInputStream pb = new java.io.PushbackInputStream(stream, 2);
            byte[] header = new byte[2];
            int read = pb.read(header);
            pb.unread(header, 0, read);

            boolean gzipped = read == 2 && header[0] == GZIP_MAGIC[0] && header[1] == GZIP_MAGIC[1];
            InputStream in = gzipped ? new GZIPInputStream(pb, GZIP_BUFFER_SIZE) : pb;

            ByteArrayOutputStream all = new ByteArrayOutputStream(GZIP_BUFFER_SIZE);
            byte[] buf = new byte[GZIP_BUFFER_SIZE];
            int n;
            while ((n = in.read(buf)) > 0) {
                all.write(buf, 0, n);
            }
            byte[] payload = all.toByteArray();

            BinNode node = RpdBin.decode(payload);
            if (node != null) {
                return new Bundle(node);
            }

            // legacy: JSON text (gzipped release saves, cleartext dev saves)
            JSONObject json = (JSONObject) new JSONTokener(new String(payload, StandardCharsets.UTF_8)).nextValue();
            return new Bundle(json);
        } catch (Exception e) {
            if (e instanceof IOException) {
                EventCollector.logEvent("save_io_exception");
            }
            EventCollector.logException(e);
            return new Bundle();
        }
    }

    @SneakyThrows
    public static void write(Bundle bundle, OutputStream stream) {
        if(Util.isDebug()) { //cleartext for debugging
            java.io.BufferedWriter writer = new java.io.BufferedWriter(new java.io.OutputStreamWriter(stream));
            writer.write(nodeToJson(bundle.data, 2));
            writer.close();
            return;
        }

        byte[] raw = RpdBin.encode(bundle.data);
        java.io.BufferedWriter writer = new java.io.BufferedWriter(
                new java.io.OutputStreamWriter(new GZIPOutputStream(stream, GZIP_BUFFER_SIZE), StandardCharsets.ISO_8859_1));
        for (byte b : raw) {
            writer.write(b & 0xFF);
        }
        writer.close();
    }

    /**
     * Serialize a fully-built bundle to save bytes: RPDB binary container,
     * gzipped, cleartext JSON in debug mode - same as {@link #write}. The
     * tree is immutable data at this point, so this is safe off the game
     * thread (SaveIO phase B).
     */
    @SneakyThrows
    public static byte[] writeBytes(Bundle bundle) {
        long encodeStart = System.nanoTime();
        if (Util.isDebug()) { //cleartext for debugging
            String json = nodeToJson(bundle.data, 2);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(GZIP_BUFFER_SIZE);
            java.io.BufferedWriter writer = new java.io.BufferedWriter(new java.io.OutputStreamWriter(bytes));
            writer.write(json);
            writer.close();
            GLog.toFile("save-perf: encode json=%dms gzip=0ms raw=%d out=%d",
                    (System.nanoTime() - encodeStart) / 1000000, json.length(), bytes.size());
            return bytes.toByteArray();
        }

        byte[] raw = RpdBin.encode(bundle.data);
        long gzipStart = System.nanoTime();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(GZIP_BUFFER_SIZE);
        GZIPOutputStream gz = new GZIPOutputStream(bytes, GZIP_BUFFER_SIZE);
        gz.write(raw);
        gz.close();
        GLog.toFile("save-perf: encode bin=%dms gzip=%dms raw=%d out=%d",
                (gzipStart - encodeStart) / 1000000,
                (System.nanoTime() - gzipStart) / 1000000,
                raw.length, bytes.size());
        return bytes.toByteArray();
    }

    // ------------------------------------------------------------- converters

    /** org.json tree -> BinNode (legacy saves, Bundle(String), mergeWith). */
    static BinNode nodeFromJson(JSONObject json) {
        BinNode n = BinNode.object(json.length());
        for (Iterator<String> it = json.keys(); it.hasNext(); ) {
            String key = it.next();
            n.put(key, nodeFromJsonAny(json.opt(key)));
        }
        return n;
    }

    private static BinNode nodeFromJsonAny(Object o) {
        if (o == null || o == JSONObject.NULL) {
            return BinNode.nullNode();
        }
        if (o instanceof JSONObject) {
            return nodeFromJson((JSONObject) o);
        }
        if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            BinNode n = BinNode.array(a.length());
            for (int i = 0; i < a.length(); i++) {
                n.add(nodeFromJsonAny(a.opt(i)));
            }
            return n;
        }
        if (o instanceof Boolean) {
            return BinNode.of((Boolean) o);
        }
        if (o instanceof Integer) {
            return BinNode.of((int) (Integer) o);
        }
        if (o instanceof Long) {
            return BinNode.of((Long) o);
        }
        if (o instanceof Number) {
            return BinNode.of(((Number) o).doubleValue());
        }
        return BinNode.of(String.valueOf(o));
    }

    /** BinNode -> JSON text (debug cleartext saves, serialize()). */
    static String nodeToJson(BinNode n, int indent) {
        StringBuilder sb = new StringBuilder(256);
        writeJson(n, indent, 0, sb);
        return sb.toString();
    }

    private static void jsonIndent(StringBuilder sb, int indent, int depth) {
        if (indent <= 0) {
            return;
        }
        sb.append('\n');
        for (int i = 0; i < indent * depth; i++) {
            sb.append(' ');
        }
    }

    private static void writeJson(BinNode n, int indent, int depth, StringBuilder sb) {
        if (n == null || n.isNull()) {
            sb.append("null");
            return;
        }
        switch (n.tag) {
            case BinNode.T_OBJECT:
                sb.append('{');
                for (int i = 0; i < n.count; i++) {
                    if (i > 0) {
                        sb.append(',');
                    }
                    jsonIndent(sb, indent, depth + 1);
                    jsonString(n.keys[i], sb);
                    sb.append(indent > 0 ? ": " : ':');
                    writeJson(n.values[i], indent, depth + 1, sb);
                }
                if (n.count > 0) {
                    jsonIndent(sb, indent, depth);
                }
                sb.append('}');
                break;
            case BinNode.T_ARRAY:
                sb.append('[');
                for (int i = 0; i < n.itemCount; i++) {
                    if (i > 0) {
                        sb.append(',');
                    }
                    jsonIndent(sb, indent, depth + 1);
                    writeJson(n.items[i], indent, depth + 1, sb);
                }
                if (n.itemCount > 0) {
                    jsonIndent(sb, indent, depth);
                }
                sb.append(']');
                break;
            case BinNode.T_STRING:
                jsonString(n.str, sb);
                break;
            case BinNode.T_INT:
                sb.append((int) n.i);
                break;
            case BinNode.T_LONG:
                sb.append(n.i);
                break;
            case BinNode.T_DOUBLE:
                // org.json wrote integral doubles as longs
                double d = n.d;
                if (!Double.isNaN(d) && !Double.isInfinite(d) && d == Math.rint(d)
                        && d <= Long.MAX_VALUE && d >= Long.MIN_VALUE) {
                    sb.append((long) d);
                } else if (Double.isNaN(d) || Double.isInfinite(d)) {
                    sb.append("null");
                } else {
                    sb.append(Double.toString(d));
                }
                break;
            case BinNode.T_TRUE:
                sb.append("true");
                break;
            case BinNode.T_FALSE:
                sb.append("false");
                break;
            case BinNode.T_INT_ARRAY:
                sb.append('[');
                for (int i = 0; i < n.ia.length; i++) {
                    if (i > 0) {
                        sb.append(',');
                    }
                    sb.append(n.ia[i]);
                }
                sb.append(']');
                break;
            case BinNode.T_BOOL_ARRAY:
                sb.append('[');
                for (int i = 0; i < n.ba.length; i++) {
                    if (i > 0) {
                        sb.append(',');
                    }
                    sb.append(n.ba[i]);
                }
                sb.append(']');
                break;
            case BinNode.T_STRING_ARRAY:
                sb.append('[');
                for (int i = 0; i < n.sa.length; i++) {
                    if (i > 0) {
                        sb.append(',');
                    }
                    jsonString(n.sa[i], sb);
                }
                sb.append(']');
                break;
        }
    }

    private static void jsonString(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
    }

    private static BinNode nodeFromObject(Object o) {
        if (o == null) {
            return BinNode.nullNode();
        }
        if (o instanceof Boolean) {
            return BinNode.of((Boolean) o);
        }
        if (o instanceof Integer) {
            return BinNode.of((int) (Integer) o);
        }
        if (o instanceof Long) {
            return BinNode.of((Long) o);
        }
        if (o instanceof Number) {
            return BinNode.of(((Number) o).doubleValue());
        }
        if (o instanceof String) {
            return BinNode.of((String) o);
        }
        return BinNode.of(String.valueOf(o));
    }

    public static void addAlias(Class<?> cl, String alias) {
        aliases.put(alias, cl.getName());
    }

    /** alias an old stored class name to a factory kind string (script/data entities) */
    public static void addKindAlias(String kind, String alias) {
        aliases.put(alias, kind);
    }
}
