

package com.watabou.utils;

import com.nyrds.LuaInterface;
import com.nyrds.generated.BundleHelper;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.util.TrackedRuntimeException;
import com.nyrds.util.Util;
import com.watabou.pixeldungeon.utils.GLog;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PushbackInputStream;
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

    private final JSONObject data;

    public Bundle() {
        this(new JSONObject());
    }

    public Bundle(String data) throws JSONException {
        this.data = Util.sanitizeJson(data);
    }

    public Bundle(JSONObject data) {
        this.data = data;
    }

    @SneakyThrows
    public void mergeWith(JSONObject data) {
        for (Iterator<String> it = data.keys(); it.hasNext(); ) {
            String key = it.next();
            this.data.put(key, data.get(key));
        }
    }

    public String serialize() {
        return data.toString();
    }
    
    public String toJson() {
        return data.toString();
    }

    public boolean isNull() {
        return data == null;
    }

    public boolean contains(String key) {
        return !data.isNull(key);
    }

    public boolean getBoolean(String key) {
        return data.optBoolean(key);
    }

    public boolean optBoolean(String key, boolean val) {
        return data.optBoolean(key, val);
    }

    public int getInt(String key) {
        return data.optInt(key);
    }

    public int optInt(String key, int val) {
        return data.optInt(key, val);
    }

    public float optFloat(String key, float val) {
        return (float) data.optDouble(key, val);
    }

    public float getFloat(String key) {
        return (float) data.optDouble(key);
    }

    public String optString(String key, String defVal) {
        return data.optString(key, defVal);
    }

    /** entityKind tag this entry was saved with, null when absent. */
    public String entityKind() {
        return data.optString(ENTITY_KIND, null);
    }

    public String getString(String key) {
        return data.optString(key);
    }

    public Bundle getBundle(String key) {
        return new Bundle(data.optJSONObject(key));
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
        String system = data.optString(ENTITY_SYSTEM, null);
        if (system == null) {
            return null;
        }
        String kind = data.optString(ENTITY_KIND, null);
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
        JSONObject obj = data.optJSONObject(key);
        if (obj != null) {
            return new Bundle(obj).get();
        }
        return null;
    }


    public <E extends Enum<E>> E getEnum(String key, Class<E> enumClass, E defaultValue) {
        try {
            return Enum.valueOf(enumClass, data.getString(key));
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
        try {
            JSONArray array = data.getJSONArray(key);

            int length = array.length();
            int[] result = new int[length];
            for (int i = 0; i < length; i++) {
                result[i] = array.optInt(i);
            }
            return result;
        } catch (Exception e) {
            return new int[0];
        }
    }

    @NotNull
    public boolean[] getBooleanArray(String key) {
        try {
            JSONArray array = data.getJSONArray(key);
            int length = array.length();
            boolean[] result = new boolean[length];
            for (int i = 0; i < length; i++) {
                result[i] = array.getBoolean(i);
            }
            return result;
        } catch (Exception e) {
            return new boolean[0];
        }
    }

    @NotNull
    public String[] getStringArray(String key) {
        try {
            JSONArray array = data.getJSONArray(key);
            int length = array.length();
            String[] result = new String[length];
            for (int i = 0; i < length; i++) {
                result[i] = array.getString(i);
            }
            return result;
        } catch (Exception e) {
            return new String[0];
        }
    }

    @NotNull
    public <T extends Bundlable> Collection<T> getCollection(String key, Class<T> type) {
        List<T> list = new ArrayList<>();

        try {
            JSONArray array = data.getJSONArray(key);
            for (int i = 0; i < array.length(); i++) {
                Object storedObject = new Bundle(array.getJSONObject(i)).get();
                if (storedObject != null) {
                    list.add(type.cast(storedObject));
                }
            }
        } catch (Exception e) {
            return new ArrayList<>();
        }

        return list;
    }

    @SneakyThrows
    public void put(String key, boolean value) {
        data.put(key, value);
    }

    @SneakyThrows
    public void put(String key, int value) {
        data.put(key, value);
    }

    @SneakyThrows
    public void put(String key, float value) {
        if(Float.isInfinite(value)) {
            value = Util.BIG_FLOAT;
            //EventCollector.logException(key+" is infinity");
        }

        if(Float.isNaN(value)) {
            value = Util.BIG_FLOAT;
            //EventCollector.logException(key+" is NaN");
        }

        data.put(key, value);
    }

    @SneakyThrows
    public void put(String key, String value) {
        data.put(key, value);
    }

    @SneakyThrows
    public void put(String key, Bundle bundle) {
        data.put(key, bundle.data);
    }

    @SneakyThrows
    public void put(String key, Bundlable object) {
        if (object != null && !object.dontPack()) {
            data.put(key, bundleFor(object).data);
        }
    }

    @LuaInterface
    public void putEntity(String key, Bundlable object) {
        put(key,object);
    }

    @SneakyThrows
    public void put(String key, Enum<?> value) {
        if (value != null) {
            data.put(key, value.name());
        }
    }

    @SneakyThrows
    public void put(String key, Integer[] array) {
        JSONArray jsonArray = new JSONArray();
        for (int i = 0; i < array.length; i++) {
            jsonArray.put(i, array[i]);
        }
        data.put(key, jsonArray);
    }

    @SneakyThrows
    public void put(String key, int[] array) {
        JSONArray jsonArray = new JSONArray();
        for (int i = 0; i < array.length; i++) {
            jsonArray.put(i, array[i]);
        }
        data.put(key, jsonArray);
    }

    @SneakyThrows
    public void put(String key, boolean[] array) {
        JSONArray jsonArray = new JSONArray();
        for (int i = 0; i < array.length; i++) {
            jsonArray.put(i, array[i]);
        }
        data.put(key, jsonArray);
    }

    @SneakyThrows
    public void put(String key, String[] array) {
        JSONArray jsonArray = new JSONArray();
        for (int i = 0; i < array.length; i++) {
            jsonArray.put(i, array[i]);
        }
        data.put(key, jsonArray);
    }


    public void put(String key, Collection<? extends Bundlable> collection) {
        try {
            JSONArray array = new JSONArray();
            for (Bundlable object : collection) {
                if (!object.dontPack()) {
                    array.put(bundleFor(object).data);
                }
            }
            data.put(key, array);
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
        JSONObject object = new JSONObject();
        for (Map.Entry<String,T> entry: map.entrySet()) {
            object.put(entry.getKey(),entry.getValue());
        }
        data.put(key,object);
    }

    @SneakyThrows
    public <T> Map<String,T> getMap(String key) {
        Map<String,T> ret = new HashMap<>();

        if(data.isNull(key)) {
            return ret;
        }

        JSONObject object = data.getJSONObject(key);

        Iterator<String> oi = object.keys();
        while(oi.hasNext()) {
            String name = oi.next();
            //noinspection unchecked
            ret.put(name, (T)object.get(name));
        }

        return ret;
    }

    private static final int GZIP_BUFFER_SIZE = 4096;

    public static Bundle read(InputStream stream) {

        try {
            BufferedReader reader;

            PushbackInputStream pb = new PushbackInputStream(stream, 2);

            byte[] header = new byte[2];
            pb.unread(header, 0, pb.read(header));

            if (header[0] == (byte) 0x1f && header[1] == (byte) 0x8b) {
                reader = new BufferedReader(new InputStreamReader(new GZIPInputStream(pb, GZIP_BUFFER_SIZE)));
            } else {
                reader = new BufferedReader(new InputStreamReader(pb));
            }

            StringBuilder jsonDef = new StringBuilder();

            String line = reader.readLine();

            while (line != null) {
                jsonDef.append(line);
                line = reader.readLine();
            }
            reader.close();

            JSONObject json = (JSONObject) new JSONTokener(jsonDef.toString()).nextValue();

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
            BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(stream));
            writer.write(bundle.data.toString(2));
            writer.close();
            return;
        }

        BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(stream, GZIP_BUFFER_SIZE)));
        writer.write(bundle.serialize());
        writer.close();
    }

    /**
     * Serialize a fully-built bundle to save bytes (gzip, cleartext in debug
     * mode - same as {@link #write}). The tree is immutable data at this point,
     * so this is safe off the game thread (SaveIO phase B).
     */
    @SneakyThrows
    public static byte[] writeBytes(Bundle bundle) {
        long jsonStart = System.nanoTime();
        String json = Util.isDebug() ? bundle.data.toString(2) : bundle.serialize();
        long gzipStart = System.nanoTime();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(GZIP_BUFFER_SIZE);
        if (Util.isDebug()) { //cleartext for debugging
            BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(bytes));
            writer.write(json);
            writer.close();
        } else {
            BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(bytes, GZIP_BUFFER_SIZE)));
            writer.write(json);
            writer.close();
        }
        GLog.toFile("save-perf: encode json=%dms gzip=%dms raw=%d out=%d",
                (gzipStart - jsonStart) / 1000000,
                (System.nanoTime() - gzipStart) / 1000000,
                json.length(), bytes.size());
        return bytes.toByteArray();
    }

    public static void addAlias(Class<?> cl, String alias) {
        aliases.put(alias, cl.getName());
    }

    /** alias an old stored class name to a factory kind string (script/data entities) */
    public static void addKindAlias(String kind, String alias) {
        aliases.put(alias, kind);
    }
}
