package com.nyrds.pixeldungeon.items.accessories;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.game.RemixedDungeon;
import com.nyrds.platform.storage.Preferences;
import com.nyrds.platform.support.Iap;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.JsonHelper;
import com.nyrds.util.ModdingMode;
import com.watabou.noosa.Image;
import com.watabou.pixeldungeon.Badges;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.actors.hero.HeroClass;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.pixeldungeon.windows.WndHatInfo;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.SneakyThrows;
import org.jetbrains.annotations.Nullable;
import org.json.JSONObject;

/**
 * Cosmetic accessories (hats/masks), data-driven since 2026-12-03.
 *
 * Kind names live in KIND_NAMES on purpose: they are the IAP SKU list, so
 * accessories are non-moddable - the per-kind fields come from
 * accessoriesDesc/<Kind>.json read via getInputStreamBuiltIn (game assets
 * only, never from mods). Kind names also key prefs ("Accessory<Kind>") and
 * string ids (<Kind>_Name / <Kind>_Info) - do not rename them.
 */
@LuaInterface
public class Accessory {

    private static final String imageFile = "items/accessories.png";
    private static final String DESC_DIR = "accessoriesDesc";

    private static final String[] KIND_NAMES = {
        "Fez", "Pumpkin", "Capotain", "Bowknot", "Nightcap", "RabbitEars",
        "WizardHat", "Shades", "NekoEars", "PirateSet", "ZombieMask",
        "VampireSkull", "Ushanka", "SantaHat", "Rudolph", "GnollCostume",
        "ChaosHelmet", "DogeMask", "MedicineMask", "FilteredMask",
        "FullFaceMask", "KrampusHead", "PlagueDoctorMask", "PlagueDoctorMaskHood"
    };

    private static Map<String, JSONObject> kinds;

    private final String kind;
    private final int image;
    private final boolean coverHair;
    private final boolean coverFacialHair;
    private final boolean coverItems;
    private final boolean nonIap;
    private final String badge;
    private final String forbiddenClass;

    private static Map<String, JSONObject> kinds() {
        if (kinds == null) {
            Map<String, JSONObject> map = new HashMap<>();
            for (String name : KIND_NAMES) {
                try {
                    map.put(name, JsonHelper.readJsonFromStream(
                        ModdingMode.getInputStreamBuiltIn(DESC_DIR + "/" + name + ".json"), name));
                } catch (Exception e) {
                    EventCollector.logException("bad accessory desc: " + name);
                    map.put(name, new JSONObject());
                }
            }
            kinds = map;
        }
        return kinds;
    }

    private Accessory(String kind) {
        JSONObject desc = kinds().getOrDefault(kind, new JSONObject());
        this.kind = kind;
        this.image = desc.optInt("image", 0);
        this.coverHair = desc.optBoolean("coverHair", false);
        this.coverFacialHair = desc.optBoolean("coverFacialHair", false);
        this.coverItems = desc.optBoolean("coverItems", false);
        this.nonIap = desc.optBoolean("nonIap", false);
        this.badge = desc.optString("badge", Utils.EMPTY_STRING);
        this.forbiddenClass = desc.optString("forbiddenClass", Utils.EMPTY_STRING);
    }

    public static List<String> getAccessoriesList() {
        return new ArrayList<>(Arrays.asList(KIND_NAMES));
    }

    public String getLayerFile() {
        return "hero_modern/accessories/" + kind + ".png";
    }

    public String getEntityKind() {
        return kind;
    }

    public boolean isCoveringHair() {
        return coverHair;
    }

    public boolean isCoverFacialHair() {
        return coverFacialHair;
    }

    public boolean isCoveringItems() {
        return coverItems;
    }

    public boolean usableBy(Hero hero) {
        if (forbiddenClass.isEmpty()) {
            return true;
        }
        try {
            return hero.getHeroClass() != HeroClass.valueOf(forbiddenClass);
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    @SneakyThrows
    public static @Nullable Accessory getByName(String name) {
        if (!kinds().containsKey(name)) {
            return null;
        }
        return new Accessory(name);
    }

    private String getClassParam(String paramName, String defaultValue) {
        return Utils.getClassParam(kind, paramName, defaultValue, false);
    }

    public Image getImage() {
        return new Image(imageFile, image * 28, 0, 28, 28);
    }

    public static Image getSlotImage() {
        return new Image(imageFile, 0, 0, 28, 28);
    }

    public String desc() {
        return getClassParam("Info", StringsManager.getVar(R.string.Item_Info));
    }

    public String name() {
        return getClassParam("Name", StringsManager.getVar(R.string.Item_Name));
    }

    private String prefProperty() {
        return "Accessory" + kind;
    }

    static public void check() {
        Iap iap = RemixedDungeon.instance().iap;

        if (iap == null) {
            EventCollector.logException("iap is null!!!");
            return;
        }

        for (String item : kinds().keySet()) {
            Accessory accessory = getByName(item);
            if (accessory != null) {
                accessory.ownIt(iap.checkPurchase(item));
            }
        }
    }

    public boolean haveIt() {
        if (!badge.isEmpty()) {
            try {
                return Badges.isUnlocked(Badges.Badge.valueOf(badge));
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
        return GamePreferences.supporterLevel() == 4
            || Preferences.INSTANCE.getString(prefProperty(), Utils.EMPTY_STRING).equals(kind);
    }

    public void ownIt(boolean reallyOwn) {
        if (reallyOwn) {
            Preferences.INSTANCE.put(prefProperty(), kind);
        } else {
            Preferences.INSTANCE.put(prefProperty(), Utils.EMPTY_STRING);
        }
    }

    public boolean nonIap() {
        return nonIap;
    }

    public void equip(boolean force) {
        if (!force && !haveIt()) {
            return;
        }

        Preferences.INSTANCE.put(Accessory.class.getSimpleName(), kind);

        if (GameScene.isSceneReady()) {
            Dungeon.hero().updateSprite();
        }
    }

    public static void unequip() {
        Preferences.INSTANCE.put(Accessory.class.getSimpleName(), Utils.EMPTY_STRING);
        Dungeon.hero().updateSprite();
    }

    static public @Nullable Accessory equipped() {
        String itemName = Preferences.INSTANCE.getString(Accessory.class.getSimpleName(), Utils.EMPTY_STRING);
        if (!itemName.equals(Utils.EMPTY_STRING)) {
            return getByName(itemName);
        }

        return null;
    }

    /**
     * Doctor quest -> PlagueDoctorMask + PlagueDoctorMaskHood bridge
     * (was PlagueDoctorMask.questCompleted, called from scripts/npc/PlagueDoctor.lua).
     */
    @LuaInterface
    public static void questCompleted() {
        Accessory hood = getByName("PlagueDoctorMaskHood");
        Accessory mask = getByName("PlagueDoctorMask");
        if (hood == null || mask == null) {
            return;
        }
        hood.ownIt(true);
        mask.ownIt(true);
        if (!Badges.isUnlocked(Badges.Badge.DOCTOR_QUEST_COMPLETED)) {
            Badges.displayBadge(Badges.Badge.DOCTOR_QUEST_COMPLETED);
            hood.equip(false);
            GameScene.show(new WndHatInfo("PlagueDoctorMaskHood", Utils.EMPTY_STRING));
        }
    }
}
