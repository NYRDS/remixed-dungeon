package com.watabou.pixeldungeon.actors;



import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.ai.MobAi;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.ModQuirks;
import com.nyrds.pixeldungeon.items.CustomItem;
import com.nyrds.pixeldungeon.items.Treasury;
import com.nyrds.pixeldungeon.items.common.ItemFactory;
import com.nyrds.pixeldungeon.levels.cellCondition;
import com.nyrds.pixeldungeon.levels.objects.LevelObject;
import com.nyrds.pixeldungeon.mechanics.CommonActions;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKind;
import com.nyrds.pixeldungeon.mechanics.PetInventoryManager;
import com.nyrds.pixeldungeon.mechanics.buffs.BuffFactory;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.ml.actions.Ascend;
import com.nyrds.pixeldungeon.ml.actions.Attack;
import com.nyrds.pixeldungeon.ml.actions.CharAction;
import com.nyrds.pixeldungeon.ml.actions.Descend;
import com.nyrds.pixeldungeon.ml.actions.Examine;
import com.nyrds.pixeldungeon.ml.actions.Expel;
import com.nyrds.pixeldungeon.ml.actions.Interact;
import com.nyrds.pixeldungeon.ml.actions.InteractObject;
import com.nyrds.pixeldungeon.ml.actions.MapItemAction;
import com.nyrds.pixeldungeon.ml.actions.Move;
import com.nyrds.pixeldungeon.ml.actions.OpenChest;
import com.nyrds.pixeldungeon.ml.actions.Order;
import com.nyrds.pixeldungeon.ml.actions.PickUp;
import com.nyrds.pixeldungeon.ml.actions.Push;
import com.nyrds.pixeldungeon.ml.actions.Steal;
import com.nyrds.pixeldungeon.ml.actions.Taunt;
import com.nyrds.pixeldungeon.ml.actions.Unlock;
import com.nyrds.pixeldungeon.mobs.common.BlinkAwayFromChar;
import com.nyrds.pixeldungeon.mobs.common.MobFactory;
import com.nyrds.pixeldungeon.utils.CharsList;
import com.nyrds.pixeldungeon.utils.ItemsList;
import com.nyrds.pixeldungeon.windows.HBox;
import com.nyrds.pixeldungeon.windows.ScriptedWindow;
import com.nyrds.pixeldungeon.windows.VHBox;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.audio.Sample;
import com.nyrds.platform.util.StringsManager;
import com.watabou.gltextures.TextureCache;
import com.watabou.noosa.Camera;
import com.watabou.noosa.Image;
import com.watabou.noosa.tweeners.AlphaTweener;
import com.watabou.pixeldungeon.Assets;
import com.watabou.pixeldungeon.Badges;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.DungeonTilemap;
import com.watabou.pixeldungeon.ResultDescriptions;
import com.watabou.pixeldungeon.actors.buffs.Buff;
import com.watabou.pixeldungeon.actors.buffs.CharModifier;
import com.watabou.pixeldungeon.actors.buffs.ItemAction;
import com.watabou.pixeldungeon.actors.hero.Belongings;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.effects.CellEmitter;
import com.watabou.pixeldungeon.effects.Effects;
import com.watabou.pixeldungeon.effects.Identification;
import com.watabou.pixeldungeon.effects.Lightning;
import com.watabou.pixeldungeon.effects.Pushing;
import com.watabou.pixeldungeon.effects.Speck;
import com.watabou.pixeldungeon.effects.particles.PurpleParticle;
import com.watabou.pixeldungeon.effects.particles.ShadowParticle;
import com.watabou.pixeldungeon.effects.particles.ShaftParticle;
import com.watabou.pixeldungeon.effects.particles.SparkParticle;
import com.watabou.pixeldungeon.items.EquipableItem;
import com.watabou.pixeldungeon.items.Gold;
import com.watabou.pixeldungeon.items.Heap;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.levels.Terrain;
import com.watabou.pixeldungeon.levels.traps.Electricity;
import com.watabou.pixeldungeon.mechanics.Ballistica;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.sprites.CharSprite;
import com.watabou.pixeldungeon.sprites.MissileSprite;
import com.watabou.pixeldungeon.ui.BuffIndicator;
import com.watabou.pixeldungeon.ui.Icons;
import com.watabou.pixeldungeon.ui.RedButton;
import com.watabou.pixeldungeon.ui.Window;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Nlg;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.pixeldungeon.windows.ResurrectHelper;
import com.watabou.pixeldungeon.windows.elements.CharTitle;
import com.watabou.utils.Callback;
import com.watabou.utils.Random;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.luaj.vm2.LuaValue;


public class CharUtils {

    @LuaInterface
    static public boolean isVisible(@Nullable Char ch) {

        if (Dungeon.isLoading()) {
            return false;
        }

        if (ch == null) {
            return false;
        }

        if (!ch.level().cellValid(ch.getPos())) {
            EventCollector.logException("Checking visibility on invalid cell");
            return false;
        }

        return Dungeon.isCellVisible(ch.getPos());
    }

    public static void checkDeathReport(Char attacker, @NotNull Char victim, String desc) {
        if (!victim.isAlive() && Dungeon.isPlayerHero(victim)) {
            // the attacker entity: the {0:indef}/{0:obj} role of the locale
            // template asks the stored forms and the language rules
            Dungeon.fail(Utils.format(ResultDescriptions.getDescription(ResultDescriptions.Reason.MOB),
                    attacker, Dungeon.depth));
            GLog.raw(GLog.NEGATIVE + Nlg.msg(StringsManager.maybeId(desc), attacker.getGender(), attacker));
        }
    }

