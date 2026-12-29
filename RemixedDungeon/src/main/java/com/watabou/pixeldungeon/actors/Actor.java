
package com.watabou.pixeldungeon.actors;

import com.google.common.collect.Multimap;
import com.google.common.collect.MultimapBuilder;
import com.nyrds.LuaInterface;
import com.nyrds.Packable;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKind;
import com.nyrds.pixeldungeon.ml.BuildConfig;
import com.nyrds.pixeldungeon.utils.CharsList;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.storage.FileSystem;
import com.nyrds.platform.util.TrackedRuntimeException;
import com.nyrds.util.Util;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.Statistics;
import com.watabou.pixeldungeon.actors.blobs.Blob;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.sprites.CharSprite;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.utils.Bundlable;
import com.watabou.utils.Bundle;
import com.watabou.utils.Random;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import lombok.val;
import org.jetbrains.annotations.NotNull;


public abstract class Actor implements Bundlable, NamedEntityKind {

    public static final float TICK = 1f;
    private static float realTimeMultiplier = 1f;

    private static ArrayList<Actor> npcActors;

    @Packable
    public float time;
    @Packable
    public float prevTime = -1;

    private boolean added = false;

    // insertion sequence number - the deterministic tie-break for scheduling
    // when two actors wake at the same time (identity hash order of the `all`
    // set is not reproducible across runs). Persisted: an actor restored from a
    // save must keep its place in the tie order, or play after a load diverges
    // from uninterrupted play.
    private int seqKey;

    // state-hash + queue audits read the deterministic tie-break order
    public int getSeqKey() {
        return seqKey;
    }

    public static void setRealTimeMultiplier(float realTimeMultiplier) {
        Actor.realTimeMultiplier = realTimeMultiplier;
    }

    protected abstract void act();

    private static final float SPEND_EMA_ALPHA = 0.1f;
    private float spendEma = 1f;

    // Debug-only: records each spend() call during one act() for the multiple-spend gate.
    // Refund-aware: a negative spend cancels the most recent positive entry (LIFO).
    private List<SpendEntry> debugSpendTrace;

    // Debug-only: one recorded spend() with its call-site frames. Amount is mutable so a later
    // refund can partially cancel it.
    private static final class SpendEntry {
        float amount;
        final String frames;
        SpendEntry(float amount, String frames) {
            this.amount = amount;
            this.frames = frames;
        }
    }

    // Debug-only: dedup set of double-spend signatures already written to the log, so each
    // unique call-site pattern is reported once instead of every tick.
    private static final Set<String> reportedDoubleSpends = Collections.synchronizedSet(new HashSet<>());
    private static final String DOUBLE_SPEND_LOG = "DoubleSpend.log";
    private static boolean doubleSpendLogFailed = false;

    public void spend(float d_t) {
        //GLog.debug("%s spend %4.1f", getEntityKind(), d_t);
        if(this instanceof Char) {
            if (d_t < 0.01) {
                GLog.debug("sus!");
            }
            if (d_t > 5) {
                GLog.debug("sus!");
            }
        }
        time += d_t;
        if (all.contains(this)) {
            pushTurnEntry(this);
        }
        spendEma = (1 - SPEND_EMA_ALPHA) * spendEma + SPEND_EMA_ALPHA * d_t;
        if (spendEma < 0.01) {
            GLog.debug("spendEma = %4.2f", spendEma);
        }
        if (BuildConfig.DEBUG && debugSpendTrace != null) {
            if (d_t > 0) {
                debugSpendTrace.add(new SpendEntry(d_t, captureFrames()));
            } else if (d_t < 0) {
                cancelSpend(-d_t); // refund: cancel matching positive charges LIFO
            }
        }
    }

    // Debug-only: cancels the most recent positive spend entries against a refund amount.
    private void cancelSpend(float refund) {
        while (refund > 1e-6f && !debugSpendTrace.isEmpty()) {
            int last = debugSpendTrace.size() - 1;
            SpendEntry entry = debugSpendTrace.get(last);
            if (entry.amount <= refund) {
                refund -= entry.amount;
                debugSpendTrace.remove(last);
            } else {
                entry.amount -= refund;
                refund = 0;
            }
        }
        // any leftover refund with no matching charge is discarded
    }

    // caveman: spend tracing is EXPENSIVE (Thread.getStackTrace + string build
    // per spend) and must be opt-in. Always-on in DEBUG builds it turned the
    // chess endgame turn-flood into a CPU spiral + 0.3GB/min allocation churn.
    public static boolean SPEND_TRACE_ENABLED = false;

