package com.nyrds.pixeldungeon.mechanics.buffs;

import com.nyrds.LuaInterface;
import com.nyrds.platform.EventCollector;
import com.nyrds.util.ModError;
import com.nyrds.util.ModdingMode;
import com.nyrds.util.Util;
import com.watabou.pixeldungeon.actors.buffs.Buff;
import com.watabou.pixeldungeon.actors.buffs.DummyBuff;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.utils.Bundle;
import java.util.HashSet;
import java.util.Set;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

@LuaInterface
public class BuffFactory {
    public static final String CHAMPION_OF_EARTH = "ChampionOfEarth";
    public static final String CHAMPION_OF_FIRE = "ChampionOfFire";
    public static final String CHAMPION_OF_WATER = "ChampionOfWater";
    public static final String CHAMPION_OF_AIR = "ChampionOfAir";
    public static final String ANESTHESIA = "Anesthesia";

    private static final Set<String> customBuffs = new HashSet<>();

    public static final String GASES_IMMUNITY = "GasesImmunity";

    // vanilla buff kinds; stable across the java -> lua migration (a dying
    // java class leaves the string behind, script Buff picks the kind up)
    public static final String BURNING = "Burning";
    public static final String BARKSKIN = "Barkskin";
    public static final String POISON = "Poison";
    public static final String FURY = "Fury";
    public static final String COMBO = "Combo";
    public static final String OOZE = "Ooze";
    public static final String HUNGER = "Hunger";
    // hunger thresholds (was Hunger.HUNGRY/Hunger.STARVING on the java class)
    public static final float HUNGER_HUNGRY = 280f;
    public static final float HUNGER_STARVING = 400f;

    // inert hunger-shaped instance for chars that never hunger (non-heroes,
    // NO_HUNGER facilitation): script-less Buff, bridges no-op on it
    private static final Buff hungerDummy = new Buff();

    public static Buff hungerDummy() {
        return hungerDummy;
    }
    public static final String REGENERATION = "Regeneration";
    public static final String MAGIC_REGENERATION = "ManaRegeneration";
    public static final String BLEEDING = "Bleeding";
    public static final String CHARM = "Charm";
    public static final String FROST = "Frost";
    public static final String SLEEP = "Sleep";
    public static final String LEVITATION = "Levitation";
    public static final String MIND_VISION = "MindVision";
    public static final String BLINDNESS = "Blindness";
    public static final String VERTIGO = "Vertigo";
    public static final String STUN = "Stun";
    public static final String PARALYSIS = "Paralysis";
    public static final String TERROR = "Terror";
    public static final String WEAKNESS = "Weakness";
    public static final String LIGHT = "Light";
    public static final String INVISIBILITY = "Invisibility";
    public static final String SHADOWS = "Shadows";
    public static final String SPEED = "Speed";
    public static final String CRIPPLE = "Cripple";
    public static final String AWARENESS = "Awareness";
    public static final String SNIPER_MARK = "SnipersMark";
    public static final String BLESSED = "Blessed";
    public static final String SLOW = "Slow";
    public static final String ROOTS = "Roots";
    public static final String AMOK = "Amok";

    public static final String HEALTH = "Health";
    public static final String ARMOR = "Armor";

	// ring buff kinds: live KindRingBuff kind strings, stable across the
	// rings' java -> lua migration (was new RingOfX().buff().getEntityKind())
	public static final String RING_OF_DETECTION = "artifactBuffDetection";
	public static final String RING_OF_EVASION = "artifactBuffEvasion";
	public static final String RING_OF_ACCURACY = "artifactBuffAccuracy";
	public static final String RING_OF_STONE_WALKING = "artifactBuffStoneWalking";
	public static final String RING_OF_POWER = "artifactBuffPower";
	public static final String RING_OF_ELEMENTS = "artifactBuffResistance";
	public static final String RING_OF_HAGGLING = "artifactBuffHaggling";
	public static final String RING_OF_SATIETY = "artifactBuffSatiety";
	public static final String RING_OF_HERBALISM = "artifactBuffHerbalism";


    static {
        // ancient (pre entityKind) saves packed script buffs as
        // ...mechanics.buffs.CustomBuff - alias the FQN to the merged class
        Bundle.addAlias(Buff.class, "com.nyrds.pixeldungeon.mechanics.buffs.CustomBuff");

        for(String buffFile: ModdingMode.listResources("scripts/buffs", (dir, name) -> name.endsWith(".lua"))) {
            customBuffs.add(buffFile.replace(".lua", Utils.EMPTY_STRING));
        }
    }

    private static boolean hasBuffForName(String name) {
        return customBuffs.contains(name);
    }

    public static Set<String> getAllBuffsNames() {
        return new HashSet<>(customBuffs);
    }

    @NotNull
    public static Buff getBuffByName(String name) {
        if(hasBuffForName(name)) {
            return new Buff(name);
        }

        if (!Util.isDebug()) {
            return DummyBuff.instance;
        }

        throw new ModError(name, new Exception("Unknown Buff:"+name));
    }

    /**
     * Gated resolver for save-restore: null unless the buff is known, never
     * a DummyBuff guess.
     */
    @Nullable
    public static Buff tryByName(String name) {
        if (!hasBuffForName(name)) {
            return null;
        }
        try {
            return getBuffByName(name);
        } catch (Exception e) {
            EventCollector.logException(e, name);
            return null;
        }
    }
}