    public static void lightningProc(@NotNull Char caster, int targetCell, int damage) {

        int[] points = {caster.getPos(), targetCell};
        GameScene.addToMobLayer(new Lightning(points));

        Char enemy = Actor.findChar(targetCell);

        if (enemy == null) {
            return;
        }

        if (enemy.level().water[enemy.getPos()] && !enemy.isFlying()) {
            damage *= 2;
        }

        enemy.damage(damage, Electricity.INSTANCE);

        if (caster instanceof Hero) {
            // the LIGHTNING damage kind is kept for resistance math, so the
            // caster is unattributable in Char.damage - kin betrayal for hero
            // casts (gnoll hero lightning spells) is triggered here instead
            MobAi.onHeroHarmedKin((Hero) caster, enemy);
        }

        enemy.getSprite().centerEmitter().burst(SparkParticle.FACTORY, 3);
        enemy.getSprite().flash();

        if (enemy == Dungeon.hero()) {
            Camera.main.shake(2, 0.3f);
        }
    }

    @LuaInterface
    public static boolean canDoOnlyRangedAttack(@NotNull Char attacker, @NotNull Char enemy) {
        return !attacker.adjacent(enemy)
                && Ballistica.cast(attacker.getPos(), enemy.getPos(), false, true) == enemy.getPos();
    }

    @LuaInterface
    public static boolean steal(@NotNull Char thief, @NotNull Char victim) {

        if (!thief.adjacent(victim)) {
            return false;
        }

        if (victim.getBelongings().isBackpackEmpty()) {
            return false;
        }

        Item item = victim.getBelongings().randomUnequipped();
        GLog.raw(GLog.WARNING + Nlg.msg("Char_Stole", thief.getGender(), thief, item, victim));
        item.detachAll(victim.getBelongings().backpack);
        thief.collect(item);

        victim.onActionTarget(CommonActions.MAC_STEAL, thief);

        return true;
    }

    // disarm of the deleted Monk family (mob-lua migration, batch 17b):
    // 1/6 per slot to strip weapon or left hand; knuckles and cursed
    // gear stay put
    @LuaInterface
    public static boolean disarm(@NotNull Char disarmer, @NotNull Char victim) {
        Belongings.Slot[] slots = { Belongings.Slot.WEAPON, Belongings.Slot.LEFT_HAND };
        for (Belongings.Slot slot : slots) {
            if (Random.Int(6) != 0) {
                continue;
            }
            EquipableItem weapon = victim.getItemFromSlot(slot);

            if (!"Knuckles".equals(weapon.getEntityKind()) && !weapon.isCursed() && victim.getBelongings().drop(weapon)) {
                GLog.w(StringsManager.getVar(R.string.Monk_Disarm), disarmer, weapon);
                return true;
            }
        }
        return false;
    }

    // extra-attack-anim bridge for lua mobs (Monk kick): lua can't hand
    // java a closure as a Callback - the coercion yields null silently -
    // so the sprite callback is built java-side.
    // MP lockstep (bd 5mmz S2d): turn-based, the attack resolves HERE in
    // queue order and the anim only releases the parked actor on completion
    // (or immediately when the sprite lacks the anim). Realtime keeps the
    // legacy resolve-on-anim-callback pacing.
    @LuaInterface
    public static void extraAttack(@NotNull Char ch, String anim) {
        if (Dungeon.realtime()) {
            // legacy realtime pacing, unchanged (incl. the silent no-op when
            // the sprite lacks the anim)
            ch.getSprite().playExtra(anim, ch::onAttackComplete);
            return;
        }

        ch.onAttackComplete();
        if (ch.getSprite().hasExtra(anim)) {
            ch.getSprite().playExtra(anim, ch::next);
        } else {
            ch.next();
        }
    }

    // Wraith spawn moved here from the deleted Wraith class (mob-lua migration,
    // batch 7): cursed heaps (tomb/skeleton) and Shadow Lord summon wraiths.
    private static final float WRAITH_SPAWN_DELAY = 2f;

	// price math of the deleted WndPriest/WndFortuneTeller, for the lua
	// Healer/FortuneTeller: base gold, scaled by difficulty, Haggler discount
	@LuaInterface
	public static int goldPrice(@NotNull Char buyer, int base) {
		int price = (int) (base * GameLoop.getDifficultyFactor());
		if (buyer.hasBuff(BuffFactory.RING_OF_HAGGLING)) {
			price *= 0.9;
		}
		return price;
	}

	// the deleted WndPriest.doHeal for a single patient
	@LuaInterface
	public static void healPatient(@NotNull Char patient) {
		Item.heal(patient, 1.0f);
		patient.hunger().satisfy(BuffFactory.HUNGER_STARVING);

		if (patient instanceof Mob && patient.getEntityKind().equals("Brute")) {
			Badges.validateGnollUnlocked();
		}
	}

	// the deleted WndFortuneTeller identify click (Item.identifyItem)
	@LuaInterface
	public static void identifyItem(@NotNull Char chr, @NotNull Item item) {
		GameScene.addToMobLayer(new Identification(chr.getSprite().center().offset(0, -16)));

		item.identify();
		GLog.i(Utils.format(R.string.ScrollOfIdentify_Info1, item));

		Badges.validateItemLevelAcquired(item);
	}