    // Debug-only multiple-spend gate support. Called by Char.checkedAct() before act().
    public void resetSpendTrace() {
        if (BuildConfig.DEBUG && SPEND_TRACE_ENABLED) {
            if (debugSpendTrace == null) {
                debugSpendTrace = new ArrayList<>();
            } else {
                debugSpendTrace.clear();
            }
        }
    }

    // Debug-only: if this act() had more than one spend(), record it once per unique signature.
    // Signature is built from the trimmed spend entries so identical call sites dedup correctly
    // even when reached via different game-loop paths (turn-based vs realtime).
    public void reportDoubleSpendIfNew(String entityKind) {
        if (debugSpendTrace == null || debugSpendTrace.size() <= 1) {
            return;
        }
        String signature = buildSpendSignature(debugSpendTrace);
        if (!reportedDoubleSpends.add(signature)) {
            return; // already reported this pattern
        }
        StringBuilder block = new StringBuilder();
        block.append("=== ").append(entityKind).append(" double-spend (")
            .append(debugSpendTrace.size()).append(" spends) ===\n");
        for (SpendEntry entry : debugSpendTrace) {
            block.append(String.format("spend(%4.2f)", entry.amount))
                .append(entry.frames).append("\n");
        }
        GLog.debug(block.toString());
        appendDoubleSpendLog(block.toString());
    }

    // Signature ignores the spend amounts (which can vary with speed/buffs) and keeps only the
    // call-site frames, so the same bug is reported once regardless of numeric variation.
    private static String buildSpendSignature(List<SpendEntry> trace) {
        StringBuilder sb = new StringBuilder();
        for (SpendEntry entry : trace) {
            sb.append(entry.frames).append("\n--\n");
        }
        return sb.toString();
    }

    private static void appendDoubleSpendLog(String text) {
        if (doubleSpendLogFailed) {
            return;
        }
        try {
            File logFile = FileSystem.getExternalStorageFile(DOUBLE_SPEND_LOG);
            try (FileWriter w = new FileWriter(logFile, true)) {
                w.write(text);
                w.write("\n");
            }
        } catch (IOException e) {
            doubleSpendLogFailed = true;
        }
    }

    // Captures the call-site frames for a spend() call (without the amount, which lives on
    // SpendEntry and may be mutated by a later refund).
    private static String captureFrames() {
        StackTraceElement[] stack = Thread.currentThread().getStackTrace();
        StringBuilder sb = new StringBuilder();
        // stack[0] = getStackTrace, stack[1] = spend, stack[2+] = callers
        int count = 0;
        for (int i = 2; i < stack.length && count < 10; i++) {
            StackTraceElement frame = stack[i];
            if (isSpendTraceBoundary(frame)) {
                break;
            }
            if (frame.getClassName().startsWith("java.lang.Thread")) {
                continue;
            }
            sb.append("\n  at ").append(frame);
            count++;
        }
        return sb.toString();
    }

    // Stops capturing at the actor/game-loop boundary so identical bugs produce identical
    // signatures whether reached via processTurnBased or processReaTime.
    private static boolean isSpendTraceBoundary(StackTraceElement frame) {
        String cls = frame.getClassName();
        String method = frame.getMethodName();
        if (cls.equals("com.watabou.pixeldungeon.scenes.GameScene")) return true;
        if (cls.contains("GameLoop")) return true;
        if (cls.startsWith("java.util.concurrent")) return true;
        if (cls.equals("com.watabou.pixeldungeon.actors.Char") && method.equals("checkedAct")) return true;
        if (cls.equals("com.watabou.pixeldungeon.actors.Actor")
            && (method.equals("checkedAct") || method.equals("processTurnBased")
                || method.equals("processReaTime") || method.equals("process"))) return true;
        return false;
    }

    public void postpone(float d_t) {
        if (time < now + d_t) {
            time = now + d_t;
            if (all.contains(this)) {
                pushTurnEntry(this);
            }
        }
    }

    @LuaInterface
    public float cooldown() {
        return time - now;
    }

    @LuaInterface
    public void deactivateActor() {
        time = Util.BIG_FLOAT;
        Actor.remove(this);
    }

    @Override
    public void storeInBundle(Bundle bundle) {
        bundle.put(SEQ, seqKey);
    }

    @Override
    public void restoreFromBundle(Bundle bundle) {
        seqKey = bundle.optInt(SEQ, 0);
        reserveSeq(seqKey);
    }

