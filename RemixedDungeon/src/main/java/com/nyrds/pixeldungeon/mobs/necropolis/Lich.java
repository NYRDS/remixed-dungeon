package com.nyrds.pixeldungeon.mobs.necropolis;

import com.nyrds.Packable;
import com.nyrds.pixeldungeon.ai.Hunting;
import com.nyrds.pixeldungeon.ai.MobAi;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.items.necropolis.BlackSkull;
import com.nyrds.pixeldungeon.items.necropolis.BlackSkullOfMastery;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKind;
import com.nyrds.platform.audio.Sample;
import com.nyrds.util.Util;
import com.watabou.pixeldungeon.Assets;
import com.watabou.pixeldungeon.Badges;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.blobs.Blob;
import com.watabou.pixeldungeon.actors.blobs.ToxicGas;
import com.watabou.pixeldungeon.actors.buffs.Amok;
import com.watabou.pixeldungeon.actors.buffs.Blindness;
import com.watabou.pixeldungeon.actors.buffs.Paralysis;
import com.watabou.pixeldungeon.actors.buffs.Sleep;
import com.watabou.pixeldungeon.actors.buffs.Terror;
import com.watabou.pixeldungeon.actors.hero.HeroClass;
import com.watabou.pixeldungeon.actors.mobs.Boss;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.actors.mobs.Skeleton;
import com.watabou.pixeldungeon.effects.CellEmitter;
import com.watabou.pixeldungeon.effects.particles.ShadowParticle;
import com.watabou.pixeldungeon.items.keys.SkeletonKey;
import com.watabou.pixeldungeon.items.potions.PotionOfHealing;
import com.watabou.pixeldungeon.items.wands.WandOfBlink;
import com.watabou.pixeldungeon.items.weapon.enchantments.Death;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.mechanics.Ballistica;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.utils.Random;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import lombok.val;
import org.jetbrains.annotations.NotNull;

/**
 * Created by DeadDie on 12.02.2016
 */
public class Lich extends Boss {

    private static final int SKULLS_BY_DEFAULT	= 3;
    private static final int SKULLS_MAX	= 4;
    private static final int HEALTH	= 200;
    private static final int SKULL_DELAY = 5;

    private RunicSkull activatedSkull;

    @Packable
    public boolean skullsSpawned = false;

    @Packable
    public boolean timeToJump = false;

	private final HashSet<RunicSkull> skulls = new HashSet<>();

    public Lich() {
        hp(ht(HEALTH));
        expForKill = 25;
        baseDefenseSkill = 23;
        baseAttackSkill  = 35;

        dmgMin = 12;
        dmgMax = 20;
        dr = 15;
        STR(14);

        addImmunity( Paralysis.class );
        addImmunity( ToxicGas.class );
        addImmunity( Terror.class );
        addImmunity( Death.class );
        addImmunity( Amok.class );
        addImmunity( Blindness.class );
        addImmunity( Sleep.class );

        collect(new SkeletonKey());

        if ( Dungeon.hero.getHeroClass() == HeroClass.NECROMANCER){
            collect(new BlackSkullOfMastery());
        }
        else {
            collect(new BlackSkull());
        }
    }

    private int timeToSkull = SKULL_DELAY;


    @Override
    public boolean getCloser(int target, boolean ignorePets) {
        if (Dungeon.level.fieldOfView[target]) {
            spend(-1 / speed()); // refund doStepTo's pre-charge; jump() spends the real cost
            jump();
            return true;
        } else {
            return super.getCloser( target, ignorePets );
        }
    }

    @Override
    public boolean canAttack(@NotNull Char enemy) {
        if (level().distance(getPos(), enemy.getPos()) <= 1) {
            return super.canAttack(enemy); // corner-safe melee at contact range
        }
        return level().distance(getPos(), enemy.getPos()) < 4 && Ballistica.cast(getPos(), enemy.getPos(), false, true) == enemy.getPos();
    }

    @Override
    public void doAttack(Char enemy) {
        if(timeToJump) {
            jump();
        }

        super.doAttack(enemy);
    }