	@LuaInterface
	public static int countUnidentified(@NotNull Char chr) {
		int count = 0;
		for (Item item : chr.getBelongings()) {
			if (!item.isIdentified()) {
				count++;
			}
		}
		return count;
	}

	@LuaInterface
	public static Mob spawnWraithAt(Level level, int pos) {
        Mob wraith = MobFactory.mobByName(MobFactory.WRAITH);

        if (!wraith.canSpawnAt(level, pos)) {
            return null;
        }

        wraith.setPos(pos);
        wraith.setState(MobAi.getStateByTag("Hunting"));
        level.spawnMob(wraith, WRAITH_SPAWN_DELAY);

        final CharSprite sprite = wraith.getSprite();

        sprite.alpha(0);
        GameScene.addToMobLayer(new AlphaTweener(sprite, 1, 0.5f));

        sprite.emitter().burst(ShadowParticle.CURSE, 5);

        return wraith;
    }

	@LuaInterface
	public static void spawnWraithsAround(Level level, int pos) {
        for (int n : Level.NEIGHBOURS4) {
            spawnWraithAt(level, pos + n);
        }
    }


    @LuaInterface
    /**
     * RingOfElements resistance factor, shared duration scaler for the
     * vanilla control buffs (their old X.duration(ch) statics).
     */
    public static float durationFactor(Char ch) {
        Buff resistance = ch.buff(BuffFactory.RING_OF_ELEMENTS);
        return resistance != null ? resistance.durationFactor() : 1f;
    }

    // was WandOfBlink.appear - the generic blink-in effect used by teleports,
    // glyph displacement, GameScene descend/return and mob flee hops
    @LuaInterface
    public static void appear(@NotNull Char ch, int pos) {

        Level level = ch.level();

        if (!level.cellValid(ch.getPos())) { //ch not on level yet
            ch.setPos(pos);
            if (ch instanceof Mob) {
                level.spawnMob((Mob) ch);
            }
        }

        ch.placeTo(pos);
        var chSprite = ch.getSprite();

        chSprite.interruptMotion();
        chSprite.place(pos);

        if (ch.invisible == 0) {
            chSprite.alpha(0);
            if (chSprite.hasParent()) {
                chSprite.getParent().add(new AlphaTweener(chSprite, 1, 0.4f));
            }
        }

        chSprite.emitter().start(Speck.factory(Speck.LIGHT), 0.2f, 3);
        Sample.INSTANCE.play(Assets.SND_TELEPORT);

        // a teleported hero has a new field of view; appear() places the
        // sprite instantly (no motion callback to refresh it), and it may run
        // on a sprite callback - observe() only posts a request, the passive
        // search roll must not be made from here
        if (ch instanceof Hero && !Dungeon.isLoading()) {
            ch.observe();
        }
    }

    // was WandOfTeleportation.teleport - a random-respawn-cell teleport with
    // the caster-attributed log line
    @LuaInterface
    public static void teleportAway(@NotNull Char ch, @NotNull Char caster) {
        int pos = ch.level().randomRespawnCell();

        if (!ch.level().cellValid(pos)) {
            GLog.i(StringsManager.getVar(R.string.WandOfTeleportation_Info2));
            return;
        }

        ch.setPos(pos);
        ch.getSprite().place(ch.getPos());
        ch.getSprite().setVisible(Dungeon.isCellVisible(pos));
        GLog.i(Utils.format(R.string.WandOfTeleportation_Info1, caster, ch));
    }

    /**
     * Charm duration scaling: the DriedRose one-way-love states override the
     * RingOfElements factor (their java buffs are item-batch scope).
     */
    public static float charmDurationFactor(Char ch) {
        if (ch.hasBuff("OneWayLoveBuff")) {
            return 0f;
        }
        if (ch.hasBuff("OneWayCursedLoveBuff")) {
            return 2f;
        }
        return durationFactor(ch);
    }

    /**
     * Valid Char behind a damage/buff source, or the dummy (Horrified fear
     * source: the terror caster when it is a char, nearest enemy otherwise).
     */
    @LuaInterface
    public static Char sourceChar(@NotNull NamedEntityKind src) {
        if (src instanceof Char && ((Char) src).valid()) {
            return (Char) src;
        }
        return CharsList.DUMMY;
    }

    @LuaInterface
    public static void terrorRecover(Char ch) {
        Buff terror = ch.buff(BuffFactory.TERROR);
        if (terror != null && terror.cooldown() < 10f) {
            terror.detach();
        }
    }

    /**
     * Gladiator combo counter; count rides in the buff level.
     */
    @LuaInterface
    public static int comboHit(Char holder, int damage) {
        Buff combo = Buff.affect(holder, BuffFactory.COMBO);
        int count = combo.level() + 1;
        combo.level(count);
        if (count >= 3) {
            Badges.validateMasteryCombo(count);
            GLog.p(Utils.format(R.string.Combo_Combo, count));
            combo.postpone(1.41f - count / 10f);
            return (int) (damage * (count - 2) / 5f);
        }
        combo.postpone(1.1f);
        return 0;
    }

    /**
     * Invisibility.dispel: breaks vanilla invisibility and the Cloak buff,
     * but only while the target is seen by someone.
     */
    @LuaInterface
    public static void dispelInvisibility(Char tgt) {
        if (tgt.visibleEnemies() > 0) {
            Buff.detach(tgt, BuffFactory.INVISIBILITY);
            Buff.detach(tgt, "Cloak");
        }
    }