    // the run-wide counter is part of the game state: keys already handed out to
    // actors that died before the save must not be reused below a live actor's key
    public static void reserveSeq(int used) {
        if (used > actorSeq) {
            actorSeq = used;
        }
    }

    public static int nextSeq() {
        return actorSeq + 1;
    }

    public static void resetSeq() {
        actorSeq = 0;
    }

    @Override
    public boolean dontPack() {
        return false;
    }

    // **********************
    // *** Static members ***

    private static final HashSet<Actor> all = new HashSet<>();

    // caveman: watchdog diagnostics - name actor explosions before they wedge
    // the turn loop (nextActor sorts `all` on every actor turn).
    public static boolean inQueue(Actor actor) {
        return actor != null && all.contains(actor);
    }

    public static int count() {
        return all.size();
    }

    // caveman: why is the turn loop spinning? min actor vs hero presence.
    // Profiling accumulators, set SCHED_PROFILING=true only from benches:
    // zero cost when disabled (the ?-guarded nanoTime is never evaluated).
    public static boolean SCHED_PROFILING = false;
    public static long schedNs;
    public static long actNs;
    public static long nextActorCalls;

    public static void resetProfiling() {
        schedNs = 0;
        actNs = 0;
        nextActorCalls = 0;
    }

    public static String queueState() {
        Actor min = null;
        for (Actor a : all) {
            if (min == null || a.time < min.time) {
                min = a;
            }
        }
        Hero hero = Dungeon.hero();
        boolean heroIn = hero != null && all.contains(hero);
        return "min=" + (min == null ? "null" : min.getClass().getSimpleName() + "@"
            + min.time + " alive=" + (min instanceof Char ? ((Char) min).isAlive() : "?"))
            + " heroIn=" + heroIn
            + " heroTime=" + (hero != null ? hero.time : -1f)
            + " heroAlive=" + (hero != null && hero.isAlive());
    }

    public static Map<String, Integer> classHistogram() {
        Map<String, Integer> hist = new HashMap<>();
        for (Actor a : all) {
            // TeaVM classlib has no Integer.sum - merge via an explicit lambda
            hist.merge(a.getClass().getSimpleName(), 1, (count, inc) -> count + inc);
        }
        return hist;
    }
    private static int actorSeq = 0;
    private static final String SEQ = "actor_seq";

    private static Actor current;

    private static float now = 0;

    {
        time = now;
    }

    // linkedHashValues: neighbor/target scans iterate this - set order would
    // make targeting ties nondeterministic
    public static final Multimap<Integer, Char> chars = MultimapBuilder.hashKeys().linkedHashSetValues().build();

    public static void clearActors() {
        now = 0;
        // actorSeq is NOT reset here: level switches restore actors from level
        // files with their keys, and fresh keys must stay above them. Only a new
        // run (Dungeon.reset) starts the counter over.
        chars.clear();
        turnQueue.clear();

        for (Actor a : all) {
            a.added = false;
        }

        all.clear();

        CharsList.reset();
        current = null;
    }

    public static void fixTime() {
        Hero hero = Dungeon.hero();

        if (hero.valid() && all.contains(hero)) {
            Statistics.duration = hero.actorTime();
        }

        // MP step 3 (bd 5mmz): pivot on the whole party - the slowest hero
        // defines `now`, so the clamp can never pull a hero's pending turn
        // forward. One hero: identical to the old active-hero pivot.
        float heroTime = Float.MAX_VALUE;
        for (Hero partyHero : Dungeon.heroes()) {
            if (partyHero.valid()) {
                heroTime = Math.min(heroTime, partyHero.actorTime());
            }
        }
        if (heroTime == Float.MAX_VALUE) {
            heroTime = hero.actorTime();
        }

        now = heroTime;

        for (Actor a : all) {
            if (a.time < now) {
                a.time = now;
            }
        }

        // every entry above is stale now - rebuild the turn queue (bd 4gn2)
        turnQueue.clear();
        for (Actor a : all) {
            pushTurnEntry(a);
        }
    }

    public static void init(@NotNull Level level) {
        clearActors();

        for (Hero partyHero : Dungeon.heroes()) {
            if (partyHero.valid()) {
                addDelayed(partyHero, -Float.MIN_VALUE);
            }
        }

        for (Mob mob : level.mobs) {
            mob.regenSprite();
            add(mob);
        }

        for (Blob blob : level.blobs.values()) {
            add(blob);
        }
    }