    private void jump() {
        for (int i = 0; i < 15; i++){
            Level level = Dungeon.level;
            int newPos = Random.Int( level.getLength() );

            if(level.fieldOfView[newPos] &&
                    !adjacent(getEnemy()) &&
                    canSpawnAt(level, newPos)) {

                move( newPos );

                spend( 1 / speed() );
                break;
            }
        }
        timeToJump = false;
    }

    //Runic skulls handling
    //***

    private void activateRandomSkull(){
       if(!skullsSpawned) {
           skullsSpawned = true;
           spawnSkulls();
    }

        if (!skulls.isEmpty()){
            if (activatedSkull != null){
                activatedSkull.Deactivate();
            }

            RunicSkull skull = getRandomSkull();
            if(skull == null){
                activatedSkull = null;
            } else{
                skull.Activate();
                activatedSkull = skull;
            }
        }
    }

    private RunicSkull getRandomSkull() {
        while(!skulls.isEmpty()){
            RunicSkull skull = Random.element(skulls);
            if(skull.isAlive()){
                return skull;
            }
            else{
                skulls.remove(skull);
            }
        }
        return null;
    }

    private void useSkull(){
        getSprite().zap(getPos(), Util.nullCallback);

        Level level = level();
        switch (activatedSkull.getKind()) {
            case RunicSkull.RED_SKULL:
                PotionOfHealing.heal(this,0.07f * skulls.size());
                break;

            case RunicSkull.BLUE_SKULL:
                int i = 0;
                while (i < skulls.size()){
                    int pos = level.getEmptyCellNextTo(getPos());
                    if (level.cellValid(pos)) {
                        Skeleton skeleton = new Skeleton();
                        skeleton.setPos(pos);
                        skeleton.setState(MobAi.getStateByClass(Hunting.class));
                        level.spawnMob(skeleton, 0, getPos());
                        i++;
                    } else {
                        break;
                    }
                }
                break;

            case RunicSkull.GREEN_SKULL:
                GameScene.add( Blob.seed( getPos(), 30 * skulls.size(), ToxicGas.class ) );
                break;
        }
    }

    //***

    @Override
    public void act() {
        timeToSkull--;
        if (timeToSkull < 0){
            timeToSkull = SKULL_DELAY;
            activateRandomSkull();
            if (activatedSkull != null) {
                useSkull();
            }
        }
        super.act();
    }


    @Override
    public int defenseProc(Char enemy, int damage) {
        if (activatedSkull != null)
        {
            if(activatedSkull.getKind() == RunicSkull.PURPLE_SKULL){
                return 0;
            }
        }

        if (Random.Int(2) == 1 && this.isAlive()){
            timeToJump = true;
        }

        return damage;
    }

    @Override
    protected void dieInternal(@NotNull NamedEntityKind cause) {
        super.dieInternal(cause);

        //Kill everything
        skulls.clear();

        for(Mob mob:level().getCopyOfMobsArray()) {
            if(!mob.isPet()) {
                mob.remove();
            }
        }

        Badges.validateBossSlain(Badges.Badge.LICH_SLAIN);
    }

    private void spawnSkulls(){
        int nSkulls = SKULLS_BY_DEFAULT;
        if(GameLoop.getDifficulty() == 0){
            nSkulls = 2;
        }
        else if(GameLoop.getDifficulty() > 2){
            nSkulls = SKULLS_MAX;
        }

        Level level = Dungeon.level;

        val objects = level.getAllLevelObjects();

        ArrayList<Integer> pedestals = new ArrayList<>();

        for(val object: objects) {
            if(object.getEntityKind().equals("pedestal")) {
                pedestals.add(object.getPos());
            }
        }

        Collections.shuffle(pedestals);

        Sample.INSTANCE.play( Assets.SND_CURSED );

        for (int i = 0;i < nSkulls && i < pedestals.size();++i) {
            RunicSkull skull = RunicSkull.makeNewSkull(i);

            CellEmitter.center(pedestals.get(i)).burst( ShadowParticle.CURSE, 8 );
            WandOfBlink.appear(skull, pedestals.get(i));

            skulls.add(skull);
        }
    }

	@Override
	public boolean isHumanoid() {
		return true;
	}
}
