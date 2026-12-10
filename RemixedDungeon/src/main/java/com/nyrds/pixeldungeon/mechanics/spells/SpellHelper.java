package com.nyrds.pixeldungeon.mechanics.spells;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.ml.actions.UseSpell;
import com.nyrds.pixeldungeon.windows.ScriptedWindow;
import com.nyrds.platform.util.StringsManager;
import com.watabou.noosa.Image;
import com.watabou.pixeldungeon.Assets;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.utils.Utils;
import java.util.HashMap;
import java.util.Map;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class SpellHelper {

    public static final String AFFINITY_NECROMANCY = "Necromancy";
    public static final String AFFINITY_ELEMENTAL  = "Elemental";
    public static final String AFFINITY_RAGE       = "Rage";

    public static final String AFFINITY_DEMONOLOGY  = "Demolonogy";
    public static final String AFFINITY_NATURE      = "Nature";
    public static final String AFFINITY_SHADOW      = "Shadow";
    public static final String AFFINITY_COMMON      = "Common";

    public static final String TARGET_SELF          = "self";
    public static final String TARGET_CELL          = "cell";
    public static final String TARGET_CHAR          = "char";
    public static final String TARGET_CHAR_NOT_SELF = "char_not_self";
    public static final String TARGET_ALLY          = "ally";
    public static final String TARGET_ENEMY         = "enemy";
    public static final String TARGET_NONE          = "none";

    private static final Map<String, Integer> affinityToIcon = new HashMap<>();


    static {
        affinityToIcon.put(AFFINITY_NECROMANCY, 11);
        affinityToIcon.put(AFFINITY_RAGE, 12);
        affinityToIcon.put(AFFINITY_ELEMENTAL, 6);
        affinityToIcon.put(AFFINITY_COMMON, 6);
        affinityToIcon.put("Combat", 15);
        affinityToIcon.put("Rogue", 16);
        affinityToIcon.put("Witchcraft", 17);
        affinityToIcon.put("Huntress", 18);
        affinityToIcon.put("Elf", 19);
        affinityToIcon.put("Priest", 20);
    }

    @LuaInterface
    public static int iconIdByAffinity(String affinity) {
        if(affinityToIcon.containsKey(affinity)) {
            return affinityToIcon.get(affinity);
        }
        return 6;
    }

    // the mastery icon of the lua hero-spells window (was the java
    // WndHeroSpells mastery IconTitle image; the UI_ICONS_12 atlas stays
    // java-side)
    @LuaInterface
    public static Image masteryIcon(String affinity) {
        return new Image(Assets.UI_ICONS_12, 12, iconIdByAffinity(affinity));
    }

    public static int iconIdByHero(Hero hero) {
        return iconIdByAffinity(hero.getHeroClass().getMagicAffinity());
    }

    @LuaInterface
    public static String getMasteryTitleByAffinity(String affinity) {
        return Utils.getClassParam("Abilities", affinity, StringsManager.getVar(R.string.Abilities_Default),false);
    }

    // the quickslot spell-selection contract (was WndHeroSpells.Listener)
    public interface SpellListener {
        void onSelect(Spell.SpellItem spell, Char selector);
    }

    // the spell tap of the lua hero-spells window (was WndHeroSpells
    // .onSpellClick): the quickslot selection flow routes to the listener,
    // plain tapping opens the spell info popup
    @LuaInterface
    public static void onSpellTap(@NotNull Spell spell, @NotNull Hero hero, @Nullable SpellListener listener) {
        if (listener != null) {
            listener.onSelect(spell.itemForSlot(), hero);
        } else {
            ScriptedWindow.show("wndSpellInfo", spell, hero);
        }
    }

    // the cast button of the lua spell info window (was WndSpellInfo's
    // SimpleButton: hide + hero.nextAction(new UseSpell(spell)))
    @LuaInterface
    public static void castSpell(@NotNull Hero hero, @NotNull Spell spell) {
        hero.nextAction(new UseSpell(spell));
    }



}