    public static void occupyCell(@NotNull Char ch) {
        if (ch.getPos() == Level.INVALID_CELL && !(ch instanceof DummyChar)) {
            throw new TrackedRuntimeException("trying to spawn mob in void");
        }
        chars.put(ch.getPos(), ch);
    }

    public static void freeCell(Char actor) {
        chars.remove(actor.getPos(), actor);
    }

    final public void next() {
        //Log.i("Main loop", String.format("next:\nNext: %s Current: %s", this, current));
        if (current == this) {
            //Log.i("Main loop", "next == current");

            current = null;
        }
    }

    private static void processReaTime(float elapsed) {

        now += elapsed * realTimeMultiplier;

        Actor next;
        while ((next = getNextActor(now)) != null) {

            //Log.i("Main loop", String.format("%s %4.2f %4.2f",next.getClass().getSimpleName(),now,next.time));

            //float timeBefore = next.time;

            current = next;
            EventCollector.setSessionData("actor", next.getEntityKind());
            next.act();
/*
			if(!(next.time>timeBefore)) {
				//Log.i("Main loop", String.format("%s %4.2f, time not increased!",next.getClass().getSimpleName(),next.time));
			}
*/
        }

    }

    protected void checkedAct(){
        act();
    }

    // MP lockstep contract (bd 5mmz S2d, vlzi step 3d): every early return
    // below is a PRESENTATION THROTTLE - it may delay when the next turn
    // runs, never what it computes. The simulation itself is pacing-free:
    // attacks/throws/zaps resolve at queue time (Char.meleeAnimated /
    // zapAnimated / Item.cast), sprite callbacks only release parked actors,
    // and no branch here reads wall-clock state (Hero.timeout()'s escape is
    // an opt-in accessibility limit, default off = Infinity).
    public static void processTurnBased(float elapsed) {
        Hero hero = Dungeon.hero();
        if(!hero.isAlive()) {
            if(Util.isDebug()) {
                return;
            }
            if (heroMotionInProgress() || motionInProgress()) {
                return;
            }
        }
        // action still in progress
        if (current == hero && !current.timeout()) {
            return;
        }

        if(GameScene.busy()) {
            return;
        }


        // caveman: the hero must be in the actor queue for this loop to ever
        // terminate (it exits at the hero's turn). heroless - chess loss ->
        // slot restore once raced world time 400k+ ticks: CPU pinned, log
        // flooded, UI frozen. park the world until the hero is re-queued.
        if (!inQueue(hero)) {
            return;
        }

        while ((current = (SCHED_PROFILING ? profiledNextActor() : nextActor())) != null) {
            now = current.time;

            if (hero.actorTime() > now + TICK * 2) {
                if (motionInProgress()) {
                    return;
                }
            }

            //GLog.debug("actor %s %4.1f hero: %4.1f now: %4.1f", current.getEntityKind(), current.time, hero.actorTime(), now);

            if (current != hero) {
                long t0 = SCHED_PROFILING ? System.nanoTime() : 0;
                current.checkedAct();
                if (SCHED_PROFILING) {
                    actNs += System.nanoTime() - t0;
                }
                // caveman: char that dodged die() (hp written below 0 in defenseProc
                // etc.) must not wedge the turn loop - dead Mob.act returns without
                // spend and would be picked forever
                if (current instanceof Char && !((Char) current).isAlive()) {
                    remove(current);
                }
                current = null;
                if(!hero.isAlive()) {
                    break;
                }
            } else {
                long t0 = SCHED_PROFILING ? System.nanoTime() : 0;
                current.checkedAct();
                if (SCHED_PROFILING) {
                    actNs += System.nanoTime() - t0;
                }
                break;
            }
        }
    }

    // SCHED_PROFILING only: wraps nextActor() with the scheduler-time counter
    private static Actor profiledNextActor() {
        long t0 = System.nanoTime();
        Actor next = nextActor();
        schedNs += System.nanoTime() - t0;
        nextActorCalls++;
        return next;
    }

    public static void process(float elapsed) {
        if (Dungeon.realtime()) {
            processReaTime(elapsed);
        } else {
            processTurnBased(elapsed);
        }
    }