    /**
     * MindVision potion flavor report.
     */
    public static void reportMindVisionEffect() {
        Dungeon.observe();
        if (!Dungeon.level.mobs.isEmpty()) {
            GLog.i(StringsManager.getVar(R.string.PotionOfMindVision_Apply1));
        } else {
            GLog.i(StringsManager.getVar(R.string.PotionOfMindVision_Apply2));
        }
    }

    /**
     * Refreshes the Foliage shadows: prolongs the lua buffs internal left counter.
     */
    public static void refreshShadows(Char hero) {
        Buff shadows = Buff.affect(hero, BuffFactory.SHADOWS);
        shadows.runScriptVoid("prolong");
    }

    /**
     * Burning.reignite: fresh full duration on the existing (script) buff.
     */
    @LuaInterface
    public static void ignite(Char ch) {
        Buff burning = Buff.affect(ch, BuffFactory.BURNING);
        burning.runScriptVoid("reignite", durationFactor(ch) * 8f);
    }

    // huntress volley choreography (was ItemUtils.huntressVolley): missile
    // flight, attack on arrival, spend after the last lands. lua builds the
    // candidate list (FoV + range, scripts/lib/classArmorSpecials.lua); java
    // owns the sprite Callbacks - lua closures coerce to null there.
    // MP lockstep (bd 5mmz S2d): turn-based, every attack and the spend land
    // HERE in queue order; the missiles are cosmetics. Realtime keeps the
    // legacy staggered-on-arrival pacing.
    @LuaInterface
    public static void volleyAttack(@NotNull Char user, @NotNull LuaValue targets) {
        Item proto = ItemFactory.itemByName("Shuriken");

        if (Dungeon.realtime()) {
            java.util.Map<Callback, Char> inFlight = new java.util.HashMap<>();

            for (int i = 1; i <= targets.length(); i++) {
                Char target = (Char) targets.get(i).checkuserdata(Char.class);

                Callback callback = new Callback() {
                    @Override
                    public void call() {
                        user.attack( inFlight.get( this ) );
                        inFlight.remove( this );
                        if (inFlight.isEmpty()) {
                            user.spend( user.attackDelay() );
                        }
                    }
                };

                ((MissileSprite) user.getSprite().getParent().recycle( MissileSprite.class )).
                    reset( user.getPos(), target.getPos(), proto, callback );

                inFlight.put( callback, target );
            }

            if (!inFlight.isEmpty()) {
                user.getSprite().zap( user.getPos() );
            }
            return;
        }

        final int count = targets.length();
        for (int i = 1; i <= count; i++) {
            Char target = (Char) targets.get(i).checkuserdata(Char.class);

            user.attack(target);

            ((MissileSprite) user.getSprite().getParent().recycle( MissileSprite.class )).
                reset( user.getPos(), target.getPos(), proto, null );
        }

        if (count > 0) {
            user.spend( user.attackDelay() );
            user.getSprite().zap( user.getPos() );
        }
    }

    /**
     * Burning carried-item scorching (was Burning.burnItem).
     */
    public static void burnCarriedItems(Buff burning) {
        final Char target = burning.target;
        burning.applyToCarriedItems(new ItemAction() {
            @Override
            public Item act(Item srcItem) {
                return srcItem.burn(target.getPos());
            }

            @Override
            public void carrierFx() {
                Effects.burnFX(target.getPos());
            }

            @Override
            public String actionText(Item srcItem) {
                return Utils.format(R.string.Burning_Burns, srcItem);
            }
        });
    }

    /**
     * Frost carried-item freezing: potions shatter (was Frost.freezeItem).
     */
    public static void freezeCarriedItems(Buff frost) {
        final Char target = frost.target;
        frost.applyToCarriedItems(new ItemAction() {
            @Override
            public Item act(Item srcItem) {
                return srcItem.freeze(target.getPos());
            }

            @Override
            public void carrierFx() {
            }

            @Override
            public String actionText(Item srcItem) {
                if (srcItem.isPotionFamily()) {
                    return Utils.format(R.string.Frost_Shatter, srcItem);
                }
                return null;
            }
        });
    }

    @LuaInterface
    public static void teleportRandomForce(@NotNull Char ch) {
        Level level = ch.level();

        int pos = level.randomRespawnCell();

        if (!level.cellValid(pos)) {
            GLog.w(Utils.format(R.string.ScrollOfTeleportation_NoTeleport2, ch));
        } else {
            CharUtils.appear(ch, pos);
            level.press(pos, ch);
            ch.observe();
            GLog.i(Utils.format(R.string.ScrollOfTeleportation_Teleport2, ch));
        }
    }

    @LuaInterface
    public static void teleportRandom(@NotNull Char ch) {
        Level level = ch.level();
        if (level.isBossLevel() || !ch.isMovable()) {
            GLog.w(Utils.format(R.string.ScrollOfTeleportation_NoTeleport2, ch));
            return;
        }

        teleportRandomForce(ch);
    }

    public static boolean hit(@NotNull Char attacker, Char defender, boolean magic) {
        if (attacker.invisible > 0) {
            return true;
        }

        float acuRoll = Random.Float(attacker.attackSkill(defender));
        float defRoll = Random.Float(defender.defenseSkill(attacker));
        boolean hit = (magic ? acuRoll * 2 : acuRoll) >= defRoll;

        if (ModQuirks.mobLeveling) {
            if (!hit && defender instanceof Mob && !defender.isPet()) {
                defender.earnExp(1);
            }
        }

        return hit;
    }

