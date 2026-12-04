package com.watabou.pixeldungeon.items.armor;
import com.nyrds.pixeldungeon.ai.MobAi;
import com.nyrds.pixeldungeon.mechanics.buffs.BuffFactory;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.audio.Sample;
import com.nyrds.platform.util.StringsManager;
import com.watabou.noosa.Image;
import com.watabou.pixeldungeon.Assets;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.CharUtils;
import com.watabou.pixeldungeon.actors.buffs.Buff;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.effects.CellEmitter;
import com.watabou.pixeldungeon.effects.Speck;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.scenes.CellSelector;
import com.watabou.pixeldungeon.utils.GLog;
import org.jetbrains.annotations.NotNull;

/**
 * Rogue/FreeRunner armor special: blink to an aimed visible cell, blinding
 * every seen hostile (was RogueArmor's inner listener; dispatched by the
 * EquipableItem class-armor family via the desc "teleporter" flag).
 */
public class TeleportCellListener implements CellSelector.Listener {

    @Override
    public void onSelect(Integer target, @NotNull Char selector) {
        if (target != null) {

            Level level = selector.level();

            if (!level.fieldOfView[target] ||
                !(level.passable[target] || level.avoid[target]) ||
                !level.isCellNonOccupied(target)) {

                GLog.w(StringsManager.getVar(R.string.RogueArmor_Fov));
                return;
            }

            for (Mob mob : level.getCopyOfMobsArray()) {
                if (level.fieldOfView[mob.getPos()] && !mob.isNpc()) {
                    Buff.prolong( mob, BuffFactory.BLINDNESS, 2 );
                    mob.setState(MobAi.getStateByTag("Wandering"));
                    mob.getSprite().emitter().burst( Speck.factory( Speck.LIGHT ), 4 );
                }
            }

            CharUtils.appear( selector, target );
            CellEmitter.get( target ).burst( Speck.factory( Speck.WOOL ), 10 );
            Sample.INSTANCE.play( Assets.SND_PUFF );
            level.press( target, selector );
            selector.observe();

            selector.spend( Actor.TICK );
        }
    }

    @Override
    public String prompt() {
        return StringsManager.getVar(R.string.RogueArmor_Prompt);
    }

    @Override
    public Image icon() {
        return null;
    }

    public boolean mayBeCanceled() {
        return true;
    }
}