    public static Actor getNextActor(float upTo) {

        var copyOfAll = all.toArray(new Actor[0]);

        Set<Char> toRemove = new HashSet<>();
        Actor next = null;

        chars.clear();

        //Log.i("Main loop","getNextActor");

        for (Actor actor : copyOfAll) {
            if (actor instanceof Char) {
                Char ch = (Char) actor;

                if (!ch.level().cellValid(ch.getPos())) {
                    actor.next();
                    toRemove.add(ch);
                }
            }
        }

        for (Char ch : toRemove) {
            ch.regenSprite();
        }

        // bd 4gn2: chars is maintained incrementally now - release the cells of
        // the removed chars or they linger as findChar ghosts after a switch
        // back to turn-based mode
        for (Char ch : toRemove) {
            freeCell(ch);
        }
        all.removeAll(toRemove);
        copyOfAll = all.toArray(new Actor[0]);

        // deterministic scan order (was HashSet order): time, then insertion seq
        Arrays.sort(copyOfAll, (a1, a2) -> {
            int result = Float.compare(a1.time, a2.time);
            return result != 0 ? result : Integer.compare(a1.seqKey, a2.seqKey);
        });


        for (Actor actor : copyOfAll) {

            boolean busy = false;

            //fill chars
            if (actor instanceof Char) {
                Char ch = (Char) actor;

                if (ch.hasSprite()) {
                    final CharSprite chSprite = ch.getSprite();

                    if (chSprite.doingSomething()) {
                        busy = true;
                    }
                }

                chars.put(ch.getPos(), ch);
            }

            //select actor to act
            if (actor.time < upTo) {
                upTo = actor.time;
                next = actor;
            }

            if (actor.time == upTo && !busy) {
                next = actor;
                //GLog.debug("not busy");
            }
        }

        Actor.now = upTo;

        return next;
    }

    // *******************************************************************
    // Turn-based queue (bd 4gn2): a lazy min-heap of (time, actor) entries
    // ordered by the exact comparator the per-actor-turn full sort used -
    // (time, hero-first, turnOffset, seqKey) - so the pop order is bit-for-
    // bit the order nextActor() produced before (bd vfs4/5mmz contracts).
    // Entries are pushed on add() and on every time change (spend/postpone/
    // fixTime); stale entries (actor removed, or its time moved on) are
    // discarded on peek. The winner is PEEKED, not popped: an actor whose
    // act() does not reschedule it (hero idle) stays the head, exactly like
    // the old copy+sort kept returning the same minimum. `all` remains the
    // authoritative membership set; the chars occupancy map is maintained
    // incrementally by add/remove/setPos (the old per-call refill replicated
    // what those already do).
    private static final PriorityQueue<QueueEntry> turnQueue = new PriorityQueue<>();

    private static final class QueueEntry implements Comparable<QueueEntry> {
        final float time;
        final Actor actor;

        QueueEntry(float time, Actor actor) {
            this.time = time;
            this.actor = actor;
        }

        @Override
        public int compareTo(@NotNull QueueEntry other) {
            int result = Float.compare(time, other.time);
            if (result != 0) {
                return result;
            }
            // caveman: exact ties fell to HashSet order - a pet could act
            // before the hero after a click. hero wins ties.
            boolean hero1 = actor instanceof Hero, hero2 = other.actor instanceof Hero;
            if (hero1 != hero2) {
                return hero1 ? -1 : 1;
            }
            if (hero1) {
                // MP step 3 (bd 5mmz, ruled 2026-12-07): two heroes acting at
                // the same time are separated by the per-hero start offset
                // drawn once from the seeded stream - the timeline decides
                // who acts first, not a stable "hero 1 always wins"
                int byOffset = Float.compare(((Hero) actor).getTurnOffset(), ((Hero) other.actor).getTurnOffset());
                if (byOffset != 0) {
                    return byOffset;
                }
            }
            // remaining ties fall back to insertion order, not set order
            return Integer.compare(actor.seqKey, other.actor.seqKey);
        }
    }

    private static void pushTurnEntry(Actor actor) {
        if (Dungeon.realtime()) {
            // realtime drains getNextActor(), never the turn queue - pushing
            // there would leak entries for the whole realtime session; a
            // realtime->turn-based switch rebuilds via the nextActor() net
            return;
        }
        turnQueue.add(new QueueEntry(actor.time, actor));
    }

    static Actor nextActor() {
        while (true) {
            while (!turnQueue.isEmpty()) {
                QueueEntry head = turnQueue.peek();
                Actor actor = head.actor;
                // membership, not the added flag: buffs ride in `all` with
                // added=false on some restore paths and still take turns
                if (all.contains(actor) && actor.time == head.time) {
                    // sprite catch-up for the actor about to act (was done for
                    // every actor on every scheduler call)
                    actor.useCell();
                    return actor;
                }
                turnQueue.poll();
            }
            if (all.isEmpty()) {
                return null;
            }
            // Safety net: a time write bypassed the hooks (fixTime mid-load,
            // a script writing actor.time directly). Rebuild from the
            // membership set; (time, seqKey) keys are unique per actor, so
            // the push order (HashSet iteration) cannot change the pop order.
            for (Actor a : all) {
                pushTurnEntry(a);
            }
        }
    }