    @LuaInterface
    public static void challengeAllMobs(Char ch, String sound) {

        if (!ch.isOnStage()) {
            return;
        }

        for (Mob mob : ch.level().mobs) {
            mob.beckon(ch.getPos());
        }

        for (Heap heap : ch.level().allHeaps()) {
            if (heap.type == Heap.Type.MIMIC) {
                Mob m = spawnMimicAt(heap.pos, heap.items);
                if (m != null) {
                    m.beckon(ch.getPos());
                    heap.destroy();
                }
            }
        }

        ch.getSprite().centerEmitter().start(Speck.factory(Speck.SCREAM), 0.3f, 3);

        Sample.INSTANCE.play(sound);
        dispelInvisibility(ch);
    }

    @NotNull
    public static CharAction actionForCell(@NotNull Char actor, int cell, @NotNull Level level) {
        Char target = null;

        if (level.fieldOfView[cell]) {
            target = Actor.findChar(cell);
        }

        final Char controlTarget = actor.getControlTarget();


        if (controlTarget instanceof Hero && (target == null || target.friendly(controlTarget))) {
            // friendly char wins over heap under it - tapping a pet swaps; pick its loot by walking onto the cell
            if (target != null && target != controlTarget) {
                return new Interact(target);
            }

            CharAction charAction = handleObjectOrHeap(actor, cell, level);
            if (charAction != null) return charAction;

            if (level.map[cell] == Terrain.LOCKED_DOOR || level.map[cell] == Terrain.LOCKED_EXIT) {
                return new Unlock(cell);
            }

            if (level.isExit(cell)) {
                return new Descend(cell);
            }

            if (cell == level.entrance) {
                return new Ascend(cell);
            }
        }

        if (target != null && target != controlTarget) {
            if (target.friendly(controlTarget)) {
                return new Interact(target);
            } else {
                if (!"Sleeping".equalsIgnoreCase(target.state.getTag()) || target.hasBuff(BuffFactory.ANESTHESIA)) {
                    return new Attack(target);
                } else {

                    Set<String> actions = new HashSet<>(target.actions(actor));

                    actions.remove(CommonActions.MAC_HIT);
                    actions.remove(CommonActions.MAC_TAUNT);

                    if (actions.isEmpty() || actor instanceof Mob) {
                        return new Attack(target);
                    }

                    return new Examine(target);
                }
            }
        }

        CharAction charAction = handleObjectOrHeap(actor, cell, level);
        if (charAction != null) return charAction;


        if (actor.getPos() != cell) {
            return new Move(cell);
        }

        return new NoAction();
    }

    private static @Nullable CharAction handleObjectOrHeap(@NotNull Char actor, int cell, @NotNull Level level) {
        final LevelObject topLevelObject = level.getTopLevelObject(cell);

        if (cell != actor.getPos() && topLevelObject != null) {
            if (topLevelObject.interactive()) {
                return new InteractObject(topLevelObject);
            }
            if(topLevelObject.nonPassable(actor)) {
                return new Move(cell);
            }
        }

        Heap heap;
        if ((heap = level.getHeap(cell)) != null) {
            if (heap.type == Heap.Type.HEAP) {
                if (ItemFactory.isCarcass(heap.peek()) && actor.getPos() != heap.pos) {
                    return new MapItemAction(cell);
                } else {
                    return new PickUp(cell);
                }
            } else {
                return new OpenChest(cell);
            }
        }
        return null;
    }

    public static void execute(Char target, Char hero, @NotNull String action) {
        switch (action) {
            case CommonActions.MAC_STEAL:
                hero.nextAction(new Steal(target));
                return;
            case CommonActions.MAC_TAUNT:
                hero.nextAction(new Taunt(target));
                return;
            case CommonActions.MAC_PUSH:
                hero.nextAction(new Push(target));
                return;
            case CommonActions.MAC_HIT:
                hero.nextAction(new Attack(target));
                return;
            case CommonActions.MAC_ORDER:
                hero.nextAction(new Order(target));
                return;
            case CommonActions.MAC_EXPEL:
                hero.nextAction(new Expel(target));
                return;
            case CommonActions.MAC_PET_INVENTORY:
                if (target instanceof Mob && hero instanceof Hero) {
                    Mob pet = (Mob) target;
                    if (pet.getOwnerId() == hero.getId()) {
                        PetInventoryManager.openPetInventoryOptions((Hero) hero, pet);
                    }
                }
                return;
        }

        target.getScript().run("executeAction", target, action);
    }

    public static @NotNull ArrayList<String> actions(@NotNull Char target, Char hero) {
        ArrayList<String> actions = new ArrayList<>();

        if (target.isNpc()) {
            return actions;
        }

        if (!target.friendly(hero) && target.movable) {
            actions.add(CommonActions.MAC_TAUNT);
        }

        if (target.adjacent(hero) && hero.stealth() > 2 && hero.friendly(target)
                && target.getOwnerId() != hero.getId()) { // never steal from your own pet
            actions.add(CommonActions.MAC_STEAL);
        }

        if (hero.canAttack(target)) {
            actions.add(CommonActions.MAC_HIT);
        }

        if (target.adjacent(hero) && target.movable) {
            actions.add(CommonActions.MAC_PUSH);
        }

        if (target.getOwnerId() == hero.getId()) {
            actions.add(CommonActions.MAC_ORDER);
            actions.add(CommonActions.MAC_EXPEL);
            actions.add(CommonActions.MAC_PET_INVENTORY);
        }

        actions.removeAll(hero.getHeroClass().getForbiddenActions());

        return actions;
    }

