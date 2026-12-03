package com.nyrds.pixeldungeon.ai;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.mechanics.LuaScript;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKind;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.ModdingMode;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.utils.GLog;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.jetbrains.annotations.NotNull;

public class CustomMobAi extends MobAi implements AiState {

    final String scriptFile;

    private final LuaScript script;

    // scripts/ai file names by upper-cased tag - old saves carry java states'
    // all-caps tags ("THIEFFLEEING") that must resolve to the migrated
    // scripts/ai/<Name>.lua even though asset lookup is case-sensitive
    private static Map<String, String> aiScripts;

    CustomMobAi(String scriptFile) {
        this.scriptFile = resolveScriptName(scriptFile);
        script = new LuaScript("scripts/ai/" +this.scriptFile, this);
    }

    private static String resolveScriptName(String tag) {
        if (ModdingMode.isResourceExists("scripts/ai/" + tag + ".lua")) {
            return tag;
        }
        if (aiScripts == null) {
            aiScripts = new HashMap<>();
            for (String file : ModdingMode.listResources("scripts/ai", (dir, name) -> name.endsWith(".lua"))) {
                String name = file.substring(0, file.length() - 4);
                aiScripts.put(name.toUpperCase(Locale.ROOT), name);
            }
        }
        return aiScripts.getOrDefault(tag.toUpperCase(Locale.ROOT), tag);
    }

    // a broken mob AI must not kill the game: log and skip the turn instead of
    // letting the error escape into the update loop (fatal on the desktop runner)
    private void actGuarded(Char me) {
        try {
            script.run("act", me);
        } catch (Exception e) {
            EventCollector.logException(e, "CustomMobAi:" + scriptFile + ":act");
            GLog.toFile("mob ai error: script=%s handler=act : %s", scriptFile, e.getMessage());
        }
    }

    @Override
    public void act(@NotNull Char me) {
        actGuarded(me);
    }

    @Override
    public void gotDamage(Char me, NamedEntityKind src, int dmg) {
        try {
            script.run("gotDamage", me, src, dmg);
        } catch (Exception e) {
            EventCollector.logException(e, "CustomMobAi:" + scriptFile + ":gotDamage");
            GLog.toFile("mob ai error: script=%s handler=gotDamage : %s", scriptFile, e.getMessage());
        }
    }

	@Override
	@LuaInterface
	public String getTag() {
		return scriptFile;
	}

    @Override
    public String status(Char me) {
        return StringsManager.maybeId(script.runOptional("status","CustomAi:"+scriptFile, me));
    }
}
