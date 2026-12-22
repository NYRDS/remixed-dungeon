
package com.watabou.pixeldungeon.utils;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.ml.BuildConfig;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.util.PUtil;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.Util;
import com.watabou.noosa.InterstitialPoint;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.SneakyThrows;
import org.jetbrains.annotations.NotNull;

@LuaInterface
public class Utils {

    public static final String UNKNOWN = "unknown";
    public static final String EMPTY_STRING = "";
    public static final String[] EMPTY_STRING_ARRAY = new String[0];
    public static final String PLATFORM_ANDROID = "android";


    @NotNull
    private static final Class<?> strings = getR_Field("string");
    @NotNull
    private static final Class<?> stringArrays = getR_Field("array");

    @SneakyThrows
    static private Class<?> getR_Field(String field) {
        return Class.forName("com.nyrds.pixeldungeon.ml.R$" + field);
    }

    public static String capitalize(String str) {
        if(str.isEmpty()) {
            return str;
        }
        return Character.toUpperCase(str.charAt(0)) + str.substring(1);
    }

    public static String format(int StringFormatId, Object... args) {
        String formatString = null;
        try {
            formatString = StringsManager.getVar(StringFormatId);
            return format(formatString, args);
        } catch (Exception e) {
            EventCollector.logException(new RuntimeException(
                    "Format error for ID " + StringFormatId + " (\"" + formatString + "\")", e));
            return fallbackFormat(formatString != null ? formatString : "ID:" + StringFormatId, args);
        }
    }

    /**
     * Printf template, or a slot template when the text contains {@code {n}} / {@code {n:role}}.
     */
    public static String format(String format, Object... args) {
        if (format != null && format.indexOf('{') >= 0) {
            return Nlg.format(format, args);
        }
        return legacyFormat(format, args);
    }

    static String legacyFormat(String format, Object... args) {
        try {
            return String.format(Locale.ROOT, format, args);
        } catch (Exception e) {
            EventCollector.logException(new RuntimeException(
                    "Format error: \"" + format + "\"", e));
            return fallbackFormat(format, args);
        }
    }

    private static String fallbackFormat(String format, Object[] args) {
        if (format == null) {
            return EMPTY_STRING;
        }

        if (args != null && args.length > 0) {
            StringBuilder sb = new StringBuilder(format);
            sb.append(" [");
            for (int i = 0; i < args.length; i++) {
                sb.append(args[i]);
                if (i < args.length - 1) {
                    sb.append(", ");
                }
            }
            sb.append("]");
            return sb.toString();
        }
        return format;
    }
    public static String indefinite(String noun) {
        //In a pt_BR language(and another), there is no specific rule.
        if (StringsManager.getVar(R.string.Utils_IsIndefinte).equals("0")) {
            return noun;
        }

        if (noun.isEmpty()) {
            return "a";
        } else {
            String VOWELS = "aoeiu";
            return (VOWELS.indexOf(Character.toLowerCase(noun.charAt(0))) != -1 ? "an " : "a ") + noun;
        }
    }

    @SneakyThrows
    public static String[] getClassParams(String className, String paramName, String[] defaultValues, boolean warnIfAbsent) {

        if (className.isEmpty()) { // isEmpty() require api level 9
            return defaultValues;
        }

        Field field = paramField(stringArrays, className, paramName);
        if (field == null) {
            if (warnIfAbsent) {
                GLog.w("no definition for  %s_%s :(", className, paramName);
            }
            return defaultValues;
        }

        return StringsManager.getVars(field.getInt(null));
    }

    public static String getClassParam(String className, String paramName, String defaultValue, boolean warnIfAbsent) {
        if (className==null || className.isEmpty()) {
            return defaultValue;
        }

        Field field = paramField(strings, className, paramName);
        if (field == null) {
            if (Util.isDebug() && warnIfAbsent) {
                GLog.w("no definition for  %s_%s :(", className, paramName);
            }
            return defaultValue;
        }

        try {
            return StringsManager.getVar(field.getInt(null));
        } catch (Exception e) {
            EventCollector.logException(e);
        }

        return defaultValue;
    }

    // Class.getField scans the whole R table and a miss throws, on every item
    // constructed (three lookups each). Cache the resolution only - the value
    // is still read through StringsManager, so a language or mod change is
    // picked up. Concurrent: levels generate on the loader thread.
    private static final ConcurrentHashMap<String, Field> paramFields = new ConcurrentHashMap<>();
    private static final Set<String> absentParams =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    private static Field paramField(Class<?> owner, String className, String paramName) {
        String key = className + "_" + paramName;

        Field field = paramFields.get(key);
        if (field == null && !absentParams.contains(key)) {
            try {
                field = owner.getField(key);
                paramFields.put(key, field);
            } catch (NoSuchFieldException e) {
                absentParams.add(key);
            }
        }
        return field;
    }

    public static int genderFromString(String sGender) {
        int gender = Utils.NEUTER;

        if (sGender.equals("masculine")) {
            gender = Utils.MASCULINE;
        }
        if (sGender.equals("feminine")) {
            gender = Utils.FEMININE;
        }
        return gender;
    }

    public static final int NEUTER = 0;
    public static final int MASCULINE = 1;
    public static final int FEMININE = 2;


    public static boolean canUseClassicFont(String localeCode) {
        return !(localeCode.startsWith("ko")
                || localeCode.startsWith("zh")
                || localeCode.startsWith("ja")
                || localeCode.startsWith("tr")
                || localeCode.startsWith("el"));
    }

    @SafeVarargs
    public static<T> boolean isOneOf(T value, T... array ) {
        for (T item:array) {
            if(value.equals(item)) {
                return true;
            }
        }
        return false;
    }

    public static int max(int a, int b, int c) {
        return Math.max(a,Math.max(b,c));
    }
    public static int min(int a, int b, int c) {
        return Math.min(a,Math.min(b,c));
    }


    public static float max(float a, float b, float c) {
        return Math.max(a,Math.max(b,c));
    }
    public static float min(float a, float b, float c) {
        return Math.min(a,Math.min(b,c));
    }

    public static boolean differentVersions(String v1, String v2) {
        try {
            Pattern p = Pattern.compile("\\d+(\\.\\d+)?");
            Matcher m = p.matcher(v1);
            if (m.find()) {
                v1 = m.group();
            }


            m = p.matcher(v2);
            if (m.find()) {
                v2 = m.group();
            }

            return !v1.equals(v2);

        } catch (Exception e) {
            EventCollector.logException(e);
        }
        return false;
    }

    public static void printStackTrace() {
        Throwable e = new Throwable();

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        PrintStream ps = new PrintStream(baos);
        e.printStackTrace(ps);
        ps.close();
        PUtil.slog("stacktrace", baos.toString());
    }

    public static boolean isAndroid() {
        //noinspection ConstantValue
        return BuildConfig.FLAVOR_platform.equals(PLATFORM_ANDROID);
    }

    public static boolean isRussianLanguage() {
        return "ru".equals(com.nyrds.pixeldungeon.game.GamePreferences.uiLanguage());
    }
    
    public static class SpuriousReturn implements InterstitialPoint {

        @Override
        public void returnToWork(boolean result) {
            EventCollector.logException(new Exception(String.format("Spurious returnTo %b", result)));
        }
    }
}