    @LuaInterface //for auto tests
    public static String randomAction(@NotNull Char target, Char actor) {
        return Random.element(target.actions(actor));
    }

    public static void blinkAway(@NotNull Char chr, cellCondition condition) {
        final Level level = chr.level();

        int tgt = level.getNearestTerrain(chr.getPos(), condition);

        if (level.cellValid(tgt)) {
            final Char ch = chr;
            chr.fx(chr.getPos(), () -> CharUtils.appear(ch, tgt));
        }
        chr.observe();
    }

    @LuaInterface
    public static void blinkAwayFrom(@NotNull Char chr, @NotNull Char enemy, int dist) {
        blinkAway(chr, new BlinkAwayFromChar(enemy, dist));
    }

    @LuaInterface
    public static void blinkTo(@NotNull Char chr, int target) {
        int cell = Ballistica.cast(chr.getPos(), target, true, true);

        if (Actor.findChar(cell) != null && Ballistica.distance > 1) {
            cell = Ballistica.trace[Ballistica.distance - 2];
        }

        CharUtils.appear(chr, cell);
    }

    public static void generateNewItem(Char shopkeeper) {
        Item newItem = Treasury.getLevelTreasury().random();

        if (newItem instanceof Gold) {
            return;
        }

        if (newItem.isCursed()) {
            return;
        }

        var supply = shopkeeper.getItem(newItem.getEntityKind());

        if (!newItem.stackable && supply.valid()) {
            return;
        }

        if (newItem.stackable && supply.valid() && supply.price() > 100) {
            return;
        }

        shopkeeper.collect(newItem);
    }

	@NotNull
	@LuaInterface
	public static Char spawnOnNextCell(@NotNull Char src, String mobClass, int limit) {
		final Level level = src.level();
		int pos = src.emptyCellNextTo();

		if (level.cellValid(pos) && level.countMobsOfKind(mobClass) < limit) {
			Mob mob = MobFactory.mobByName(mobClass);
			mob.setPos(pos);
			level.spawnMob(mob, 0, src.getPos());
			return mob;
		}

		return CharsList.DUMMY;
	}

	// caveman: Eye/YogsEye gaze - rolls and damages every char along the ray
	// (attacker spared), per-victim, like the java zapProc originals
	@LuaInterface
	public static void beamStrike(@NotNull Char attacker, @NotNull Char enemy, int fromPos,
	                              @NotNull String killReport, int burstMax) {
		Ballistica.cast(fromPos, enemy.getPos(), true, false);

		for (int i = 1; i < Ballistica.distance; i++) {
			int cell = Ballistica.trace[i];

			Char victim = Actor.findChar(cell);
			if (victim == null || victim == attacker) {
				continue;
			}

			if (hit(attacker, victim, true)) {
				victim.damage(attacker.damageRoll(), attacker);
				int pos = victim.getPos();

				if (Dungeon.isCellVisible(pos)) {
					victim.getSprite().flash();
					CellEmitter.center(pos).burst(PurpleParticle.BURST, Random.IntRange(1, burstMax));
				}

				checkDeathReport(attacker, victim, StringsManager.maybeId(killReport));
			} else {
				victim.showStatus(CharSprite.NEUTRAL, victim.defenseVerb());
			}
		}
	}

	// per-boss slain badges from lua (inner-enum access is sandbox-hostile)
	@LuaInterface
	public static void validateBossSlain(@NotNull String badge) {
		Badges.validateBossSlain(Badges.Badge.valueOf(badge));
	}

	// lua has no instanceof for the damage-source Char check (ShadowLord blink)
	@LuaInterface
	public static boolean isChar(@Nullable Object obj) {
		return obj instanceof Char;
	}

    @NotNull
    @LuaInterface
    public static VHBox makeActionsBlock(int maxWidth, Char mob, @NotNull Char selector) {

        VHBox actions = new VHBox(maxWidth - 2 * Window.GAP);
        actions.setAlign(HBox.Align.Width);
        actions.setHGap(Window.GAP);
        actions.setGap(Window.GAP);

        if (selector.isAlive()) {

            for (final String action : mob.actions(selector)) {

                RedButton btn = new RedButton(StringsManager.maybeId(action)) {
                    @Override
                    protected void onClick() {
                        execute(mob, selector, action);
                        Window.hideParentWindow(this);
                    }
                };
                btn.setSize(Math.max(btn.reqWidth(), 24), Window.BUTTON_HEIGHT);

                actions.add(btn);
            }
        }
        return actions;
    }


    // ==== char-window data bridges (scripts/windows/charWnd.lua, r7c) ====

    // the StatsTab title, pre-uppercased ("LEVEL 1 WARRIOR")
    @LuaInterface
    public static String statsTitle(@NotNull Char chr) {
        return Utils.format(R.string.WndHero_StaTitle, chr.lvl(), chr.className()).toUpperCase();
    }

