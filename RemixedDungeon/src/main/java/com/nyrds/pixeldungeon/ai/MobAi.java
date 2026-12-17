package com.nyrds.pixeldungeon.ai;


import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.mechanics.LuaScript;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKind;
import com.nyrds.pixeldungeon.utils.CharsList;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.ModdingMode;
import com.watabou.pixeldungeon.Challenges;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.utils.Random;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.jetbrains.annotations.NotNull;

/**
 * The script AI state (scripts/ai/&lt;Name&gt;.lua): every stock state is lua
 * now, so the former abstract java-state base and its sole child CustomMobAi
 * are folded together here.
 */
@LuaInterface
public class MobAi implements AiState {

    private static final Map<String, AiState> aiStateInstances = new HashMap<>();

    final String scriptFile;

    private final LuaScript script;

    // scripts/ai file names by upper-cased tag - old saves carry java states'
    // all-caps tags ("THIEFFLEEING") that must resolve to the migrated
    // scripts/ai/<Name>.lua even though asset lookup is case-sensitive
    private static Map<String, String> aiScripts;

    public MobAi(String scriptFile) {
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
            EventCollector.logException(e, "MobAi:" + scriptFile + ":act");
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
            EventCollector.logException(e, "MobAi:" + scriptFile + ":gotDamage");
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

    @Override
    public void onDie(@NotNull Char me) { // do nothing, we are dead already...
    }

    @LuaInterface
    public static void seekRevenge(Char me, NamedEntityKind src) {
        if(src == me) { //no selfharm
            return;
        }

        if (me.isPet() && !(src instanceof Char)) { // pets keep their orders and follow through sourceless damage (DoT ticks, gas, traps)
            return;
        }

        Hero traitor = heroAggressor(me, src);
        if (traitor != null) {
            onHeroHarmedKin(traitor, me);
        }

        if (src instanceof Char && !me.friendly((Char)src)) {
            me.setEnemy((Char) src);
        } else {
            if(!me.getEnemy().valid()) {
                me.setEnemy(chooseEnemy(me, 1.25f));
            }
        }

        if (me.isEnemyInFov()) {
            me.setState(MobAi.getStateByTag("Hunting"));
        } else {
            me.setTarget(me.respawnCell(me.level()));
            me.setState(MobAi.getStateByTag("Wandering"));
        }
    }

    // resolves the hero behind a damage source: direct hero hits carry the hero,
    // wands and thrown potions carry the item (its owner is the thrower)
    private static Hero heroAggressor(Char me, NamedEntityKind src) {
        Char attacker = CharsList.DUMMY;
        if (src instanceof Char) {
            attacker = (Char) src;
        } else if (src instanceof Item) {
            attacker = ((Item) src).getOwner();
        }
        if (attacker instanceof Hero && attacker != me && !me.isPet()
                && ((Hero) attacker).getHeroClass().friendlyTo(me.getEntityKind())) {
            return (Hero) attacker;
        }
        return null;
    }

    // hero damaged a mob his class list marks as kin (gnoll hero vs gnolls):
    // betrayal - the whole level's kin turns on him. Wands and spells skip
    // defenceProc, so class-kin never aggro through the plain revenge path.
    // Public for CharUtils.lightningProc, whose damage src is the LIGHTNING
    // kind (kept for resistance math) and carries no caster.
    public static void onHeroHarmedKin(@NotNull Hero hero, @NotNull Char victim) {
        if (victim == hero || victim.isPet() || !(victim instanceof Mob)) {
            return;
        }
        if (!hero.getHeroClass().friendlyTo(victim.getEntityKind())) {
            return;
        }
        for (Mob mob : hero.level().getCopyOfMobsArray()) {
            if (mob.isPet() || !hero.getHeroClass().friendlyTo(mob.getEntityKind())) {
                continue;
            }
            mob.setState(MobAi.getStateByTag("Hunting"));
            mob.setTarget(hero.getPos());
            mob.setEnemy(hero);
            mob.notice();
        }
    }

    @LuaInterface
    public static Char chooseNearestChar(@NotNull Char me) {

        Char bestEnemy = CharsList.DUMMY;
        int dist = me.level().getLength();

        // deterministic candidate order (bd vfs4): nearest-ties resolved by set
        // order were run-dependent
        for (Char chr : Actor.charsDeterministic()) {

            if(chr==me) {
                continue;
            }

            if(chr.invisible>0) {
                continue;
            }

            if (me.level().fieldOfView[chr.getPos()]) {
                int candidateDist = me.level().distance(me.getPos(), chr.getPos());
                if (candidateDist < dist) {
                    bestEnemy = chr;
                    dist = candidateDist;
                }
            }
        }

        return bestEnemy;
    }


    @LuaInterface
    public static Char chooseEnemy(@NotNull Char me, float attentionFactor) {

        attentionFactor *= me.getAttentionFactor();
        attentionFactor *= GameLoop.getDifficultyFactor();

        Char bestEnemy = CharsList.DUMMY;
        int dist = me.level().getLength();

        // deterministic candidate order (bd vfs4): the Random.Int gating below
        // draws once per candidate, so iteration order IS part of the seeded
        // draw stream - identity-hash order made twins diverge
        for (Char chr : Actor.charsDeterministic()) {

            if(chr.invisible>0) {
                continue;
            }

            if (me.level().fieldOfView[chr.getPos()]) {
                if (!me.friendly(chr)) {
                    int candidateDist = me.level().distance(me.getPos(), chr.getPos());
                    if (candidateDist < dist) {
                        if(Random.Int((int) ((candidateDist + chr.stealth())/attentionFactor
                                                        + (chr.isFlying() ? 2 : 0))) == 0) {
                            bestEnemy = chr;
                            dist = candidateDist;
                        }
                    }
                }
            }
        }

        return bestEnemy;
    }

    @LuaInterface
    public static void huntEnemy(@NotNull Char me) {

        final Char enemy = me.getEnemy();

        if (enemy.valid()) {
            me.enemySeen = true;
            final int enemyPos = enemy.getPos();

            me.setTarget(enemyPos);
            me.notice();
            me.setState(getStateByTag("Hunting"));

            if (me.getOwnerId()==me.getId() && Dungeon.isChallenged(Challenges.SWARM_INTELLIGENCE)) {
                for (Mob mob : me.level().getCopyOfMobsArray()) {
                    if (me != mob && !mob.friendly(enemy)) {
                        mob.setEnemy(enemy);
                        mob.setTarget(enemyPos);
                        mob.notice();
                        mob.setState(getStateByTag("Hunting"));
                    }
                }
            }
        }
    }

    @LuaInterface
    public static boolean returnToOwnerIfTooFar(@NotNull Char me, int maxDist) {
        final Level level = me.level();
        final int ownerPos = me.getOwnerPos();

        if(     level.distance(me.getPos(), ownerPos)>maxDist
            &&  level.distance(me.getTarget(), ownerPos)>maxDist
        ) {
            me.setTarget(ownerPos);
            me.setState(getStateByTag("Wandering"));

            me.doStepTo(me.getTarget());
            return true;
        }
        return false;
    }

    public static @NotNull AiState getStateByTag(@NotNull String stateTag) {
        String tag = stateTag.toUpperCase(Locale.ROOT);
        AiState aiState = aiStateInstances.get(tag);

        if (aiState != null) {
            return aiState;
        }

        aiState = new MobAi(stateTag);

        aiStateInstances.put(tag, aiState);

        return aiState;
    }
}