    protected void useCell() {
    }

    protected boolean timeout() {
        return false;
    }

    public static void add(Actor actor) {
        add(actor, now);
    }

    public static void addDelayed(Actor actor, float delay) {
        add(actor, now + delay);
    }

    private static void add(Actor actor, float new_time) {
        actor.added = true;

        if (all.contains(actor)) {
            return;
        }

        register(actor);

        if(actor.time < new_time) {
            actor.time = new_time;
        }

        // bd 4gn2: the turn queue entry is pushed for the actor itself;
        // buffs/items registered below are pushed by their own add() when
        // attached, or picked up by the nextActor() safety-net rebuild
        pushTurnEntry(actor);

        if (actor instanceof Char) {
            Char ch = (Char) actor;

            CharsList.add(ch, ch.getId());

            chars.put(ch.getPos(), ch);
            // buffs and items are actors in the same queue - without a key their
            // ties fell back to set order
            for (Actor buff : ch.buffs()) {
                if (!all.contains(buff)) {
                    register(buff);
                    pushTurnEntry(buff);
                }
            }
            for (var item : ch.getBelongings()) {
                if (!all.contains(item)) {
                    register(item);
                    pushTurnEntry(item);
                }
            }
        }


    }

    // every queue insert goes through here so no actor sits in the queue with key 0
    private static void register(Actor actor) {
        if (actor.seqKey == 0) {
            actor.seqKey = ++actorSeq;
        } else if (actor.seqKey > actorSeq) {
            actorSeq = actor.seqKey;
        }
        all.add(actor);
    }

    public static void remove(Actor actor) {

        if (actor != null) {
            actor.next();
            actor.added = false;
            if (actor instanceof Char) {
                freeCell((Char) actor);
            }
            all.remove(actor);
        }
    }

    @LuaInterface
    public static boolean heroMotionInProgress() {
        for (Hero partyHero : Dungeon.heroes()) {
            if (partyHero.valid() && partyHero.getSprite().doingSomething()) {
                return true;
            }
        }
        return false;
    }

    @LuaInterface
    public static boolean motionInProgress() {
        for (Actor ch : all.toArray(new Actor[0])) {
            if (ch instanceof Char) {
                if (((Char) ch).getSprite().doingSomething()) {
                    return true;
                }
            }
        }

        return false;
    }

    // chars.values() concatenates per-cell collections; the cell-key map is a
    // HashMap over Integer keys (stable for identical content), but WITHIN a
    // cell the linked set order is the fill order. Consumers that pick or gate
    // on candidates must use this snapshot so the candidate order (and every
    // Random draw along it) is identical across twin runs (bd vfs4).
    @NotNull
    public static List<Char> charsDeterministic() {
        List<Char> snapshot = new ArrayList<>(chars.values());
        snapshot.sort((c1, c2) -> {
            int result = Integer.compare(c1.getPos(), c2.getPos());
            return result != 0 ? result : Integer.compare(c1.getSeqKey(), c2.getSeqKey());
        });
        return snapshot;
    }

    @LuaInterface
    public static Char getRandomChar() {
        var ret = Random.element(charsDeterministic());
        GLog.debug("selected %s at %d", ret.getEntityKind(), ret.getPos());
        return ret;
    }

    @LuaInterface
    public static Char findChar(int pos) {
        val ret = chars.get(pos);
        if (ret.isEmpty()) {
            return null;
        }

        for (val retChar:  ret) {
            if (retChar.isOnStage() && retChar.isAlive()) {
                return retChar;
            }
        }

        return null;
    }

    @LuaInterface
    public boolean myMove() {
        return current == this;
    }

    public static HashSet<Actor> all() {
        return all;
    }

    @LuaInterface
    public float actorTime() {
        return time;
    }

    @LuaInterface
    static public float localTime() {
        return now;
    }

    @Override
    public String name() {
        return getEntityKind();
    }

    @Override
    public String getEntityKind() {
        return getClass().getSimpleName();
    }

    public void testAct() {
        act();
    }

    public boolean isOnStage() {
        return added;
    }
}