    // the StatsTab rows as "resolvedLabel|value" pairs (the 100-roll damage/
    // defence sampling and the formatting stay java; explicit stats, no
    // heuristics)
    @LuaInterface
    public static java.util.List<String> statsPairs(@NotNull Char chr) {
        java.util.List<String> out = new ArrayList<>();

        out.add(StringsManager.getVar(R.string.WndHero_Health) + "|" + chr.hp() + "/" + chr.ht());
        out.add(StringsManager.getVar(R.string.Mana_Title) + "|" + chr.getSkillPoints() + "/" + chr.getSkillPointsMax());

        int dmgMin = Integer.MAX_VALUE, dmgMax = 0;
        int drMin = Integer.MAX_VALUE, drMax = 0;

        for (int i = 0; i < 100; i++) {
            int dmg = chr.damageRoll();
            if (dmg < dmgMin) {
                dmgMin = dmg;
            }
            if (dmg > dmgMax) {
                dmgMax = dmg;
            }

            int dr = chr.defenceRoll(CharsList.DUMMY);
            if (dr < drMin) {
                drMin = dr;
            }
            if (dr > drMax) {
                drMax = dr;
            }
        }

        float timeScale = chr.timeScale();

        String chrSpeed = "???";
        String chrAttackDelay = "???";

        try {
            chrSpeed = Utils.format("%3.2f%%", chr.speed() * 100 / timeScale);
            chrAttackDelay = Utils.format("%3.2f", chr.attackDelay() * timeScale);
        } catch (Exception e) {
        }

        out.add(StringsManager.getVar(R.string.Typical_Damage) + "|" + Utils.format("%d - %d", dmgMin, dmgMax));
        out.add(StringsManager.getVar(R.string.Damage_Reduction) + "|" + Utils.format("%d - %d", drMin, drMax));
        out.add(StringsManager.getVar(R.string.Movement_Speed) + "|" + chrSpeed);
        out.add(StringsManager.getVar(R.string.Attack_Cooldown) + "|" + chrAttackDelay);
        out.add(StringsManager.getVar(R.string.Actions_Speed) + "|" + Utils.format("%3.2f%%", 100 / timeScale));
        out.add(StringsManager.getVar(R.string.Attack_Range) + "|" + chr.getAttackRange());
        out.add(StringsManager.getVar(R.string.View_Distance) + "|" + chr.getViewDistance());

        if (chr instanceof Hero) {
            out.add(StringsManager.getVar(R.string.WndHero_Satiety) + "|"
                    + (int) ((BuffFactory.HUNGER_STARVING - chr.hunger().getHungerLevel()) / BuffFactory.HUNGER_STARVING * 100) + "%");
            out.add(StringsManager.getVar(R.string.WndHero_Stealth) + "|" + chr.stealth());
            Hero hero = (Hero) chr;
            out.add(StringsManager.getVar(R.string.WndHero_Awareness) + "|" + Utils.format("%3.2f%%", hero.getAwareness() * 100));
        }

        out.add(StringsManager.getVar(R.string.WndHero_AttackSkill) + "|" + chr.attackSkill(CharsList.DUMMY));
        out.add(StringsManager.getVar(R.string.WndHero_DefenceSkill) + "|" + chr.defenseSkill(CharsList.DUMMY));
        out.add(StringsManager.getVar(R.string.WndHero_Exp) + "|" + chr.getExpForLevelUp() + "/" + chr.expToLevel());
        out.add("|"); // the java "+GAP" group break before STR
        out.add(StringsManager.getVar(R.string.WndHero_Str) + "|" + chr.effectiveSTR());
        out.add(StringsManager.getVar(R.string.WndHero_SkillLevel) + "|" + chr.skillLevel());

        return out;
    }

    // the BuffsTab entries; iconless buffs (icon == BuffIndicator.NONE) only
    // when asked (the java tab showed them in debug builds only)
    @LuaInterface
    public static java.util.List<CharModifier> buffList(@NotNull Char chr, boolean includeIconless) {
        java.util.List<CharModifier> out = new ArrayList<>();
        chr.forEachBuff(buff -> {
            if (buff.icon() != BuffIndicator.NONE || includeIconless) {
                out.add(buff);
            }
        });
        return out;
    }

    // the 16px large buff icon, ready for the lua icon row (null: iconless)
    @LuaInterface
    public static Image buffIcon(@NotNull CharModifier buff) {
        int index = buff.icon();
        if (index == BuffIndicator.NONE) {
            return null;
        }
        return new Image(TextureCache.get(buff.textureLarge()), 16, index);
    }

    // the buff tap (scripts/windows/charWnd.lua): the buff info window
    // (scripts/windows/wndBuffInfo.lua) stacks on top of the char window
    @LuaInterface
    public static void showBuffInfo(@NotNull CharModifier buff) {
        ScriptedWindow.show("wndBuffInfo", buff);
    }

    // the CharDescTab description: desc + blank line + capitalized state status
    @LuaInterface
    public static String descWithStatus(@NotNull Char chr) {
        return chr.getDescription() + "\n\n" + Utils.capitalize(chr.getState().status(chr)) + ".";
    }

    // the laid-out CharTitle widget (avatar + name + level) for the desc tab
    @LuaInterface
    public static CharTitle makeTitle(@NotNull Char chr, int width) {
        CharTitle title = new CharTitle(chr);
        title.setPos(Window.MARGIN, Window.MARGIN);
        title.setSize(width - Window.MARGIN, 0);
        return title;
    }

    public static void tryPickUp(Char hero, @NotNull Item item) {
        Heap oldHeap = item.getHeap();

        int heapPos = hero.getPos();
        if (oldHeap != null) {
            heapPos = oldHeap.pos;
        }

        item = item.pick(hero, hero.getPos());

        if (!item.valid()) {
            removeFromHeap(oldHeap);
        } else {
            if (item.doPickUp(hero)) {

                hero.itemPickedUp(item);

                removeFromHeap(oldHeap);
                item.pickedUp(hero);

            } else {
                Heap newHeap = hero.level().drop(item, heapPos);

                newHeap.sprite.drop();
                newHeap.pickUpFailed();
            }
        }

        hero.readyAndIdle();
    }

