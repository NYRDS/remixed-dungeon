import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/**
 * l10n printf smoke test (QA round 2026-12-14, bd remixed-dungeon-b05v):
 * parses every locale strings_all.xml file under a res dir and runs each
 * string that carries positional specs (%n$...) through the REAL java
 * Formatter with typed dummy args (int for %d, double for %f/%e/%g, String
 * otherwise, index gaps filled as %s). Catches what tools/lint_lua_format.py's
 * static scan cannot see: cross-contaminated translations (ko
 * ShieldInfoTemplate was an Indonesian string with %1$c) and wrong
 * conversion types.
 *
 * Usage:
 *   javac -d /tmp/l10n_smoke_cls tools/l10n_smoke/L10nSmoke.java
 *   java -cp /tmp/l10n_smoke_cls L10nSmoke RemixedDungeon/src/main/res
 * Exit 0 = every positional string formats clean; prints FAIL lines and a
 * "formatted N positional strings, M failures" summary.
 *
 * Note: the dummy args are shape-correct, not content-correct (a string
 * that expects different content, e.g. an item name for %1$s, still
 * passes); this validates printf validity only.
 */
public class L10nSmoke {
    public static void main(String[] a) throws Exception {
        Pattern entry = Pattern.compile("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", Pattern.DOTALL);
        Pattern spec = Pattern.compile("%(\\d+)\\$\\s*[-#+ 0,(]*\\d*(?:\\.\\d+)?([a-zA-Z])");
        int bad = 0, total = 0;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(Paths.get(a[0]), "values*")) {
            for (Path dir : ds) {
                Path f = dir.resolve("strings_all.xml");
                if (!Files.exists(f)) continue;
                String xml = Files.readString(f);
                Matcher m = entry.matcher(xml);
                while (m.find()) {
                    String id = m.group(1), body = m.group(2)
                        .replace("\\n", "\n").replace("\\'", "'").replace("\\\"", "\"");
                    Matcher sm = spec.matcher(body);
                    List<Object> args = new ArrayList<>();
                    int max = 0;
                    Map<Integer,Character> conv = new HashMap<>();
                    while (sm.find()) {
                        int n = Integer.parseInt(sm.group(1));
                        conv.put(n, sm.group(2).charAt(0));
                        max = Math.max(max, n);
                    }
                    if (max == 0) continue;
                    total++;
                    for (int i = 1; i <= max; i++) {
                        char c = conv.getOrDefault(i, 's');
                        if (c == 'd') args.add((Object) 7);
                        else if (c == 'f' || c == 'e' || c == 'g') args.add((Object) 2.5);
                        else args.add((Object) ("arg" + i));
                    }
                    try {
                        String.format(Locale.ROOT, body, args.toArray());
                    } catch (Exception e) {
                        bad++;
                        System.out.println("FAIL " + dir.getFileName() + "/" + id + ": " + e);
                    }
                }
            }
        }
        System.out.println("formatted " + total + " positional strings, " + bad + " failures");
        System.exit(bad > 0 ? 1 : 0);
    }
}