    private static void removeFromHeap(Heap oldHeap) {
        if (oldHeap != null) {
            oldHeap.pickUp();
            if (!oldHeap.isEmpty()) {
                GLog.i(StringsManager.getVar(R.string.Hero_SomethingElse));
            }
        }
    }

    static public final Set<Image> markers = new HashSet<>();

    static public void mark(Char chr) {
        var marker = Icons.TARGET.get();
        chr.getSprite().getParent().add(marker);

        marker.point(DungeonTilemap.tileToWorld(chr.getPos()));
        marker.y += chr.getSprite().visualOffsetY();
        markers.add(marker);
    }

    @LuaInterface
    static public void markTarget(Char chr) {
        var marker = Icons.TARGET.get();
        chr.getSprite().getParent().add(marker);
        marker.point(DungeonTilemap.tileToWorld(chr.getTarget()));
        markers.add(marker);
    }

    @LuaInterface
    static public void clearMarkers() {
        for (var marker : markers) {
            marker.killAndErase();
        }
        markers.clear();
    }

    /**
     * Spawns a data-defined Mimic carrying the given items, pushing an
     * occupant of the cell aside (former Mimic.spawnAt).
     */
    public static Mob spawnMimicAt(int pos, List<Item> items) {
        Level level = Dungeon.level;

        if (level == null) {
            // level is null during InterlevelScene load - spawn would NPE, heap keeps its items instead
            EventCollector.logException(new Exception("spawnMimicAt while level is loading"), "MimicSpawn");
            return null;
        }

        Char ch = Actor.findChar(pos);
        if (ch != null) {
            int newPos = level.getEmptyCellNextTo(pos);

            if (level.cellValid(newPos)) {
                Actor.addDelayed(new Pushing(ch, ch.getPos(), newPos), -1);
                ch.setPos(newPos);
                level.press(newPos, ch);
            } else {
                return null;
            }
        }

        Mob m = MobFactory.mobByName(MobFactory.MIMIC);
        for (Item item : items) {
            m.collect(item);
        }
        m.hp(m.ht());
        m.setPos(pos);
        m.setState(MobAi.getStateByTag("Hunting"));
        level.spawnMob(m, 1);

        m.getSprite().turnTo(pos, Dungeon.hero().getPos());

        if (isVisible(m)) {
            CellEmitter.get(pos).burst(Speck.factory(Speck.STAR), 10);
            Sample.INSTANCE.play(Assets.SND_MIMIC);
        }

        return m;
    }

    public static @NotNull Item tryToSpawnMimic(Item item, Char ch, int pos, String mimicKind) {
        Level level = ch.level();

        for (int i = 0; i < item.quantity();i++) {
            int spawnPos = pos;

            if (ch.getPos() == pos) {
                spawnPos = level.getEmptyCellNextTo(ch.getPos());

                if (!level.cellValid(spawnPos)) {
                    return item;
                }
            }

            Mob mimic = MobFactory.mobByName(mimicKind);
            mimic.setPos(spawnPos);
            mimic.setState(MobAi.getStateByTag("Wandering"));
            mimic.adjustStats(Dungeon.depth);

            level.spawnMob(mimic);
            ch.checkVisibleEnemies();

            CellEmitter.get(pos).burst(Speck.factory(Speck.STAR), 10);
            Sample.INSTANCE.play(Assets.SND_MIMIC);
            item.quantity(item.quantity()-1);
        }
        return ItemsList.DUMMY;
    }

    // --- death-flow bridges for items whose state now lives in their kind
    // scripts (was Ankh.resurrect / DewVial.autoDrink) ---

    // Ankh data kind: consume a valid ankh, non-hero chars revive in place,
    // heroes get the resurrect dialog (was Ankh.resurrect)
    public static boolean ankhResurrect(@NotNull Char chr, @NotNull NamedEntityKind cause) {
        Item ankh = chr.getBelongings().getItem("Ankh");

        if (ankh == null || !ankh.valid()) {
            return false;
        }

        chr.getBelongings().removeItem(ankh);

        if (!(chr instanceof Hero)) {
            chr.resurrect();
            return true;
        }

        // the question itself is scripts/windows/resurrect.lua (Wnd migration r4)
        ResurrectHelper.show(ankh, cause);
        return true;
    }

    // was Dewdrop's forEachBuff dew-bonus accumulation; java.util collections
    // cannot be iterated from the sandbox on JDK17+
    @LuaInterface
    public static int dewBonusSum(@NotNull Char chr) {
        int[] value = {0};
        chr.forEachBuff(b -> value[0] += b.dewBonus(chr));
        return value[0];
    }

    // DewVial data kind: a full vial saves its owner from death by draining
    // (was DewVial.autoDrink); the drink itself runs in the kind script
    public static boolean autoDrinkDewVial(@NotNull Char hero) {
        Item vialItem = hero.getBelongings().getItem("DewVial");
        if (vialItem instanceof CustomItem && ((CustomItem) vialItem).itemBooleanHook("isFull", false)) {

            hero.hp(1);//resurrect Hero because simple heal can't

            ((CustomItem) vialItem).itemHook("drink", hero);

            hero.getSprite().emitter().start( ShaftParticle.FACTORY, 0.2f, 3 );

            GLog.w(StringsManager.getVar(R.string.DewVial_AutoDrink));
            return true;
        }
        return false;
    }
}
