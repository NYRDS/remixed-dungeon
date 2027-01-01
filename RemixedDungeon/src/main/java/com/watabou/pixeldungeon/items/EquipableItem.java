
package com.watabou.pixeldungeon.items;

import com.nyrds.LuaInterface;
import com.nyrds.Packable;
import com.nyrds.pixeldungeon.items.ItemUtils;
import com.nyrds.pixeldungeon.items.common.ItemFactory;
import com.nyrds.pixeldungeon.items.common.UnknownItem;
import com.nyrds.pixeldungeon.mechanics.CommonActions;
import com.nyrds.pixeldungeon.mechanics.LuaScript;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKind;
import com.nyrds.pixeldungeon.mechanics.buffs.BuffFactory;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.audio.Sample;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.Scrambler;
import com.watabou.noosa.Group;
import com.watabou.noosa.Image;
import com.watabou.noosa.particles.Emitter;
import com.watabou.pixeldungeon.Assets;
import com.watabou.pixeldungeon.Badges;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.DungeonTilemap;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.CharUtils;
import com.watabou.pixeldungeon.actors.buffs.Buff;
import com.watabou.pixeldungeon.actors.hero.Belongings;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.actors.hero.HeroClass;
import com.watabou.pixeldungeon.actors.hero.HeroSubClass;
import com.watabou.pixeldungeon.effects.DeathRay;
import com.watabou.pixeldungeon.effects.KusarigamaChain;
import com.watabou.pixeldungeon.effects.MagicMissile;
import com.watabou.pixeldungeon.effects.particles.PurpleParticle;
import com.watabou.pixeldungeon.effects.particles.SnowParticle;
import com.watabou.pixeldungeon.items.armor.Glyph;
import com.watabou.pixeldungeon.items.rings.KindRingBuff;
import com.watabou.pixeldungeon.items.weapon.Enchantment;
import com.watabou.pixeldungeon.mechanics.Ballistica;
import com.watabou.pixeldungeon.scenes.CellSelector;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.sprites.CharSprite;
import com.watabou.pixeldungeon.sprites.Glowing;
import com.watabou.pixeldungeon.sprites.HeroSpriteDef;
import com.watabou.pixeldungeon.sprites.ItemSpriteSheet;
import com.watabou.pixeldungeon.sprites.MissileSprite;
import com.watabou.pixeldungeon.ui.QuickSlot;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Nlg;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.pixeldungeon.windows.WndBag;
import com.watabou.pixeldungeon.windows.WndOptions;
import com.watabou.utils.Bundle;
import com.watabou.utils.Callback;
import com.watabou.utils.Random;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.json.JSONException;
import org.json.JSONObject;
import org.luaj.vm2.LuaValue;

/**
 * The one equipable framework base. 2026-12-04 fold: absorbed
 * Artifact/Ring/UsableArtifact (slice a), then KindOfWeapon/Weapon/
 * MeleeWeapon/KindOfBow/MissileWeapon/Arrow/Dart (slice b) - the weapon,
 * bow, missile, arrow and dart families are kind-parameterized
 * EquipableItem factories now; Armor+ClassArmor (slice c) and Wand+Zapper
 * (slice d) follow in the same base. Belongings slots are
 * EquipableItem-typed, so nothing outside dispatches on the family
 * classes anymore.
 *
 * Every family kind is registered through the kind-parameterized ctor
 * (ItemFactory.registerItemKind -> new EquipableItem(kind)); the
 * {@link #family} field says which family's machinery applies, and every
 * family method guards on it - plain instances (family == null) take the
 * base behavior. Family kind lists live here and are the single source:
 * ItemFactory registers whole families from them.
 *
 * Ring data/behavior per kind lives in scripts/items/&lt;Kind&gt;.lua built
 * with scripts/lib/ring.lua (was 14 per-ring java classes). Kind == the
 * legacy class simple name, so name/info resources and old saves resolve
 * unchanged; the identification handler keeps the legacy
 * "class com.watabou...rings.&lt;Kind&gt;" bundle keys verbatim. The
 * equipped buff is {@link KindRingBuff} - runtime-only, kind string
 * "artifactBuff&lt;Buff&gt;" exactly as the per-class buffs had.
 *
 * Ring lua hooks (all optional, self = the script table, item = the ring):
 *   desc(self)                 -> { buff, price, upgradable, identified,
 *                                   image, imageFile, info }
 *   random(self, item)         -> truthy = handled (Haggler/Thorns level(+1))
 *   afterEquip(self, item, chr)  -> post-equip effect (Detection: search)
 *   doPickUp(self, item, chr)    -> truthy = fully handled; nil/false = default collect
 *   regenerationBonus / stealthBonus / attackSkillBonus / defenceSkillBonus
 *   hasteLevel(self, item, buff, chr) -> buff level bonus queries
 *   resistances(self, item, buff, chr) -> table of resisted buff kind strings
 *   durationFactor(self, item, buff)   -> Elements duration scaler
 *   defenceProc(self, item, buff, defender, enemy, damage) -> damage
 *
 * Melee/bow hooks (self = script table, item = the weapon):
 *   desc(self) -> { tier, acu, dly, STR, min, max, enchatable, reforger,
 *                   upgradeNoop, chainAttack, puller, upgradable, twoHanded,
 *                   image, imageFile } (bow adds anim, default "bow")
 *   typicalSTR / attackProc / postAttack / range / anim / visualName /
 *   ownerTakesDamage / ownerDoesDamage(self, item, ...)
 * Bow adds: acuFactor/dlyFactor/dmgFactor(self, item, level),
 *   onMiss(self, item, user)
 *
 * Missile/arrow/dart hooks: desc(self) -> { STR, min, max, dly, image,
 *   imageFile, dropsToFloorOnThrow, incendiary, returnsToHand,
 *   rerollForbiddenEnchants, upgradable, notUsableInMelee, time2equip };
 *   arrows read baseDly/baseMin/baseMax; randomQty(self, item, which);
 *   pricePerUnit / price / info / isFliesStraight / isFliesFastRotating
 */
public class EquipableItem extends Item implements UnknownItem {

	public static final String NO_ANIMATION = "none";
	private static final String TXT_STRENGTH    = ":%d";
	private static final String TXT_TYPICAL_STR = "%d?";

	public static final float TIME_TO_EQUIP = 1f;

	// attack animation kinds (was KindOfWeapon constants)
	public static final String SWORD_ATTACK = "sword";
	public static final String SPEAR_ATTACK = "spear";
	public static final String BOW_ATTACK   = "bow";
	public static final String STAFF_ATTACK = "staff";
	public static final String HEAVY_ATTACK = "heavy";
	public static final String WAND_ATTACK  = STAFF_ATTACK;
	public static final String KUSARIGAMA_ATTACK  = "kusarigama";
	public static final String CROSSBOW_ATTACK = "crossbow";

	protected int gender;

	/** The parsed kind gender (initWeapon/initShield), singular, a common
	 * noun - see {@link Nlg.Formed}. */
	@NotNull
	@Override
	public Nlg.Features features() {
		return new Nlg.Features(gender, false, false);
	}

	@NotNull
	protected Belongings.Slot equipedTo = Belongings.Slot.NONE;

	// ---- family plumbing ----

	// which family's machinery applies to this instance: "ring", "melee",
	// "bow", "missile", "arrow" or "dart"; null = plain base behavior

	// family names - the desc "family" key values, injected by the
	// scripts/lib builders (ring.lua/shields.lua/weapon.lua)
	public static final String FAMILY_RING    = "ring";
	public static final String FAMILY_MELEE   = "melee";
	public static final String FAMILY_BOW     = "bow";
	public static final String FAMILY_MISSILE = "missile";
	public static final String FAMILY_ARROW   = "arrow";
	public static final String FAMILY_DART    = "dart";
	public static final String FAMILY_SHIELD  = "shield";
	public static final String FAMILY_ARMOR       = "armor";
	public static final String FAMILY_CLASS_ARMOR = "classArmor";
	public static final String FAMILY_WAND        = "wand";


	// kind-string gates for the remaining java sites (were instanceofs)
	public static boolean isMeleeFamily(@Nullable Item item) {
		return item instanceof EquipableItem && FAMILY_MELEE.equals(((EquipableItem) item).family);
	}

	public static boolean isBowKind(@Nullable Item item) {
		return item instanceof EquipableItem && FAMILY_BOW.equals(((EquipableItem) item).family);
	}

	public static boolean isMissileFamily(@Nullable Item item) {
		if (!(item instanceof EquipableItem)) {
			return false;
		}
		String f = ((EquipableItem) item).family;
		return FAMILY_MISSILE.equals(f) || FAMILY_ARROW.equals(f) || FAMILY_DART.equals(f);
	}

	public static boolean isArrowKind(@Nullable Item item) {
		return item instanceof EquipableItem && FAMILY_ARROW.equals(((EquipableItem) item).family);
	}

	public static boolean isDartKind(@Nullable Item item) {
		return item instanceof EquipableItem && FAMILY_DART.equals(((EquipableItem) item).family);
	}

	public static boolean isWeaponFamily(@Nullable Item item) {
		return item instanceof EquipableItem && ((EquipableItem) item).isWeaponFamilyInst();
	}
	public static boolean isShieldFamily(@Nullable Item item) {
		return item instanceof EquipableItem && FAMILY_SHIELD.equals(((EquipableItem) item).family);
	}
	public static boolean isArmorFamily(@Nullable Item item) {
		return item instanceof EquipableItem && ((EquipableItem) item).isArmorFamilyInst();
	}
	public static boolean isClassArmorFamily(@Nullable Item item) {
		return item instanceof EquipableItem && FAMILY_CLASS_ARMOR.equals(((EquipableItem) item).family);
	}
	public static boolean isWandFamily(@Nullable Item item) {
		return item instanceof EquipableItem && FAMILY_WAND.equals(((EquipableItem) item).family);
	}

	// the desc "family" probe lives on Item (both the equipable families and
	// the root families route through it) - see Item.probeFamily
	@Nullable
	public static String probeFamily(@NotNull String kind) {
		return Item.probeFamily(kind);
	}

	// ---- ring family (was Ring.java) ----

	private static final String RING_LEGACY_PACKAGE = "com.watabou.pixeldungeon.items.rings";

	// kinds participating in the unknown-gem identification flow
	private static final String[] rings = {
			"RingOfMending",
			"RingOfDetection",
			"RingOfShadows",
			"RingOfPower",
			"RingOfHerbalism",
			"RingOfAccuracy",
			"RingOfEvasion",
			"RingOfSatiety",
			"RingOfHaste",
			"RingOfHaggler",
			"RingOfElements",
			"RingOfThorns"
	};

	private static final Integer[] images = {
			ItemSpriteSheet.RING_DIAMOND,
			ItemSpriteSheet.RING_OPAL,
			ItemSpriteSheet.RING_GARNET,
			ItemSpriteSheet.RING_RUBY,
			ItemSpriteSheet.RING_AMETHYST,
			ItemSpriteSheet.RING_TOPAZ,
			ItemSpriteSheet.RING_ONYX,
			ItemSpriteSheet.RING_TOURMALINE,
			ItemSpriteSheet.RING_EMERALD,
			ItemSpriteSheet.RING_SAPPHIRE,
			ItemSpriteSheet.RING_QUARTZ,
			ItemSpriteSheet.RING_AGATE};

	// always-known ring kinds: kind-parameterized EquipableItems with
	// scripts/items/<Kind>.lua too, but they never joined the unknown flow
	// (StoneWalking/FrostAura-era kinds self-identify without touching the
	// ring handler)
	private static final Set<String> alwaysKnownRingKinds =
			new HashSet<>(Arrays.asList("RingOfFrost", "RingOfStoneWalking"));

	private static final Set<String> handledRingKinds = new HashSet<>(Arrays.asList(rings));

	private static ItemStatusHandlerKinds ringHandler;

	static {
		initRingGems();
	}

	public static void initRingGems() {
		ringHandler = new ItemStatusHandlerKinds(RING_LEGACY_PACKAGE, rings, images);
	}

	public static void saveRingStatus(Bundle bundle) {
		ringHandler.save(bundle);
	}

	public static void restoreRingStatus(Bundle bundle) {
		ringHandler = new ItemStatusHandlerKinds(RING_LEGACY_PACKAGE, rings, images, bundle);
	}

	@LuaInterface
	public static boolean isRingKindKnown(String kind) {
		return ringHandler.isKnown(kind);
	}

	public static boolean allRingsKnown() {
		return ringHandler.known().size() == rings.length - 2;
	}

	// ---- ring instance state ----

	private String gem;

	private int ticksToKnow = 200;

	private String buffName  = Utils.EMPTY_STRING;
	private boolean alwaysKnown;
	private boolean ringUpgradable = true;
	private float basePrice        = 80;

	// ---- weapon family state (was KindOfWeapon/Weapon/MeleeWeapon/...) ----

	protected String animation_class = NO_ANIMATION;

	public int MIN = 0;
	public int MAX = 1;

	private int STR = 10;
	public float ACU = 1;
	public float DLY = 1f;

	protected boolean enchatable = true;

	public enum Imbue {
		NONE, SPEED, ACCURACY
	}

	public Imbue imbue = Imbue.NONE;

	private int hitsToKnow = 20;

	@Packable
	public Enchantment enchantment;

	// melee (was MeleeWeapon)
	private int tierValue = 1;
	private boolean reforger;
	private boolean upgradeNoop;
	private boolean chainAttack;
	private boolean puller;
	private boolean kindTwoHanded;

	@LuaInterface
	public static final String AC_REFORGE = "ShortSword_ACReforge";
	private static final String AC_PULL = "Kusarigama_Pull";
	private static final float TIME_TO_REFORGE = 2f;
	private static final float TIME_TO_IMPALE = 1.5f;

	// bow (was KindOfBow)
	private static final String AC_CHOOSE_ARROWS = "KindOfBow_ChooseArrows";
	private String arrowType = "Arrow";

	// missile (was MissileWeapon)
	private boolean dropsToFloorOnThrow;
	private boolean incendiary;
	private boolean returnsToHand;
	private boolean rerollForbiddenEnchants;
	private boolean kindUsableInMelee = true;
	private float kindTime2equip = -1;
	@NotNull
	private Belongings.Slot throwSlot = Belongings.Slot.NONE;

	// arrow (was Arrow)
	private double baseAcu = 1;
	private double baseDly = 1;
	private double baseMax = 1;
	private double baseMin = 1;
	private EquipableItem firedFrom;


	// ---- armor family state (was Armor) ----

	private int armorTier = 1;
	private int armorDrBonus;
	private int armorPrice = -1;
	private boolean armorNoAsh;
	private String gateClass = Utils.EMPTY_STRING;
	private String gateSub   = Utils.EMPTY_STRING;

	// armor visuals (field-backed since slice c; base stubs answered false)
	private boolean hasHelmetFlag;
	private boolean hasCollarFlag;
	private boolean coverHairFlag;
	private boolean coverFacialHairFlag;

	@Packable
	public Glyph glyph;

	// ---- class-armor family state (was ClassArmor) ----

	private static final int SPECIAL_COST_MODIFIER = 3;

	private String specialAction = Utils.EMPTY_STRING;
	// beta.8 packed these @Packable as "STR"/"DR" - keys kept verbatim by
	// manual bundle IO (the weapon family owns the packable-by-name STR slot)
	private int classArmorSTR;
	private int classArmorDR;

	// ---- wand family (was Wand.java) ----

	// legacy class package: identification bundle keys keep this exact form
	private static final String WAND_LEGACY_PACKAGE = "com.watabou.pixeldungeon.items.wands";

	private static final String[] wands = {"WandOfTeleportation",
			"WandOfSlowness", "WandOfFirebolt", "WandOfPoison",
			"WandOfRegrowth", "WandOfBlink", "WandOfLightning",
			"WandOfAmok", "WandOfTelekinesis", "WandOfFlock",
			"WandOfDisintegration", "WandOfAvalanche"};

	private static final Integer[] wandImages = {ItemSpriteSheet.WAND_HOLLY,
			ItemSpriteSheet.WAND_YEW, ItemSpriteSheet.WAND_EBONY,
			ItemSpriteSheet.WAND_CHERRY, ItemSpriteSheet.WAND_TEAK,
			ItemSpriteSheet.WAND_ROWAN, ItemSpriteSheet.WAND_WILLOW,
			ItemSpriteSheet.WAND_MAHOGANY, ItemSpriteSheet.WAND_BAMBOO,
			ItemSpriteSheet.WAND_PURPLEHEART, ItemSpriteSheet.WAND_OAK,
			ItemSpriteSheet.WAND_BIRCH};

	private static final Set<String> handledWandKinds = new HashSet<>(Arrays.asList(wands));

	private static ItemStatusHandlerKinds wandHandler;

	public static void initWandWoods() {
		wandHandler = new ItemStatusHandlerKinds(WAND_LEGACY_PACKAGE, wands, wandImages);
	}

	public static void saveWandStatus(Bundle bundle) {
		wandHandler.save(bundle);
	}

	public static void restoreWandStatus(Bundle bundle) {
		wandHandler = new ItemStatusHandlerKinds(WAND_LEGACY_PACKAGE, wands, wandImages, bundle);
	}

	public static boolean allWandsKnown() {
		return wandHandler.known().size() == wands.length;
	}

	@LuaInterface
	public static final String AC_ZAP = "Wand_ACZap";
	public static final String AC_DISENCHANT = "WandOfMagicMissile_ACDisenchant";

	private static final float TIME_TO_ZAP = 1f;
	static final float TIME_TO_CHARGE = 40f;
	private static final float TIME_TO_DISENCHANT = 2f;

	private String wandWood;

	private int maxCharges = Scrambler.scramble(2);
	private int curCharges = Scrambler.scramble(2);

	@Packable
	public boolean curChargeKnown = false;

	// per-kind data from the desc table
	private String wandFx = "blue";
	private boolean wandHitChars = true;
	private boolean wandHitObjects = false;
	private boolean wandAlwaysKnown;
	private boolean wandDisenchants;
	private float wandBasePrice = 50;
	private int wandInitialCharges = 2;

	// legacy newInstance path; plain instances are inert (family == null)
	public EquipableItem() {
	}

	public EquipableItem(@NotNull String kind) {
		this.kind = kind;
		family = probeFamily(kind);
		if (FAMILY_RING.equals(family)) {
			initRing();
		} else if (FAMILY_SHIELD.equals(family)) {
			initShield();
		} else if (FAMILY_ARMOR.equals(family)) {
			initArmor();
		} else if (FAMILY_CLASS_ARMOR.equals(family)) {
			initClassArmor();
		} else if (FAMILY_WAND.equals(family)) {
			initWand();
		} else {
			initWeapon(kind);
		}
	}

	@Nullable
	public String family() {
		return family;
	}

	// true for ring instances created through the kind-parameterized ctor
	// (was instanceof Ring)
	public boolean isRing() {
		return FAMILY_RING.equals(family);
	}

	private int shieldPrice = -1;

	// was the CustomItem path via item.init: shields are first-class
	// equipables now; the block flow (buff attach, recharge) stays lua-side
	// through the desc hooks (shields.makeShield)
	private void initShield() {
		if (kindScript == null) {
			kindScript = new LuaScript("scripts/items/" + kind, this);
		}
		setDefaultAction(CommonActions.AC_EQUIP);
		gender = Utils.genderFromString(getClassParam("Gender", "neuter", true));

		name = getClassParam("Name", StringsManager.getVar(R.string.Item_Name), false);
		info = getClassParam("Info", StringsManager.getVar(R.string.Item_Info), false);

		if (!kindScript.hasMethod("desc")) {
			return;
		}
		LuaValue desc = kindScript.run("desc").checktable();
		upgradableKind = desc.rawget("upgradable").optboolean(true);
		shieldPrice = desc.rawget("price").optint(-1);

		int imageOverride = desc.rawget("image").optint(-1);
		if (imageOverride >= 0) {
			image = imageOverride;
		}
		LuaValue imageFileOverride = desc.rawget("imageFile");
		if (!imageFileOverride.isnil()) {
			imageFile = imageFileOverride.tojstring();
		}
	}

	// ---- armor family init (was Armor.<init>(String kind) / ClassArmor
	// ---- kind ctors; desc key sets differ per family) ----

	private void initArmor() {
		kindScript = new LuaScript("scripts/items/" + kind, "scripts/lib/emptykind", this);
		imageFile = "items/armor.png";

		name = getClassParam("Name", StringsManager.getVar(R.string.Item_Name), false);
		info = getClassParam("Info", StringsManager.getVar(R.string.Item_Info), false);

		hitsToKnow = 10;

		if (!kindScript.hasMethod("desc")) {
			return;
		}
		LuaValue desc = kindScript.run("desc").checktable();

		armorTier          = desc.rawget("tier").optint(1);
		hasHelmetFlag      = desc.rawget("hasHelmet").optboolean(false);
		hasCollarFlag      = desc.rawget("hasCollar").optboolean(false);
		coverHairFlag      = desc.rawget("coverHair").optboolean(false);
		coverFacialHairFlag = desc.rawget("coverFacialHair").optboolean(false);
		armorDrBonus       = desc.rawget("drBonus").optint(0);
		armorPrice         = desc.rawget("price").optint(-1);
		upgradableKind     = desc.rawget("upgradable").optboolean(true);
		armorNoAsh         = desc.rawget("noAsh").optboolean(false);
		gateClass          = desc.rawget("gateClass").optjstring(Utils.EMPTY_STRING);
		gateSub            = desc.rawget("gateSub").optjstring(Utils.EMPTY_STRING);

		int imageOverride = desc.rawget("image").optint(-1);
		if (imageOverride >= 0) {
			image = imageOverride;
		}
		LuaValue imageFileOverride = desc.rawget("imageFile");
		if (!imageFileOverride.isnil()) {
			imageFile = imageFileOverride.tojstring();
		}

		if (desc.rawget("identified").optboolean(false)) {
			identify();
		}
	}

	private void initClassArmor() {
		initArmor();
		setLevelKnown(true);
		setCursedKnown(true);

		if (!kindScript.hasMethod("desc")) {
			setDefaultAction(special());
			return;
		}
		LuaValue desc = kindScript.run("desc").checktable();
		specialAction  = desc.rawget("specialAction").optjstring(Utils.EMPTY_STRING);
		classArmorSTR  = desc.rawget("STR").optint(0);
		classArmorDR   = desc.rawget("DR").optint(0);
		setDefaultAction(special());
	}

	// ---- wand family init (was Wand.<init>(String)) ----

	private void initWand() {
		if (kindScript == null) {
			kindScript = new LuaScript("scripts/items/" + kind, this);
		}
		setDefaultAction(AC_ZAP);
		animation_class = WAND_ATTACK;

		applyWandKind();

		maxCharges = Scrambler.scramble(wandInitialCharges);
		curCharges = Scrambler.scramble(Scrambler.descramble(maxCharges));

		if (handledWandKinds.contains(kind)) {
			initWandSpecifics();
		}
	}

	private void applyWandKind() {
		// Item's name/info initialize before the kind is known - re-resolve
		name = getClassParam("Name", StringsManager.getVar(R.string.Item_Name), false);
		info = getClassParam("Info", StringsManager.getVar(R.string.Item_Info), false);

		if (!kindScript.hasMethod("desc")) {
			return;
		}
		LuaValue desc = kindScript.run("desc").checktable();
		wandFx            = desc.rawget("fx").optjstring("blue");
		wandHitChars      = desc.rawget("hitChars").optboolean(true);
		wandHitObjects    = desc.rawget("hitObjects").optboolean(false);
		wandInitialCharges = desc.rawget("initialCharges").optint(2);
		wandAlwaysKnown   = desc.rawget("identified").optboolean(false);
		wandDisenchants   = desc.rawget("disenchants").optboolean(false);
		wandBasePrice     = (float) desc.rawget("price").optdouble(50);

		int imageOverride = desc.rawget("image").optint(-1);
		if (imageOverride >= 0) {
			image = imageOverride;
		}
		LuaValue imageFileOverride = desc.rawget("imageFile");
		if (!imageFileOverride.isnil()) {
			imageFile = imageFileOverride.tojstring();
		}
	}

	private void initWandSpecifics() {
		// handler is null until initWandWoods()/restoreWandStatus() runs;
		// followers' belongings are bundle-restored before that on web, where
		// the null-deref is a JS error that escapes catch(Exception)
		if (wandHandler != null) {
			image = wandHandler.index(kind);
			wandWood = StringsManager.getVars(R.array.Wand_Wood_Types)[ItemStatusHandlerKinds.indexByImage(image, wandImages)];
		}
	}

	// the class-armor special action id ("XxxArmor_ACSpecial")
	public String special() {
		return specialAction;
	}

	// was ClassArmor.upgrade static: the ArmorKit flow (lua
	// RPD.ClassArmor:upgrade(owner, armor)) - build the wearer's class armor
	// carrying the sacrificed armor's STR/DR + glyph
	public static EquipableItem upgrade(@NotNull Char owner, @NotNull EquipableItem armor) {
		EquipableItem classArmor;
		if (owner.getSubClass() == HeroSubClass.NONE) {
			classArmor = owner.getHeroClass().classArmor();
		} else {
			classArmor = owner.getSubClass().classArmor();
		}

		classArmor.setOwner(owner);
		classArmor.classArmorSTR = armor.requiredSTR();
		classArmor.classArmorDR = armor.effectiveDr();

		if (isArmorFamily(armor)) {
			classArmor.inscribe(armor.glyph);
		}
		return classArmor;
	}

	// special flow: the kind script owns it - doSpecial hook, helpers live in
	// scripts/lib/classArmorSpecials.lua (NecromancerArmor/DoctorArmor define
	// their own inline)
	public void doSpecial(@NotNull Char user) {
		if (specialAction.isEmpty()) {
			return;
		}
		if (!kindScript.hasMethod("doSpecial")) {
			EventCollector.logException(Utils.format(
					"class armor %s declares specialAction '%s' but no doSpecial hook", getEntityKind(), specialAction));
			return;
		}
		kindScript.runOptionalNoRet("doSpecial", user);
	}

	// cell-selection bridge for kind scripts (sibling of CustomItem's private
	// listener, but dispatching on the kind script with the wearer passed
	// through: lua sees cellSelected(self, item, user, action, cell))
	@LuaInterface
	public void selectCell(String action, String prompt) {
		getOwner().selectCell(new KindScriptCellListener(this, action, prompt));
	}

	private static class KindScriptCellListener implements CellSelector.Listener {

		private final EquipableItem item;
		private final String action;
		private final String prompt;

		KindScriptCellListener(EquipableItem item, String action, String prompt) {
			this.item = item;
			this.action = action;
			this.prompt = prompt;
		}

		@Override
		public void onSelect(Integer cell, @NotNull Char selector) {
			// the script's owner (item) is injected as arg 2 by LuaScript:
			// lua sees cellSelected(self, item, user, action, cell)
			if (cell != null) {
				item.kindScript.runOptionalNoRet("cellSelected", selector, action, cell);
			} else {
				item.kindScript.runOptionalNoRet("cellCanceled", selector, action);
			}
		}

		@Override
		public String prompt() {
			return StringsManager.maybeId(prompt);
		}

		@Override
		public Image icon() {
			return null;
		}

		public boolean mayBeCanceled() {
			return true;
		}
	}

	// class-armor leap: the jump animation and its completion callback are
	// java (lua closures coerce to null as sprite Callbacks - extraAttack
	// pattern); placeTo/press/observe then dispatch the kind script's
	// leapLanded(self, item, user, dest, origin) for the landing effects
	@LuaInterface
	public void leapTo(@NotNull Char user, int dest) {
		final int origin = user.getPos();
		final Runnable landing = () -> {
			user.placeTo(dest);
			user.level().press(dest, user);
			user.observe();
			kindScript.runOptionalNoRet("leapLanded", user, dest, origin);
		};
		if (Dungeon.realtime()) {
			((HeroSpriteDef) user.getSprite()).jump(origin, dest, landing::run);
		} else {
			// MP lockstep (bd cvrq): the landing settles HERE, in queue order
			// - the jump tween is cosmetics (null callback)
			((HeroSpriteDef) user.getSprite()).jump(origin, dest, null);
			landing.run();
		}
	}

	private boolean inHandler() {
		return !alwaysKnown && handledRingKinds.contains(kind);
	}

	private void initRing() {
		kindScript = new LuaScript("scripts/items/" + kind, this);
		applyRingKind();
		if (alwaysKnown) {
			// never in the unknown flow: self-identify without touching the
			// ring handler
			super.identify();
		}
		syncGem();
	}

	private void applyRingKind() {
		// Item's name/info initialize before the kind is known - re-resolve
		name = getClassParam("Name", StringsManager.getVar(R.string.Item_Name), false);
		info = getClassParam("Info", StringsManager.getVar(R.string.Item_Info), false);

		if (!kindScript.hasMethod("desc")) {
			return;
		}
		LuaValue desc = kindScript.run("desc").checktable();
		buffName      = desc.rawget("buff").optjstring(Utils.EMPTY_STRING);
		basePrice     = (float) desc.rawget("price").optdouble(80);
		ringUpgradable = desc.rawget("upgradable").optboolean(true);
		alwaysKnown   = desc.rawget("identified").optboolean(false);

		int imageOverride = desc.rawget("image").optint(-1);
		if (imageOverride >= 0) {
			image = imageOverride;
		}
		LuaValue imageFileOverride = desc.rawget("imageFile");
		if (!imageFileOverride.isnil()) {
			imageFile = imageFileOverride.tojstring();
		}
	}

	public void syncGem() {
		if (inHandler() && ringHandler != null) {
			image = ringHandler.index(kind);
		}
		gem = StringsManager.getVars(R.array.Ring_Gems)[ItemStatusHandlerKinds.indexByImage(image, images)];
	}

	// the ring's kind script; null for non-ring instances
	public LuaScript kindScript() {
		return kindScript;
	}

	// old RingBuff.act ran the identify countdown against the ITEM-level
	// counter, so it survives buff re-attaches on upgrade
	public void tickTowardsIdentify(KindRingBuff buff) {
		if (!isIdentified() && --ticksToKnow <= 0) {
			String gemName = name();
			identify();
			GLog.raw(GLog.WARNING + Nlg.msg("Ring_Identify", Dungeon.hero.getGender(), gemName, trueName()));
			Badges.validateItemLevelAcquired(this);
		}
	}

	// ---- weapon family init (was the MeleeWeapon/KindOfBow/MissileWeapon/
	// ---- Arrow/Dart kind ctors; desc key sets differ per family) ----

	private void initWeapon(@NotNull String weaponKind) {
		kindScript = new LuaScript("scripts/items/" + weaponKind, "scripts/lib/emptykind", this);

		gender = Utils.genderFromString(getClassParam("Gender", "neuter", true));

		name = getClassParam("Name", StringsManager.getVar(R.string.Item_Name), false);
		info = getClassParam("Info", StringsManager.getVar(R.string.Item_Info), false);

		if (FAMILY_BOW.equals(family)) {
			// was a KindOfBow instance initializer
			imageFile = "items/ranged.png";
		}
		if (isMissileFamilyInst()) {
			// was MissileWeapon instance initializers
			stackable = true;
			setLevelKnown(true);
			setDefaultAction(AC_THROW);
			if (FAMILY_DART.equals(family)) {
				// was Dart instance initializers
				image = 1;
				imageFile = "items/ammo.png";
				MIN = 1;
				MAX = 4;
			}
		} else {
			// was MeleeWeapon instance initializer
			setDefaultAction(CommonActions.AC_EQUIP);
		}

		if (!kindScript.hasMethod("desc")) {
			return;
		}
		LuaValue desc = kindScript.run("desc").checktable();

		if (isMeleeFamilyInst()) {
			// was MeleeWeapon.<init>(String): tier/acu/dly + behavior flags
			tierValue = desc.rawget("tier").optint(1);
			ACU = (float) desc.rawget("acu").optdouble(1);
			DLY = (float) desc.rawget("dly").optdouble(1);
			enchatable = desc.rawget("enchatable").optboolean(true);
			reforger = desc.rawget("reforger").optboolean(false);
			upgradeNoop = desc.rawget("upgradeNoop").optboolean(false);
			chainAttack = desc.rawget("chainAttack").optboolean(false);
			puller = desc.rawget("puller").optboolean(false);
			upgradableKind = desc.rawget("upgradable").optboolean(true);
			kindTwoHanded = desc.rawget("twoHanded").optboolean(false);

			setSTR(desc.rawget("STR").optint(typicalSTR()));
			MIN = desc.rawget("min").optint(min());
			MAX = desc.rawget("max").optint(max());
			if (FAMILY_BOW.equals(family)) {
				// was KindOfBow.<init>(String)
				animation_class = kindScript.runOptional("anim", BOW_ATTACK);
			}
		} else {
			// was MissileWeapon.<init>(String)
			setSTR(desc.rawget("STR").optint(10));
			MIN = desc.rawget("min").optint(1);
			MAX = desc.rawget("max").optint(4);
			DLY = (float) desc.rawget("dly").optdouble(1);

			dropsToFloorOnThrow = desc.rawget("dropsToFloorOnThrow").optboolean(false);
			incendiary = desc.rawget("incendiary").optboolean(false);
			returnsToHand = desc.rawget("returnsToHand").optboolean(false);
			rerollForbiddenEnchants = desc.rawget("rerollForbiddenEnchants").optboolean(false);
			upgradableKind = desc.rawget("upgradable").optboolean(false);
			kindUsableInMelee = !desc.rawget("notUsableInMelee").optboolean(false);
			kindTime2equip = (float) desc.rawget("time2equip").optdouble(-1);

			if (FAMILY_ARROW.equals(family)) {
				// was Arrow.<init>(String): base stats for bow-scaling
				setSTR(9);
				baseDly = desc.rawget("baseDly").optdouble(1.0);
				baseMin = desc.rawget("baseMin").optdouble(1.0);
				baseMax = desc.rawget("baseMax").optdouble(1.0);
				updateStatsForInfo();
			}
			if (FAMILY_DART.equals(family)) {
				// was Dart.<init>(String)
				image = kindScript.runOptional("image", 1);
				setSTR(kindScript.runOptional("STR", 10));
				MIN = kindScript.runOptional("min", 1);
				MAX = kindScript.runOptional("max", 4);
			}
		}

		int imageOverride = desc.rawget("image").optint(-1);
		if (imageOverride >= 0) {
			image = imageOverride;
		}
		LuaValue imageFileOverride = desc.rawget("imageFile");
		if (!imageFileOverride.isnil()) {
			imageFile = imageFileOverride.tojstring();
		}
	}

	// shared kind-upgradable flag (melee desc "upgradable" default true,
	// missile default false)
	private boolean upgradableKind;

	private boolean isMeleeFamilyInst() {
		return FAMILY_MELEE.equals(family) || FAMILY_BOW.equals(family);
	}

	private boolean isMissileFamilyInst() {
		return FAMILY_MISSILE.equals(family) || FAMILY_ARROW.equals(family) || FAMILY_DART.equals(family);
	}

	private boolean isWeaponFamilyInst() {
		return FAMILY_MELEE.equals(family) || FAMILY_BOW.equals(family) || isMissileFamilyInst();
	}

	private boolean isShieldFamilyInst() {
		return FAMILY_SHIELD.equals(family);
	}

	private boolean isArmorFamilyInst() {
		return FAMILY_ARMOR.equals(family) || FAMILY_CLASS_ARMOR.equals(family);
	}

	private boolean isWandFamilyInst() {
		return FAMILY_WAND.equals(family);
	}

	// ---- weapon melee-formula helpers (was MeleeWeapon) ----

	private int min() {
		return tier();
	}

	private int max() {
		if (FAMILY_BOW.equals(family)) {
			// was KindOfBow.max
			return min();
		}
		return (int) ((tier() * tier() - tier() + 10) / ACU * DLY);
	}

	// the effective tier for kind-built weapons
	private int tier() {
		return tierValue;
	}

	private void setSTR(int STR) {
		this.STR = STR;
	}

	private void updateStatsForInfo() {
		// was Arrow.updateStatsForInfo
		MAX = (int) baseMax;
		MIN = (int) baseMin;
		ACU = (float) baseAcu;
		DLY = (float) baseDly;
	}

	public void useArrowType(EquipableItem arrow) {
		// was KindOfBow.useArrowType: the bow only records the arrow's kind
		arrowType = arrow.getEntityKind();
	}

	public String arrowType() {
		return arrowType;
	}

	public double acuFactor() {
		if (FAMILY_BOW.equals(family)) {
			return kindScript.runOptional("acuFactor", 1.0, level());
		}
		return 1;
	}

	public double dlyFactor() {
		if (FAMILY_BOW.equals(family)) {
			return kindScript.runOptional("dlyFactor", 1.0, level());
		}
		return 1;
	}

	public double dmgFactor() {
		if (FAMILY_BOW.equals(family)) {
			return kindScript.runOptional("dmgFactor", 1.0, level());
		}
		return 1;
	}

	public void onMiss(Char user) {
		if (FAMILY_BOW.equals(family) && kindScript.hasMethod("onMiss")) {
			kindScript.runOptionalNoRet("onMiss", user);
		}
	}

	// was Arrow.activateSpecial
	public boolean activateSpecial(Char attacker, Char defender, int damage) {
		if (firedFrom != null) {
			return true;
		}
		return Random.Float(1f) < 0.25f;
	}

	// ---- weapon enchants (was Weapon.enchant family) ----

	@LuaInterface
	public EquipableItem enchant(@Nullable Enchantment ench) {
		if (isWeaponFamilyInst()) {
			if (enchatable) {
				if (ench != null && FAMILY_MISSILE.equals(family) && rerollForbiddenEnchants) {
					// Boomerang: no Piercing/Swing
					while (ench != null
							&& (Enchantment.KIND_PIERCING.equals(ench.getEntityKind())
							|| Enchantment.KIND_SWING.equals(ench.getEntityKind()))) {
						ench = Enchantment.random();
					}
				}
				enchantment = ench;
			} else {
				enchantment = null;
			}
		}
		return this;
	}

	public boolean isEnchanted() {
		return isWeaponFamilyInst() && getEnchantment() != null;
	}

	@Nullable
	public Enchantment getEnchantment() {
		return isWeaponFamilyInst() ? enchantment : null;
	}

	// was Weapon.usedForHit: level reveals itself through use
	public void usedForHit() {
		if (!isWeaponFamilyInst()) {
			return;
		}
		if (!isLevelKnown() && --hitsToKnow <= 0) {
			setLevelKnown(true);
			GLog.raw(Nlg.msg("Weapon_Identify", Dungeon.hero.getGender(), this, toString()));
			Badges.validateItemLevelAcquired(this);
		}
	}

	@Override
	public String getEntityKind() {
		if (kind != null) {
			return kind;
		}
		// Item's field initializers call getClassParam before the kind ctor
		// assigns the kind - the base class is not a registered name, so
		// answer a stable tag instead of itemNameByClass noise
		return family != null ? family : "EquipableItem";
	}

	@Override
	public String name() {
		if (isWeaponFamilyInst() && getEnchantment() != null) {
			// was Weapon.name: the enchantment prefixes the weapon name
			return getEnchantment().name(super.name(), gender);
		}
		if (isRing()) {
			return isKnown() ? name : Utils.format(R.string.Ring_Name, gem);
		}
		if (isArmorFamilyInst() && glyph != null) {
			// was Armor.name: the glyph prefixes the armor name
			return glyph.name(super.name());
		}
		if (isWandFamilyInst()) {
			// was Wand.name: unidentified wands go by their wood
			return wandKnown() ? name : Utils.format(R.string.Wand_Name, wandWood);
		}
		return super.name();
	}

	@Override
	public String desc() {
		if (isRing() && !alwaysKnown) {
			return isKnown() ? StringsManager.getVar(kind + "_Info") : Utils.format(R.string.Ring_Info, gem);
		}
		return super.desc();
	}

	@Override
	public String info() {
		if (isWandFamilyInst()) {
			// was Wand.info: wood text until known; MAGE/SHAMAN see the
			// melee stats (the damageRoll call reveals the level)
			StringBuilder info = new StringBuilder(wandKnown() ? desc()
					: Utils.format(R.string.Wand_Wood, wandWood));
			Char owner = getOwner();
			if (owner.getHeroClass() == HeroClass.MAGE || owner.getSubClass() == HeroSubClass.SHAMAN) {
				damageRoll(owner);
				info.append("\n\n");
				if (isLevelKnown()) {
					info.append(Utils.format(R.string.Wand_Damage, MIN + (MAX - MIN) / 2));
				} else {
					info.append(StringsManager.getVar(R.string.Wand_Weapon));
				}
			}
			return info.toString();
		}
		if (isArmorFamilyInst()) {
			// was Armor.info
			return armorInfo();
		}
		if (isShieldFamilyInst()) {
			// was shields.makeShield.info: shield vs shield-as-weapon display
			return kindScript.runOptional("info", super.info());
		}
		if (isRing()) {
			if (alwaysKnown) {
				return super.info();
			}
			if (isEquipped(Dungeon.hero())) {
				return Utils.format(R.string.Ring_Info3a, desc(), this, (isCursed() ? StringsManager.getVar(R.string.Ring_Info3b) : "."));
			} else if (isCursed() && isCursedKnown()) {
				return Utils.format(R.string.Ring_Info4, desc(), this);
			} else {
				return desc();
			}
		}
		if (FAMILY_BOW.equals(family)) {
			// was KindOfBow.info
			return Utils.format("{0}{1}", StringsManager.getVar(R.string.Bow_Info1), desc());
		}
		if (FAMILY_MELEE.equals(family)) {
			return meleeInfo();
		}
		if (isMissileFamilyInst()) {
			return missileInfo();
		}
		return super.info();
	}

	// was Armor.info
	private String armorInfo() {
		final String p = "\n\n";

		StringBuilder info = new StringBuilder(desc());

		String name = name();

		final Char hero = Dungeon.hero();

		if (isLevelKnown()) {
			info.append(p);
			info.append(Utils.capitalize(Utils.format(R.string.Armor_Info1, name, Math.max(effectiveDr(), 0))));

			if (requiredSTR() > hero.effectiveSTR()) {
				if (isEquipped(hero)) {
					info.append(StringsManager.getVar(R.string.Armor_Info2));
				} else {
					info.append(StringsManager.getVar(R.string.Armor_Info3));
				}
			}
		} else {
			info.append(Utils.format(R.string.Armor_Info4, this, typicalDR(), typicalSTR()));
			if (typicalSTR() > hero.effectiveSTR()) {
				info.append(" ");
				info.append(StringsManager.getVar(R.string.Armor_Info5));
			}
		}
		info.append(" ");
		if (glyph != null) {
			info.append(StringsManager.getVar(R.string.Armor_Info6));
		}

		if (isEquipped(hero)) {
			info.append(Utils.format(R.string.Armor_Info7a, name,
					(isCursed() ? StringsManager.getVar(R.string.Armor_Info7b) : Utils.EMPTY_STRING)));
		} else {
			if (isCursedKnown() && isCursed()) {
				info.append(Utils.format(R.string.Armor_Info8, name));
			}
		}

		return info.toString();
	}

	// was MeleeWeapon.info
	private String meleeInfo() {
		final String p = "\n\n";

		StringBuilder info = new StringBuilder(desc());

		String typical  = StringsManager.getVar(R.string.MeleeWeapon_Info1b);
		String upgraded = StringsManager.getVar(R.string.MeleeWeapon_Info1c);
		String degraded = StringsManager.getVar(R.string.MeleeWeapon_Info1d);
		String quality = isLevelKnown() && level() != 0 ? (level() > 0 ? upgraded : degraded) : typical;
		info.append(p);
		info.append(Utils.capitalize(Utils.format(R.string.MeleeWeapon_Info1a, name, quality, tier())));
		info.append(" ");

		final Hero hero = Dungeon.hero();
		if (isLevelKnown()) {
			info.append(Utils.format(R.string.MeleeWeapon_Info2a, (MIN + (MAX - MIN) / 2)));
		} else {
			info.append(Utils.format(R.string.MeleeWeapon_Info2b, (min() + (max() - min()) / 2), typicalSTR()));
			if (typicalSTR() > hero.effectiveSTR()) {
				info.append(" ").append(StringsManager.getVar(R.string.MeleeWeapon_Info2c));
			}
		}

		quality = Utils.EMPTY_STRING;
		info.append(" ");
		if (DLY != 1f) {
			quality += (DLY < 1f ? StringsManager.getVar(R.string.MeleeWeapon_Info3b) : StringsManager.getVar(R.string.MeleeWeapon_Info3c));
			if (ACU != 1f) {
				quality += " ";
				if ((ACU > 1f) == (DLY < 1f)) {
					quality += StringsManager.getVar(R.string.MeleeWeapon_Info3d);
				} else {
					quality += StringsManager.getVar(R.string.MeleeWeapon_Info3e);
				}
				quality += " ";
				quality += ACU > 1f ? StringsManager.getVar(R.string.MeleeWeapon_Info3f) : StringsManager.getVar(R.string.MeleeWeapon_Info3g);
			}
			info.append(Utils.format(StringsManager.getVar(R.string.MeleeWeapon_Info3a), quality));
		} else if (ACU != 1f) {
			quality += ACU > 1f ? StringsManager.getVar(R.string.MeleeWeapon_Info3f) : StringsManager.getVar(R.string.MeleeWeapon_Info3g);
			info.append(Utils.format(StringsManager.getVar(R.string.MeleeWeapon_Info3a), quality));
		}

		info.append(" ");
		switch (imbue) {
			case SPEED:
				info.append(StringsManager.getVar(R.string.MeleeWeapon_Info4a));
				break;
			case ACCURACY:
				info.append(StringsManager.getVar(R.string.MeleeWeapon_Info4b));
				break;
			case NONE:
		}

		info.append(" ");
		if (getEnchantment() != null) {
			info.append(StringsManager.getVar(R.string.MeleeWeapon_Info5));
		}

		if (isLevelKnown() && hero.getBelongings().backpack.items.contains(this)) {
			info.append(p);
			if (requiredSTR() > hero.effectiveSTR()) {
				info.append(Utils.format(R.string.MeleeWeapon_Info6a, this));
			}
			if (requiredSTR() < hero.effectiveSTR()) {
				info.append(Utils.format(R.string.MeleeWeapon_Info6b, this));
			}
		}

		if (isEquipped(hero)) {
			info.append(p);
			info.append(Utils.format(R.string.MeleeWeapon_Info7a, this, (isCursed() ? StringsManager.getVar(R.string.MeleeWeapon_Info7b) : Utils.EMPTY_STRING)));
		} else {
			if (isCursedKnown() && isCursed()) {
				info.append(p);
				info.append(Utils.format(R.string.MeleeWeapon_Info7c, this));
			}
		}

		return info.toString();
	}

	// was MissileWeapon.info
	private String missileInfo() {
		String descText = desc();
		if (kindScript != null) {
			descText = kindScript.runOptional("info", descText);
		}
		StringBuilder info = new StringBuilder(descText);

		info.append(Utils.format(R.string.MissileWeapon_Info1, MIN + (MAX - MIN) / 2));
		info.append(" ");

		final Char hero = Dungeon.hero();

		if (hero.getBelongings().backpack.items.contains(this)) {
			int effectiveSTR = hero.effectiveSTR();
			int requiredSTR = requiredSTR();
			if (requiredSTR > effectiveSTR) {
				info.append(Utils.format(R.string.MissileWeapon_Info2, this));
			}
			if (requiredSTR < effectiveSTR) {
				info.append(Utils.format(R.string.MissileWeapon_Info3, this));
			}
		}

		if (isEquipped(hero)) {
			info.append(Utils.format(R.string.MissileWeapon_Info4, this));
		}

		return info.toString();
	}

	@Override
	public String status() {
		if (isWandFamilyInst()) {
			// was Wand.status: the charge counter
			if (isLevelKnown()) {
				return (curChargeKnown ? curCharges() : "?") + "/" + maxCharges();
			}
			return Utils.EMPTY_STRING;
		}
		return super.status();
	}

	@NotNull
	@Override
	public String toString() {
		if (isWeaponFamilyInst() && isLevelKnown()) {
			// was Weapon.toString
			return Nlg.format("{0}: \"{1}\"", super.toString(), STR);
		}
		if (isArmorFamilyInst() && isLevelKnown()) {
			// was Armor.toString
			return Utils.format(R.string.Armor_ToString, super.toString(), requiredSTR());
		}
		if (isWandFamilyInst()) {
			// was Wand.toString: charge counter suffix
			String status = status();
			if (!status.equals(Utils.EMPTY_STRING)) {
				return Nlg.format("{0} ({1})", super.toString(), status);
			}
			return super.toString();
		}
		return super.toString();
	}

	@Override
	public boolean isIdentified() {
		if (isMissileFamilyInst()) {
			// was MissileWeapon.isIdentified
			return true;
		}
		if (isWandFamilyInst()) {
			// was Wand.isIdentified
			return super.isIdentified() && wandKnown() && curChargeKnown;
		}
		if (FAMILY_CLASS_ARMOR.equals(family)) {
			// was ClassArmor.isIdentified
			return true;
		}
		if (isRing()) {
			return super.isIdentified() && isKnown();
		}
		return super.isIdentified();
	}

	@Override
	public boolean isUpgradable() {
		if (isShieldFamilyInst()) {
			return upgradableKind;
		}
		if (isMeleeFamilyInst()) {
			return upgradableKind;
		}
		if (isMissileFamilyInst()) {
			return upgradableKind;
		}
		if (FAMILY_CLASS_ARMOR.equals(family)) {
			// was ClassArmor.isUpgradable
			return false;
		}
		if (isArmorFamilyInst()) {
			return upgradableKind;
		}
		if (isRing()) {
			return ringUpgradable;
		}
		return super.isUpgradable();
	}

	public boolean isKnown() {
		if (isWandFamilyInst()) {
			return wandKnown();
		}
		if (!isRing() || alwaysKnown) {
			return true;
		}
		return ringHandler.isKnown(kind);
	}

	public void setKnown() {
		if (isWandFamilyInst()) {
			setWandKnown();
			return;
		}
		if (!isRing()) {
			return;
		}
		if (!isKnown()) {
			ringHandler.know(kind);
		}

		Badges.validateAllRingsIdentified();
	}

	@Override
	public Item identify() {
		if (isWandFamilyInst()) {
			// was Wand.identify: wand kinds + charge knowledge
			setWandKnown();
			curChargeKnown = true;
			super.identify();

			QuickSlot.refresh(getOwner());

			return this;
		}
		if (isRing()) {
			setKnown();
		}
		return super.identify();
	}

	@Override
	public Item upgrade() {
		if (isWandFamilyInst()) {
			// was Wand.upgrade: charges grow with the level
			super.upgrade();

			maxCharges(Math.max(Math.min(maxCharges() + 1, 9), maxCharges()));
			curCharges(Math.max(curCharges(), maxCharges()));

			return this;
		}
		// NOT this.upgrade(false): subclasses override the boolean variant
		// (Armor.inscribe flow) - a virtual redispatch ping-pongs with their
		// super.upgrade() and stack-overflows (Faith ArmoredStatue sweep catch)
		return upgradeImpl(false);
	}

	public Item upgrade(boolean enchant) {
		return upgradeImpl(enchant);
	}

	private Item upgradeImpl(boolean enchant) {
		if (isArmorFamilyInst()) {
			// was Armor.upgrade(boolean): a ScrollOfUpgrade rolls the glyph
			// away unless the inscribe flag came from a Stylus
			if (glyph != null) {
				if (!enchant && Random.Int(level()) > 0 && !Dungeon.isLoading()) {
					GLog.w(StringsManager.getVar(R.string.Armor_Incompatible));
					inscribe(null);
				}
			} else {
				if (enchant) {
					inscribe(Glyph.random());
				}
			}
			return baseUpgrade();
		}
		if (isMeleeFamilyInst()) {
			if (upgradeNoop) {
				// TitanSword: level never changes
				return this;
			}
			setSTR(Math.max(2, requiredSTR() - 1));
			MIN++;
			MAX += tier();
		} else if (isMissileFamilyInst() && returnsToHand) {
			// Boomerang: MIN+1, MAX+2 per upgrade
			MIN += 1;
			MAX += 2;
		}

		if (isWeaponFamilyInst() && !isShieldFamilyInst()) {
			// was Weapon.upgrade(boolean)
			if (getEnchantment() != null) {
				if (!enchant && Random.Int(level()) > 0 && !Dungeon.isLoading()) {
					GLog.w(StringsManager.getVar(R.string.Weapon_Incompatible));
					enchant(null);
				}
			} else {
				if (enchant) {
					enchant(Enchantment.random());
				}
			}
		}

		return baseUpgrade();
	}

	public Item safeUpgrade() {
		return upgrade(getEnchantment() != null);
	}

	@Override
	public Item degrade() {
		if (isWandFamilyInst()) {
			// was Wand.degrade
			super.degrade();

			maxCharges(Math.max(maxCharges() - 1, 0));
			curCharges(Math.min(curCharges(), maxCharges()));

			return this;
		}
		if (isMeleeFamilyInst()) {
			setSTR(requiredSTR() + 1);
			MIN = Math.max(MIN - 1, 0);
			MAX = Math.max(MAX - tier(), 1);
		} else if (isMissileFamilyInst() && returnsToHand) {
			MIN -= 1;
			MAX -= 2;
		}
		return super.degrade();
	}

	// Item.upgrade plus the ring buff re-attach (was Ring.upgrade)
	private Item baseUpgrade() {
		super.upgrade();

		if (isRing()) {
			Buff.detachAllBySource(getOwner(), this);

			Buff buff = buff();
			if (buff != null) {
				buff.setSource(this);
				buff.attachTo(getOwner());
			}
		}

		return this;
	}

	@Override
	public Item random() {
		if (isWandFamilyInst()) {
			// was Wand.random
			if (Random.Float() < 0.5f) {
				upgrade();
				if (Random.Float() < 0.15f) {
					upgrade();
				}
			}

			return this;
		}
		if (isArmorFamilyInst()) {
			// was Armor.random: level roll + 10% glyph
			ItemUtils.random(this);
			if (Random.Int(10) == 0) {
				inscribe(Glyph.random());
			}
			return this;
		}
		if (isRing()) {
			if (kindScript.hasMethod("random") && kindScript.run("random").toboolean()) {
				return this;
			}
			level(Random.Int(1, 3));
			if (Random.Float() < 0.3f) {
				level(-level());
				setCursed(true);
			}
			return this;
		}
		if (FAMILY_MELEE.equals(family)) {
			// was MeleeWeapon.random: Weapon random roll + enchant chance
			ItemUtils.random(this);
			if (Random.Int(10 + level()) == 0) {
				enchant(Enchantment.random());
			}
			return this;
		}
		if (isMissileFamilyInst()) {
			// was MissileWeapon.random
			if (kindScript.hasMethod("randomQty")) {
				LuaValue lo = kindScript.run("randomQty", 0);
				LuaValue hi = kindScript.run("randomQty", 1);
				quantity(Random.Int(lo.toint(), hi.toint()));
				return this;
			}
			if (FAMILY_DART.equals(family)) {
				quantity(Random.Int(5, 15));
				return this;
			}
			if (FAMILY_ARROW.equals(family)) {
				quantity(Random.Int(15, 30));
				return this;
			}
			return this;
		}
		return super.random();
	}

	@Nullable
	public KindRingBuff buff() {
		if (!isRing() || buffName.isEmpty()) {
			return null;
		}
		return new KindRingBuff(this, buffName);
	}

	@Override
	public int price() {
		if (isWandFamilyInst()) {
			// was Wand.price
			return adjustPrice((int) wandBasePrice);
		}
		if (FAMILY_CLASS_ARMOR.equals(family)) {
			// was ClassArmor.price
			return 0;
		}
		if (isArmorFamilyInst()) {
			// was Armor.price: kind price wins, else the tier formula
			if (armorPrice >= 0) {
				return armorPrice;
			}
			int price = 10 * (1 << (armorTier - 1));
			if (glyph != null) {
				price *= 1.5;
			}
			return adjustPrice(price);
		}
		if (isShieldFamilyInst()) {
			return shieldPrice >= 0 ? adjustPrice(shieldPrice) : super.price();
		}
		if (isRing()) {
			return adjustPrice((int) basePrice);
		}
		if (FAMILY_MELEE.equals(family)) {
			// was MeleeWeapon.price
			int price = 20 * (1 << (tier() - 1));
			if (getEnchantment() != null) {
				price *= 1.5;
			}
			return adjustPrice(price);
		}
		if (FAMILY_DART.equals(family)) {
			return quantity() * 2;
		}
		if (isMissileFamilyInst()) {
			// was MissileWeapon.price
			if (kindScript.hasMethod("pricePerUnit")) {
				return (int) (kindScript.runOptional("pricePerUnit", 2) * quantity());
			}
			if (kindScript.hasMethod("price")) {
				return kindScript.runOptional("price", 100);
			}
		}
		return super.price();
	}

	public int requiredSTR() {
		if (isShieldFamilyInst()) {
			return kindScript.runOptional("requiredSTR", 0);
		}
		if (FAMILY_CLASS_ARMOR.equals(family)) {
			// was ClassArmor.requiredSTR (ArmorKit-carried value)
			return classArmorSTR;
		}
		if (isArmorFamilyInst()) {
			// was Armor.requiredSTR
			return Math.max(typicalSTR() - level(), 2);
		}
		if (isWeaponFamilyInst()) {
			// was Weapon.requiredSTR
			return STR;
		}
		return 0;
	}

	public int typicalSTR() {
		if (isShieldFamilyInst()) {
			return kindScript.runOptional("typicalSTR", 0);
		}
		if (isArmorFamilyInst()) {
			// was Armor.typicalSTR
			return 7 + armorTier * 2;
		}
		if (FAMILY_MELEE.equals(family) || FAMILY_BOW.equals(family)) {
			// was MeleeWeapon.typicalSTR
			return kindScript.runOptional("typicalSTR", 8 + tier() * 2);
		}
		return 0;
	}

	// was Armor.typicalDR
	public int typicalDR() {
		if (!isArmorFamilyInst()) {
			return 0;
		}
		return armorTier * 2 + armorDrBonus;
	}

	@Override
	public Glowing glowing() {
		if (isWeaponFamilyInst() && getEnchantment() != null) {
			// was Weapon.glowing
			return getEnchantment().glowing();
		}
		if (isArmorFamilyInst() && glyph != null) {
			// was Armor.glowing
			return glyph.glowing();
		}
		return super.glowing();
	}

	// was Armor.inscribe
	@LuaInterface
	public void inscribe(@Nullable Glyph glyph) {
		this.glyph = glyph;
	}

	@Override
	public void fromJson(JSONObject itemDesc) throws JSONException {
		super.fromJson(itemDesc);

		if (isWandFamilyInst()) {
			// was Wand.fromJson: desc-authored charge floors
			maxCharges(Math.min(wandInitialCharges + level(), 9));
			curCharges(maxCharges());

			curCharges(itemDesc.optInt("charges", curCharges()));
			maxCharges(itemDesc.optInt("maxCharges", maxCharges()));
		}
		if (isWeaponFamilyInst() && itemDesc.has("enchantment")) {
			// was Weapon.fromJson
			enchantment = Enchantment.byKind(itemDesc.getString("enchantment"));
		}
		if (isArmorFamilyInst() && itemDesc.has("glyph")) {
			// was Armor.fromJson
			glyph = Glyph.byKind(itemDesc.getString("glyph"));
		}
	}

	// kind-owned attack proc (melee kinds with the hook skip the enchant
	// path entirely - GoldenSword semantics)
	private int meleeAttackProc(Char attacker, Char defender, int damage) {
		damage = kindScript.runOptional("attackProc", damage, attacker, defender, damage);
		usedForHit();
		return damage;
	}

	public void attackProc(Char attacker, Char defender, int damage) {
		if (isShieldFamilyInst()) {
			kindScript.runOptional("attackProc", damage, attacker, defender, damage);
			return;
		}
		if (FAMILY_MELEE.equals(family)) {
			if (kindScript.hasMethod("attackProc")) {
				meleeAttackProc(attacker, defender, damage);
				return;
			}
			weaponAttackProc(attacker, defender, damage);
			return;
		}
		if (isMissileFamilyInst()) {
			// was MissileWeapon.attackProc: kind proc first, then the base
			// relay + hand-throw detach
			int baseDamage = damage;
			if (kindScript.hasMethod("attackProc")) {
				baseDamage = kindScript.runOptional("attackProc", damage, attacker, defender, damage);
			}

			weaponAttackProc(attacker, defender, baseDamage);

			if (returnsToHand && attacker.rangedWeapon == this) {
				circleBack(defender.getPos(), attacker);
			}

			if (FAMILY_ARROW.equals(family) && firedFrom != null && firedFrom.isEnchanted()) {
				firedFrom.getEnchantment().proc(firedFrom, attacker, defender, baseDamage);
			}

			if (!attacker.rangedWeapon.valid() && stackable) {
				if (!attacker.getBelongings().isEquipped(this)) {
					if (quantity() == 1) {
						doUnequip(attacker, false, false);
					} else {
						detach(null);
					}
				}
			}
		}
	}

	// was Weapon.attackProc: enchant proc + hit-identify
	private void weaponAttackProc(Char attacker, Char defender, int damage) {
		if (getEnchantment() != null) {
			getEnchantment().proc(this, attacker, defender, damage);
		}
		usedForHit();
	}

	public void preAttack(Char tgt) {
		if (FAMILY_MELEE.equals(family) && chainAttack && tgt != null) {
			// Kusarigama: draw the chain when striking beyond melee reach
			Char user = getOwner();
			if (user.level().distance(user.getPos(), tgt.getPos()) > 1) {
				drawChain(tgt.getPos(), user);
			}
		}
	}

	// was Kusarigama.drawChain
	private void drawChain(int tgt, Char caster) {
		CharSprite casterSprite = caster.getSprite();

		casterSprite.zap(tgt);
		casterSprite
				.getParent()
				.add(new KusarigamaChain(casterSprite.center(),
						DungeonTilemap.tileCenterToWorld(tgt)));
	}

	public void postAttack(Char tgt) {
		if (FAMILY_MELEE.equals(family) && kindScript.hasMethod("postAttack")) {
			kindScript.runOptionalNoRet("postAttack", tgt);
		}
	}

	@Override
	public void ownerTakesDamage(int damage) {
		if (isWandFamilyInst()) {
			// was Wand.ownerTakesDamage: chaos charge hook, then the base
			kindScript.runOptionalNoRet("ownerTakesDamage", damage);
			super.ownerTakesDamage(damage);
			return;
		}
		if (FAMILY_MELEE.equals(family) || isShieldFamilyInst()) {
			kindScript.runOptionalNoRet("ownerTakesDamage", damage);
			return;
		}
		super.ownerTakesDamage(damage);
	}

	// NecromancerRobe: killed foes grant a skill point (Item.charDied pipeline)
	@Override
	public void charDied(@NotNull Char chr, @NotNull NamedEntityKind cause) {
		if (isArmorFamilyInst() && kindScript.hasMethod("charDied")) {
			kindScript.runOptionalNoRet("charDied", chr, cause);
			return;
		}
		super.charDied(chr, cause);
	}

	@Override
	public void ownerDoesDamage(int damage) {
		if (isWandFamilyInst()) {
			// was Wand.ownerDoesDamage
			kindScript.runOptionalNoRet("ownerDoesDamage", damage);
			super.ownerDoesDamage(damage);
			return;
		}
		if (FAMILY_MELEE.equals(family) || isShieldFamilyInst()) {
			kindScript.runOptionalNoRet("ownerDoesDamage", damage);
			return;
		}
		super.ownerDoesDamage(damage);
	}

	public int damageRoll(Char user) {
		if (isWandFamilyInst()) {
			// was Wand.damageRoll: staff tier scales with the level, then the
			// regular weapon roll (folding this also FIXES wand bash: the
			// slice-b retarget left it returning 0 for family-less instances)
			float tier = 1 + effectiveLevel() / 3.0f;
			MIN = (int) (tier + user.skillLevel());
			MAX = (int) ((tier * tier - tier + 10) / 2 + user.skillLevel() * tier + effectiveLevel());

			return weaponDamageRoll(user);
		}
		if (isShieldFamilyInst()) {
			// shield bash (shield-as-weapon mode)
			return kindScript.runOptional("damageRoll", 0, user);
		}
		if (isWeaponFamilyInst()) {
			return weaponDamageRoll(user);
		}
		return 0;
	}

	// was Weapon.damageRoll: the base roll plus excess-STR bonuses
	private int weaponDamageRoll(Char user) {
		int damage = Random.NormalIntRange(MIN, MAX);
		int exStr = user.effectiveSTR() - STR;

		if (exStr > 0) {
			if (user.rangedWeapon.valid() && (user.getHeroClass() == HeroClass.HUNTRESS)) {
				damage += Random.IntRange(0, exStr);
			}

			if (user.getHeroClass() == HeroClass.GNOLL) {
				damage += Random.IntRange(0, exStr);
			}
		}
		return damage;
	}

	public float accuracyFactor(Char user) {
		if (isShieldFamilyInst()) {
			return kindScript.runOptional("accuracyFactor", 1f, user);
		}
		if (!isWeaponFamilyInst()) {
			return 1f;
		}
		// was Weapon.accuracyFactor
		int encumbrance = STR - user.effectiveSTR();

		if (isMissileFamilyInst() || FAMILY_BOW.equals(family)) {
			if (user.getHeroClass() == HeroClass.WARRIOR) {
				encumbrance += 3;
			} else if (user.getHeroClass() == HeroClass.DOCTOR) {
				encumbrance += 5;
			} else if (user.getHeroClass() == HeroClass.HUNTRESS) {
				encumbrance -= 2;
			}
		}

		if (FAMILY_MELEE.equals(family)) {
			// bows are excluded (they carry family "bow")
			if (user.getHeroClass() == HeroClass.ELF) {
				encumbrance += 3;
			}
		}

		if (encumbrance > 0 && Random.Float() < 0.05) {
			user.yell(Utils.format(R.string.Accuracy_Decreased, this));
		}

		return
				(encumbrance > 0 ? (float) (ACU / Math.pow(1.5, encumbrance)) : ACU) *
				(imbue == Imbue.ACCURACY ? 1.5f : 1.0f);
	}

	public float attackDelayFactor(Char user) {
		if (isShieldFamilyInst()) {
			return kindScript.runOptional("attackDelayFactor", 1f, user);
		}
		if (!isWeaponFamilyInst()) {
			return 1f;
		}
		// was Weapon.attackDelayFactor
		int encumbrance = STR - user.effectiveSTR();
		if ((isMissileFamilyInst() || FAMILY_BOW.equals(family)) && user.getHeroClass() == HeroClass.HUNTRESS) {
			encumbrance -= 2;
		}

		if (encumbrance > 0 && Random.Float() < 0.05) {
			user.yell(Utils.format(R.string.AttackDelay_Increased, this));
		}

		return
				(encumbrance > 0 ? (float) (DLY * Math.pow(1.2, encumbrance)) : DLY) *
				(imbue == Imbue.SPEED ? 0.6f : 1.0f);
	}

	public int range() {
		if (FAMILY_MELEE.equals(family)) {
			return kindScript.runOptional("range", 1);
		}
		return 1;
	}

	public String getAttackAnimationClass() {
		if (isWeaponFamilyInst()) {
			if (FAMILY_MELEE.equals(family) || isMissileFamilyInst()) {
				String anim = kindScript.runOptional("anim", Utils.EMPTY_STRING);
				if (!anim.isEmpty()) {
					return anim;
				}
			}
			if (animation_class != null && !NO_ANIMATION.equals(animation_class)) {
				return animation_class;
			}
			return NO_ANIMATION;
		}
		return NO_ANIMATION;
	}

	public String getVisualName() {
		if (isWandFamilyInst()) {
			// was Wand.getVisualName: the shared wand sprite
			return "Wand";
		}
		if (FAMILY_MELEE.equals(family) || isMissileFamilyInst()) {
			return kindScript.runOptional("visualName", getEntityKind());
		}
		if (isArmorFamilyInst()) {
			// was Armor.getVisualName: EquipableItem base answers getEntityKind
			return kindScript.runOptional("visualName", getEntityKind());
		}
		return getEntityKind();
	}

	@Override
	public boolean isFliesStraight() {
		if (FAMILY_MISSILE.equals(family) || FAMILY_DART.equals(family)) {
			return kindScript.runOptional("isFliesStraight", super.isFliesStraight());
		}
		if (FAMILY_ARROW.equals(family)) {
			return true;
		}
		return super.isFliesStraight();
	}

	@Override
	public boolean isFliesFastRotating() {
		if (isMissileFamilyInst()) {
			return kindScript.runOptional("isFliesFastRotating", super.isFliesFastRotating());
		}
		return super.isFliesFastRotating();
	}

	@Override
	public int image() {
		if (isMissileFamilyInst() && kindScript.hasMethod("image")) {
			return kindScript.run("image").toint();
		}
		return super.image();
	}

	@Override
	public String imageFile() {
		if (FAMILY_ARROW.equals(family)) {
			return "items/ammo.png";
		}
		return super.imageFile();
	}

	@Override
	public String bag() {
		if (isRing()) {
			return "Keyring";
		}
		if (isMissileFamilyInst()) {
			return "Quiver";
		}
		if (isWandFamilyInst()) {
			// was Wand.bag
			return "WandHolster";
		}
		return super.bag();
	}

	// was MissileWeapon.onThrow (plus the Arrow bow-scaling branch)
	@Override
	protected void onThrow(int cell, @NotNull Char thrower, Char target) {
		if (isMissileFamilyInst()) {
			if (FAMILY_ARROW.equals(family)) {
				arrowOnThrow(cell, thrower, target);
				return;
			}
			if (dropsToFloorOnThrow && target != null && target.valid() && target != thrower) {
				thrower.shoot(target, this);
				dropTo(cell, thrower);
				return;
			}
			if (incendiary && (target == null || !target.valid() || target == thrower)) {
				// IncendiaryDart: seed a fire blob on a flammable landing cell
				if (thrower.level().flammable[cell]) {
					GameScene.add(com.watabou.pixeldungeon.actors.blobs.Blob.seed(cell, 4, "Fire"));
				} else {
					super.onThrow(cell, thrower, target);
				}
				return;
			}
			if (target == null || !target.valid() || target == thrower) {
				super.onThrow(cell, thrower, target);
			} else {
				if (!thrower.shoot(target, this)) {
					miss(cell, thrower, target);
				}
			}
			return;
		}
		super.onThrow(cell, thrower, target);
	}

	// was Arrow.onThrow: scale with the firing bow
	private void arrowOnThrow(int cell, @NotNull Char thrower, Char enemy) {
		if (thrower.bowEquipped()) {
			if (thrower.level().adjacent(thrower.getPos(), cell)
					&& thrower.getHeroClass() != HeroClass.ELF) {
				miss(cell, thrower, enemy);
				return;
			}

			EquipableItem bow = thrower.getItemFromSlot(Belongings.Slot.WEAPON);
			if (!isBowKind(bow)) {
				miss(cell, thrower, enemy);
				return;
			}
			firedFrom = bow;

			MAX = (int) (baseMax * firedFrom.dmgFactor());
			MIN = (int) (baseMin * firedFrom.dmgFactor());
			ACU = (float) (baseAcu * firedFrom.acuFactor());
			DLY = (float) (baseDly * firedFrom.dlyFactor());

			float sDelta = thrower.effectiveSTR() - firedFrom.requiredSTR();

			if (sDelta > 2) {
				MAX += MIN + sDelta;
			}

			if (thrower.getHeroClass() == HeroClass.ELF) {
				ACU *= 1.1f;
				DLY *= 0.9f;
			}

			firedFrom.usedForHit();
			firedFrom.useArrowType(this);

			super.onThrow(cell, thrower, enemy);
		} else {
			miss(cell, thrower, enemy);
		}
	}

	// was MissileWeapon.miss
	private void miss(int cell, Char thrower, Char enemy) {
		if (returnsToHand) {
			circleBack(cell, thrower);
			return;
		}

		if (FAMILY_ARROW.equals(family) && firedFrom != null) {
			firedFrom.onMiss(thrower);
		}

		super.onThrow(cell, thrower, enemy);
	}

	@Override
	public Item burn(int cell) {
		if (FAMILY_ARROW.equals(family)) {
			// was Arrow.burn
			return null;
		}
		if (isArmorFamilyInst() && armorNoAsh) {
			// was Armor.burn: ClothArmor burns away without leaving an ash pile
			return null;
		}
		return super.burn(cell);
	}

	@Override
	public void cast(@NotNull Char user, int dst) {
		if (isMissileFamilyInst() && returnsToHand) {
			throwSlot = getOwner().getBelongings().itemSlot(this);
		}
		super.cast(user, dst);
	}

	// was Boomerang.circleBack: the thrown weapon flies back to the thrower
	// MP lockstep (bd 5mmz S2d): turn-based, the return is settled HERE (the
	// item is back in inventory at throw time); the flight is cosmetics.
	// Realtime keeps the collect-on-arrival pacing.
	private void circleBack(int from, @NotNull final Char owner) {

		if (!Dungeon.realtime()) {
			returnToHand(owner);

			((MissileSprite) owner.getSprite().getParent()
					.recycle(MissileSprite.class)).reset(from, owner.getPos(),
					this, null);
			return;
		}

		((MissileSprite) owner.getSprite().getParent()
				.recycle(MissileSprite.class)).reset(from, owner.getPos(),
				this, () -> returnToHand(owner));
	}

	private void returnToHand(@NotNull final Char owner) {
		// First, return the item to its original inventory slot if it was equipped
		if (throwSlot != null && throwSlot != Belongings.Slot.NONE) {
			owner.getBelongings().setItemForSlot(this, throwSlot);
		} else {
			owner.collect(this);
		}

		// Then, if it was in a quickslot, place it back in the quickslot as well
		int qsIndex = getQuickSlotIndex();
		if (qsIndex >= 0) {
			Item quickslotItem = QuickSlot.getEarlyLoadItem(qsIndex);
			if (quickslotItem == null || quickslotItem == this) {
				// Quickslot is available, set the boomerang back to it
				QuickSlot.selectItem(this, qsIndex);
			}
			// If quickslot is occupied by another item, just leave it in the inventory
		}
		QuickSlot.refresh(owner);
	}

	private boolean notUsableInMelee() {
		if (isMissileFamilyInst()) {
			return !kindUsableInMelee;
		}
		return true;
	}

	// was MeleeWeapon._execute reforge/puller + KindOfBow choose-arrows
	// + Wand._execute zap/disenchant
	@Override
	public void _execute(@NotNull Char chr, @NotNull String action) {
		if (isWandFamilyInst() && action.equals(AC_ZAP)) {
			// was Wand._execute: aim the zap
			chr.getBelongings().setSelectedItem(this);
			chr.selectCell(zapper);
			return;
		}

		if (isWandFamilyInst() && action.equals(AC_DISENCHANT)) {
			// was Wand._execute: the disenchant target picker
			chr.getBelongings().setSelectedItem(this);
			GameScene.selectItem(chr, disenchantSelector, WndBag.Mode.WAND, StringsManager.getVar(R.string.WandOfMagicMissile_SelectWand));
			return;
		}

		if (FAMILY_CLASS_ARMOR.equals(family) && action.equals(special())) {
			// was ClassArmor._execute: the armor special costs skill points
			int cost = chr.getSkillPointsMax() / SPECIAL_COST_MODIFIER;

			if (chr.getSkillPoints() < cost) {
				GLog.w(StringsManager.getVar(R.string.ClassArmor_LowMana));
				return;
			}
			if (!isEquipped(chr)) {
				GLog.w(StringsManager.getVar(R.string.ClassArmor_NotEquipped));
				return;
			}

			doSpecial(chr);
			chr.spendSkillPoints(cost);
			return;
		}
		if (FAMILY_MELEE.equals(family)) {
			if (reforger && AC_REFORGE.equals(action)) {
				chr.getBelongings().setSelectedItem(this);
				GameScene.selectItem(chr, reforgeSelector, WndBag.Mode.WEAPON, StringsManager.getVar(R.string.ShortSword_Select));
				return;
			}
			if (puller && AC_PULL.equals(action)) {
				chr.selectCell(impaler);
				return;
			}
		}
		if (FAMILY_BOW.equals(family) && AC_CHOOSE_ARROWS.equals(action)) {
			GameScene.selectItem(chr,
					(item, selector) -> {
						if (item != null && isArrowKind(item)) {
							useArrowType((EquipableItem) item);
						}
					},
					WndBag.Mode.ARROWS, StringsManager.getVar(R.string.KindOfBow_SelectArrowKind));
			return;
		}
		switch (action) {
			case CommonActions.AC_EQUIP:
				doEquip(chr);
				break;
			case CommonActions.AC_UNEQUIP:
				doUnequip(chr, true);
				break;
			default:
				super._execute(chr, action);
				break;
		}
	}

	@Override
	public ArrayList<String> actions(Char hero) {
		ArrayList<String> actions = super.actions(hero);

		actions.add(isEquipped(hero) ? CommonActions.AC_UNEQUIP : CommonActions.AC_EQUIP);

		if (isWandFamilyInst()) {
			// was Wand.actions: zap availability, mage-only equip, disenchant
			if (curCharges() > 0 || !curChargeKnown) {
				actions.add(AC_ZAP);
			}

			actions.remove(CommonActions.AC_EQUIP);
			actions.remove(CommonActions.AC_UNEQUIP);

			if (hero.getHeroClass() == HeroClass.MAGE
					|| hero.getSubClass() == HeroSubClass.SHAMAN) {

				if (isEquipped(hero)) {
					actions.add(CommonActions.AC_UNEQUIP);
				} else {
					actions.add(CommonActions.AC_EQUIP);
				}
			}

			if (wandDisenchants && effectiveLevel() > 0) {
				actions.add(AC_DISENCHANT);
			}
		}

		if (FAMILY_CLASS_ARMOR.equals(family)
				&& hero.getSkillPoints() >= hero.getSkillPointsMax() / SPECIAL_COST_MODIFIER + 1
				&& isEquipped(hero)) {
			// was ClassArmor.actions
			actions.add(special());
		}

		if (isMeleeFamilyInst()) {
			if (reforger && !isEquipped(hero)) {
				actions.add(AC_REFORGE);
			}
			if (puller && isEquipped(hero)) {
				actions.add(AC_PULL);
			}
		} else if (FAMILY_BOW.equals(family)) {
			boolean hasArrows = false;
			for (Item item : hero.getBelongings().backpack.items) {
				if (isArrowKind(item)) {
					hasArrows = true;
					break;
				}
			}
			if (isEquipped(hero) && hasArrows) {
				actions.add(AC_CHOOSE_ARROWS);
				setDefaultAction(AC_CHOOSE_ARROWS);
			} else {
				setDefaultAction(CommonActions.AC_EQUIP);
			}
		} else if (isMissileFamilyInst()) {
			// was MissileWeapon.actions
			if (!Utils.isOneOf(hero.getHeroClass(), HeroClass.HUNTRESS, HeroClass.ROGUE, HeroClass.GNOLL)) {
				actions.remove(CommonActions.AC_EQUIP);
				actions.remove(CommonActions.AC_UNEQUIP);
			}
		}

		return actions;
	}

	//Equip condition
	public boolean doEquip(@NotNull Char hero) {
		if (isArmorFamilyInst()) {
			// was Armor.doEquip: hero-class/subclass gates (NecromancerRobe)
			if (!gateClass.isEmpty() && !gateClass.equals(hero.getHeroClass().name())) {
				GLog.w(StringsManager.getVar(R.string.NecromancerArmor_NotNecromancer));
				return false;
			}
			if (!gateSub.isEmpty() && !gateSub.equals(hero.getSubClass().name())) {
				GLog.w(StringsManager.getVar(R.string.NecromancerArmor_NotNecromancer));
				return false;
			}
		}
		if (isMissileFamilyInst() && notUsableInMelee()) {
			// was MissileWeapon.doEquip: confirm throwing-only weapons
			// (the bag is lua now - the dimming routes through the live-bag shell)
			if (!WndBag.hasLiveBag()) {
				return false;
			}

			WndBag.setItemsActive(false);

			GameScene.show(
					new WndOptions(StringsManager.getVar(R.string.MissileWeapon_Missiles),
							StringsManager.getVar(R.string.MissileWeapon_Sure),
							StringsManager.getVar(R.string.MissileWeapon_Yes),
							StringsManager.getVar(R.string.MissileWeapon_No)) {

						@Override
						public void onSelect(int index) {
							if (index == 0) {
								baseDoEquip(hero);
							}
							WndBag.updateItems();
						}

						// the bag list is disabled while this dialog is up: re-enable on
						// every way out, not just the buttons (outside tap exits via hide())
						@Override
						public void hide() {
							WndBag.setItemsActive(true);
							super.hide();
						}
					}
			);
			return false;
		}
		return baseDoEquip(hero);
	}

	private boolean baseDoEquip(@NotNull Char hero) {
		Belongings belongings = hero.getBelongings();
		if (!belongings.equip(this, slot(belongings))) {
			return false;
		}
		if (isRing()) {
			// was Ring.doEquip: post-equip kind effect (Detection: search)
			kindScript.runOptionalNoRet("afterEquip", hero);
		}
		if (isArmorFamilyInst()) {
			// was Armor.doEquip: post-equip kind effect (Doctor gas immunity)
			kindScript.runOptionalNoRet("afterEquip", hero);
		}
		return true;
	}

	@Override
	public boolean doPickUp(@NotNull Char hero) {
		if (isRing() && kindScript.hasMethod("doPickUp") && kindScript.run("doPickUp", hero).toboolean()) {
			return true;
		}
		return super.doPickUp(hero);
	}

	// rings equip to the artifact slots; melee/missile kinds use the
	// weapon/left-hand blocked-slot logic, bows always the weapon slot
	// (was the abstract Artifact.slot / KindOfWeapon.slot / KindOfBow.slot)
	public Belongings.Slot slot(Belongings belongings) {
		if (isArmorFamilyInst()) {
			// was Armor.slot
			return Belongings.Slot.ARMOR;
		}
		if (isWandFamilyInst()) {
			// was Wand.slot
			return Belongings.Slot.WEAPON;
		}
		if (isShieldFamilyInst()) {
			// was shields.makeShield.slot: shield goes to the off-hand,
			// falls back to the weapon slot when the off-hand is blocked
			if (belongings.slotBlocked(Belongings.Slot.WEAPON)
					&& belongings.slotBlocked(Belongings.Slot.LEFT_HAND)) {
				return Belongings.Slot.LEFT_HAND;
			}
			if (belongings.slotBlocked(Belongings.Slot.LEFT_HAND)) {
				return Belongings.Slot.WEAPON;
			}
			return Belongings.Slot.LEFT_HAND;
		}
		if (FAMILY_BOW.equals(family)) {
			return Belongings.Slot.WEAPON;
		}
		if (isMeleeFamilyInst() || isMissileFamilyInst()) {
			if (belongings.slotBlocked(Belongings.Slot.WEAPON)
					&& belongings.slotBlocked(Belongings.Slot.LEFT_HAND)) {
				return Belongings.Slot.WEAPON;
			}
			if (belongings.slotBlocked(Belongings.Slot.WEAPON)) {
				return Belongings.Slot.LEFT_HAND;
			}
			return Belongings.Slot.WEAPON;
		}
		return Belongings.Slot.ARTIFACT;
	}

	public Belongings.Slot blockSlot() {
		if (FAMILY_BOW.equals(family) || isWandFamilyInst()) {
			// was Wand.blockSlot (staves occupy the off-hand)
			return Belongings.Slot.LEFT_HAND;
		}
		if (FAMILY_MELEE.equals(family) && kindTwoHanded) {
			return Belongings.Slot.LEFT_HAND;
		}
		return Belongings.Slot.NONE;
	}

	public boolean goodForMelee() {
		if (isShieldFamilyInst()) {
			// shields bash only while held in the weapon slot (lua hook)
			return kindScript.runOptional("goodForMelee", false);
		}
		if (FAMILY_BOW.equals(family)) {
			return false;
		}
		return true;
	}

	public void equippedCursed() {
		if (isRing()) {
			// was Artifact.equippedCursed (rings say it in their own words)
			GLog.n(Utils.format(R.string.Ring_Info2, this));
			return;
		}
		if (isArmorFamilyInst()) {
			// was Armor.equippedCursed
			GLog.n(StringsManager.getVar(R.string.Armor_EquipCursed), this);
			return;
		}
		GLog.n(StringsManager.getVar(R.string.KindOfWeapon_EquipCursed), this);
	}

	// was Weapon.storeInBundle (imbue) + MeleeWeapon/Armor storeInBundle (luaData)
	// + ClassArmor storeInBundle (STR/DR keys kept verbatim for old saves)
	private static final String LUA_DATA = "luaData";
	private static final String KEY_IMBUE = "imbue";
	private static final String KEY_CA_STR = "STR";
	private static final String KEY_CA_DR  = "DR";
	private static final String KEY_WAND_MAX_CHARGES = "maxCharges";
	private static final String KEY_WAND_CUR_CHARGES = "curCharges";

	@Override
	public void storeInBundle(Bundle bundle) {
		super.storeInBundle(bundle);
		if (isWeaponFamilyInst()) {
			bundle.put(KEY_IMBUE, imbue);
		}
		if (isWandFamilyInst()) {
			// was Wand.storeInBundle: charges + optional script state
			bundle.put(KEY_WAND_MAX_CHARGES, maxCharges());
			bundle.put(KEY_WAND_CUR_CHARGES, curCharges());
			if (kindScript.hasMethod("saveData")) {
				bundle.put(LUA_DATA, kindScript.run("saveData").checkjstring());
			}
		} else if (isMeleeFamilyInst() || isArmorFamilyInst()) {
			bundle.put(LUA_DATA, kindScript.run("saveData").checkjstring());
		}
		if (FAMILY_CLASS_ARMOR.equals(family)) {
			bundle.put(KEY_CA_STR, classArmorSTR);
			bundle.put(KEY_CA_DR, classArmorDR);
		}
	}

	@Override
	public void restoreFromBundle(Bundle bundle) {
		super.restoreFromBundle(bundle);
		if (isWeaponFamilyInst()) {
			imbue = bundle.getEnum(KEY_IMBUE, Imbue.class);
		}
		if (FAMILY_CLASS_ARMOR.equals(family)) {
			// optInt-with-current-value, matching the old @Packable defaults
			classArmorSTR = bundle.optInt(KEY_CA_STR, classArmorSTR);
			classArmorDR = bundle.optInt(KEY_CA_DR, classArmorDR);
		}
		if (isWandFamilyInst()) {
			// was Wand.restoreFromBundle
			maxCharges(bundle.getInt(KEY_WAND_MAX_CHARGES));
			curCharges(bundle.getInt(KEY_WAND_CUR_CHARGES));
		}
		if (isWandFamilyInst() || isMeleeFamilyInst() || isArmorFamilyInst()) {
			String luaData = bundle.optString(LUA_DATA, null);
			if (luaData != null) {
				kindScript.run("loadData", luaData);
			} else {
				// kind migrated from a java class: read legacy fields straight
				// from the bundle (ChaosSword/Blade charge, chaos image reselect)
				kindScript.runOptionalNoRet("loadLegacy", bundle);
			}
		}
	}

	// was MeleeWeapon.reforgeSelector: consume another melee weapon for a
	// safe upgrade
	private final WndBag.Listener reforgeSelector = (item, selector) -> {
		if (item != null && isMeleeFamily(item)) {
			selector.getBelongings().removeItem(this);
			Sample.INSTANCE.play(Assets.SND_EVOKE);
			Item.upgradeFx(selector);
			ItemUtils.evoke(selector);
			GLog.w(StringsManager.getVar(R.string.ShortSword_Reforged), item);
			((EquipableItem) item).safeUpgrade();
			selector.spend(TIME_TO_REFORGE);
			Badges.validateItemLevelAcquired(item);
		}
		selector.updateSprite();
		QuickSlot.refresh(selector);
	};

	// was Kusarigama.KusarigamaCellListener: yank the aimed char one cell
	// toward the wielder, chain-drawing regardless of hit
	private final CellSelector.Listener impaler = new CellSelector.Listener() {
		@Override
		public void onSelect(Integer target, @NotNull Char selector) {

			if (target != null) {
				selector.spend(TIME_TO_IMPALE);
				int hitCell = Ballistica.cast(selector.getPos(), target, false, true);

				if (hitCell == selector.getPos()) {
					return;
				}

				if (selector.level().distance(selector.getPos(), hitCell) < 4) {
					Char chr = Actor.findChar(hitCell);

					if (chr != null && chr.isMovable()) {
						chr.placeTo(Ballistica.trace[1]);
						chr.getSprite().move(chr.getPos(), Ballistica.trace[1]);

						selector.observe();
					}

					drawChain(hitCell, selector);
				} else {
					drawChain(Ballistica.trace[4], selector);
				}
			}
		}

		@Override
		public String prompt() {
			return StringsManager.getVar(R.string.Item_DirThrow);
		}

		@Override
		public Image icon() {
			return null;
		}

		public boolean mayBeCanceled() {
			return true;
		}
	};

	// ---- end weapon family ----

	// ---- wand family (was Wand.java) ----

	@LuaInterface
	public void zapCell(Char chr, int cell) {
		// was Wand.zapCell: scripted zaps skip the selector flow
		getDestinationCell(chr.getPos(), cell);
		onZap(cell);
	}

	private void onZap(int cell) {
		onZap(cell, Actor.findChar(cell));
	}

	private void onZap(int cell, Char victim) {
		kindScript.runOptionalNoRet("zap", cell, victim);
	}

	// level + the RingOfPower bonus (wand-specific effective level)
	public int effectiveLevel() {
		return level() + getOwner().buffLevel(BuffFactory.RING_OF_POWER);
	}

	public boolean wandKnown() {
		if (wandAlwaysKnown || !handledWandKinds.contains(kind)) {
			return true;
		}
		return wandHandler.isKnown(kind);
	}

	public void setWandKnown() {
		if (!wandKnown() && wandHandler != null) {
			wandHandler.know(kind);
		}

		Badges.validateAllWandsIdentified();
	}

	@LuaInterface
	public void mobWandUse(Char user, final int tgt) {

		if (user.invalid()) {
			EventCollector.logException(Utils.format("%s attempt of use by invalid char", getEntityKind()));
			return;
		}

		setOwner(user);
		final int cell = getDestinationCell(user.getPos(), tgt);
		wandFx(cell, () -> onZap(cell));
	}

	// Like mobWandUse, but consumes a charge and spends time.
	// Use this for mobs that carry wands as inventory items (MobItemAi).
	// mobWandUse stays free for Crystal/BlackCat/blinkTo which have infinite use.
	public void mobWandUseCharged(Char user, final int tgt) {
		// Spend BEFORE firing the effect: a zap can damage the caster (chain lightning arcing back,
		// blink into a hazard), and that self-damage -> gotDamage -> seekRevenge calls setState()
		// without spending. Spending first guarantees Mob.act's time-progress check passes even
		// when the zap triggers a state flip, preventing the WANDERING<->HUNTING ping-pong that
		// trips the "really confused" breaker.
		user.spend(TIME_TO_ZAP);
		mobWandUse(user, tgt);
		curCharges(curCharges() - 1);
	}

	// was Wand.fx: the missile visuals; the special flows stay java-side.
	// MP lockstep (bd cvrq): turn-based resolves the zap HERE, in queue order
	// (mirror Char.meleeAnimated / Item.cast) - the missile/arc visuals run
	// with a null callback and complete nothing on arrival. Realtime keeps
	// the legacy frame-paced completion (WandOfBlink's zap un-hides the
	// sprite, so firing it under a hidden sprite is safe too).
	private void wandFx(int cell, Callback callback) {
		if (!Dungeon.realtime()) {
			switch (wandFx) {
				case "lightning":
					ItemUtils.lightningArc(this, cell, null);
					break;
				case "blink":
					getOwner().getSprite().setVisible(false);
					MagicMissile.whiteLight(getOwner().getSprite().getParent(), getOwner().getPos(), cell, null);
					Sample.INSTANCE.play(Assets.SND_ZAP);
					break;
				default:
					magicMissileByName(wandFx, getOwner().getSprite().getParent(), getOwner().getPos(), cell, null);
					Sample.INSTANCE.play(Assets.SND_ZAP);
			}
			callback.call();
			return;
		}
		switch (wandFx) {
			case "deathray":
				// WandOfDisintegration: the ray draws to the clamped end of the
				// beam and the zap fires immediately (no missile wait)
				int rayCell = Ballistica.trace[Math.min(Ballistica.distance, effectiveLevel() + 4) - 1];
				getOwner().getSprite().getParent().add(new DeathRay(getOwner().getPos(), rayCell));
				callback.call();
				return;
			case "lightning":
				// WandOfLightning: all arc damage happens inside the fx pass,
				// then the Lightning visual completes the callback
				ItemUtils.lightningArc(this, cell, callback);
				return;
			case "blink":
				getOwner().getSprite().setVisible(false);
				MagicMissile.whiteLight(getOwner().getSprite().getParent(), getOwner().getPos(), cell, callback);
				Sample.INSTANCE.play(Assets.SND_ZAP);
				return;
			default:
				magicMissileByName(wandFx, getOwner().getSprite().getParent(), getOwner().getPos(), cell, callback);
				Sample.INSTANCE.play(Assets.SND_ZAP);
		}
	}

	private static void magicMissileByName(String fxKind, Group parent, int from, int to, Callback callback) {
		switch (fxKind) {
			case "purple":     MagicMissile.purpleLight(parent, from, to, callback); return;
			case "earth":      MagicMissile.earth(parent, from, to, callback);      return;
			case "white":      MagicMissile.whiteLight(parent, from, to, callback); return;
			case "fire":       MagicMissile.fire(parent, from, to, callback);       return;
			case "wool":       MagicMissile.wool(parent, from, to, callback);       return;
			case "poison":     MagicMissile.poison(parent, from, to, callback);     return;
			case "foliage":    MagicMissile.foliage(parent, from, to, callback);    return;
			case "slowness":   MagicMissile.slowness(parent, from, to, callback);   return;
			case "force":      MagicMissile.force(parent, from, to, callback);      return;
			case "coldLight":  MagicMissile.coldLight(parent, from, to, callback);  return;
			case "ice":        MagicMissile.ice(parent, from, to, callback);        return;
			case "shadow":     MagicMissile.shadow(parent, from, to, callback);     return;
			case "blue":
			default:           MagicMissile.blueLight(parent, from, to, callback);  return;
		}
	}

	private void wandUsed() {
		curCharges(curCharges() - 1);
		QuickSlot.refresh(getOwner());

		getOwner().spend(TIME_TO_ZAP);
	}

	private void wandEffect(final int cell, Char selector) {
		setWandKnown();

		Char victim = Actor.findChar(cell);

		QuickSlot.target(this, victim);

		if (curCharges() > 0) {
			wandFx(cell, () -> onZap(cell, victim));
			wandUsed();
			CharUtils.dispelInvisibility(selector);
		} else {

			selector.spend(TIME_TO_ZAP);
			GLog.w(StringsManager.getVar(R.string.Wand_Fizzles));
			setLevelKnown(true);

			if (Random.Int(5) == 0) {
				identify();
			}

			QuickSlot.refresh(getOwner());
		}

	}

	private int getDestinationCell(int src, int target) {
		int cell;
		if (!Dungeon.level.cellValid(target)) {
			cell = src;
		} else {
			cell = Ballistica.cast(src, target, true, wandHitChars, wandHitObjects);
		}

		if (kindScript.hasMethod("destCell")) {
			LuaValue ret = kindScript.run("destCell", src, target);
			if (ret.isnumber()) {
				return ret.toint();
			}
		}
		return cell;
	}

	@LuaInterface
	public int curCharges() {
		return Scrambler.descramble(curCharges);
	}

	@LuaInterface
	public void curCharges(int curCharges) {
		this.curCharges = Scrambler.scramble(curCharges);
	}

	@LuaInterface
	public int maxCharges() {
		return Scrambler.descramble(maxCharges);
	}

	public void maxCharges(int maxCharges) {
		this.maxCharges = Scrambler.scramble(maxCharges);
	}

	@LuaInterface
	public boolean affectTarget() {
		return kindScript.runOptional("affectTarget", true);
	}

	// was SimpleWand.createRandomSimpleWand: the eight battle wands
	// (Crystal.lua random-drop helper)
	@LuaInterface
	public static EquipableItem createRandomSimpleWand() {
		String[] simpleWands = {"WandOfAmok", "WandOfAvalanche", "WandOfDisintegration",
				"WandOfFirebolt", "WandOfLightning", "WandOfPoison", "WandOfRegrowth",
				"WandOfSlowness"};
		return (EquipableItem) ItemFactory.itemByName(Random.element(simpleWands));
	}

	@Override
	protected void act() {
		if (isWandFamilyInst()) {
			// was Wand.act: the recharge tick
			if (curCharges() < maxCharges()) {
				curCharges(curCharges() + 1);
				QuickSlot.refresh(getOwner());
			}

			float time2charge = getOwner().getHeroClass() == HeroClass.MAGE ? TIME_TO_CHARGE
					/ (float) Math.sqrt(1 + effectiveLevel())
					: TIME_TO_CHARGE;
			time2charge -= (float) 0;
			spend(time2charge);
			return;
		}
		super.act();
	}

	// idle particles (Icebolt: snow, Shadowbolt: purple); the scripts name
	// the factory, the framework owns the java-side Factory objects
	@Override
	public Emitter.Factory emitter() {
		if (isWandFamilyInst()) {
			String emitterName = kindScript.runOptional("emitter", Utils.EMPTY_STRING);
			if ("SnowParticle".equals(emitterName)) {
				return SnowParticle.FACTORY;
			}
			if ("PurpleParticle".equals(emitterName)) {
				return PurpleParticle.FACTORY;
			}
		}
		return super.emitter();
	}

	@Override
	public float emitterInterval() {
		if (isWandFamilyInst()) {
			return kindScript.runOptional("emitterInterval", super.emitterInterval());
		}
		return super.emitterInterval();
	}

	// --- WandOfMagicMissile disenchant flow, kind-flag gated ---

	private final WndBag.Listener disenchantSelector = (item, selector) -> {
		if (item != null) {
			selector.getBelongings().removeItem(this);
			Sample.INSTANCE.play( Assets.SND_EVOKE );
			Item.upgradeFx( selector );
			ItemUtils.evoke( selector );
			GLog.w(StringsManager.getVar(R.string.WandOfMagicMissile_Desinchanted), item );
			item.upgrade();
			selector.spend( TIME_TO_DISENCHANT );
			Badges.validateItemLevelAcquired( item );
		}
		selector.updateSprite();
		QuickSlot.refresh(selector);
	};

	// was Zapper: the wand target-selection listener (AC_ZAP flow)
	private final CellSelector.Listener zapper = new CellSelector.Listener() {
		@Override
		public void onSelect(Integer target, @NotNull Char selector) {

			if (target != null) {
				if (target == selector.getPos()) {
					GLog.i(StringsManager.getVar(R.string.Wand_SelfTarget));
					return;
				}

				final int cell = getDestinationCell(selector.getPos(), target);
				selector.getSprite().zap(cell);
				wandEffect(cell, selector);
			}
		}

		@Override
		public String prompt() {
			return StringsManager.getVar(R.string.Wand_Prompt);
		}

		@Override
		public Image icon() {
			return null;
		}

		public boolean mayBeCanceled() {
			return true;
		}
	};

	// ---- end wand family ----

	// ---- shared equipable machinery ----

	//on equip
	public void activate(@NotNull Char ch) {
		equipedTo = ch.getBelongings().itemSlot(this);
		if (isRing()) {
			// was Artifact.activate: the equipped ring's buff attaches by
			// source and detaches on unequip (EquipableItem.deactivate)
			Buff buff = buff();
			if (buff != null) {
				buff.setSource(this);
				buff.attachTo(ch);
			}
		}
		if (isShieldFamilyInst()) {
			// was shields.makeShield.activate (lua): attach the ShieldLeft
			// buff with the STR-based recharge once the slot is known
			kindScript.runOptionalNoRet("activate", ch);
		}
	}

	public void deactivate(@NotNull Char ch) {
		equipedTo = Belongings.Slot.NONE;
		Buff.detachAllBySource(ch, this);
	}

	@LuaInterface
	public String slotName() {
		return equipedTo.name();
	}

	@Override
	public void doDrop(@NotNull Char hero) {
		if (!isEquipped(hero) || doUnequip(hero, false, false)) {
			super.doDrop(hero);
		}
	}

	public float time2equip(@NotNull Char hero) {
		return time2equipBase() / (hero.speed() + 0.01f);
	}

	public float time2equipBase() {
		if (isMissileFamilyInst() && kindTime2equip >= 0) {
			return kindTime2equip;
		}
		return 1;
	}

	protected boolean doUnequip(Char hero, boolean collect, boolean single) {

		if (isArmorFamilyInst()) {
			// was Armor.doUnequip: pre-unequip kind effect
			kindScript.runOptionalNoRet("beforeUnequip", hero);
		}

		if (isCursed()) {
			GLog.w(StringsManager.getVar(R.string.EquipableItem_Unequip), this);
			return false;
		}

		Belongings belongings = hero.getBelongings();

		if (!belongings.unequip(this)) {
			return false;
		}

		hero.spend(time2equip(hero));

		if (collect && !collect(belongings.backpack)) {
			doDrop(hero);
		}

		return true;
	}

	public boolean doUnequip(Char hero, boolean collect) {
		return doUnequip(hero, collect, true);
	}

	public int effectiveDr() {
		if (FAMILY_CLASS_ARMOR.equals(family)) {
			// was ClassArmor.effectiveDr (ArmorKit-carried value)
			return classArmorDR;
		}
		if (isArmorFamilyInst()) {
			// was Armor.effectiveDr
			int dr = armorTier * 2 + level() * armorTier + (glyph != null ? armorTier : 0) + armorDrBonus;
			return kindScript.runOptional("effectiveDr", dr);
		}
		return 0;
	}

	public int defenceProc(Char attacker, Char defender, int damage) {
		if (isArmorFamilyInst()) {
			// was Armor.defenceProc: kind hook, glyph proc, use-identify
			if (kindScript.hasMethod("defenceProc")) {
				damage = kindScript.runOptional("defenceProc", damage, attacker, defender, damage);
			}
			if (glyph != null) {
				damage = glyph.defenceProc(this, attacker, defender, damage);
			}
			if (!isLevelKnown()) {
				if (--hitsToKnow <= 0) {
					setLevelKnown(true);
					GLog.raw(GLog.WARNING + Nlg.msg("Armor_Identify", Dungeon.hero.getGender(), this, toString()));
					Badges.validateItemLevelAcquired(this);
				}
			}
			return damage;
		}
		return damage;
	}

	//Armor visuals
	public boolean hasHelmet() {
		return isArmorFamilyInst() && hasHelmetFlag;
	}
	public boolean hasCollar() {
		return isArmorFamilyInst() && hasCollarFlag;
	}
	public boolean isCoveringHair() {
		return isArmorFamilyInst() && coverHairFlag;
	}
	public boolean isCoveringFacialHair() {
		return isArmorFamilyInst() && coverFacialHairFlag;
	}

	public boolean statsRequirementsSatisfied() {
		return statsRequirementsSatisfiedFor(null);
	}

	// the requirement against a VIEWER rather than the owner: the shop buy
	// lists display the SELLER's items, the tint must read against the
	// buying hero's strength (bd bug1) - null viewer = the owner, as before
	public boolean statsRequirementsSatisfiedFor(@Nullable Char viewer) {
		return displayedRequiredSTR() <= (viewer != null ? viewer : getOwner()).effectiveSTR();
	}

	// the equippability badge of the pet bag grid (was WndPetBag's reflection
	// walk over ItemSlot internals): the slot icon this item equips to on the
	// given owner's belongings, or "" when it equips nowhere for them
	@LuaInterface
	@NotNull
	public String equipBadge(@NotNull Belongings owner) {
		Belongings.Slot slot = slot(owner);
		switch (slot) {
			case WEAPON:
				return "\u2694";
			case ARMOR:
				return "\uD83D\uDCA1";
			case LEFT_HAND:
			case ARTIFACT:
			case LEFT_ARTIFACT:
				return "\uD83D\uDC8D";
			default:
				return "";
		}
	}

	// false when the badge must render as the red ⚠ warning (the item maps to
	// a slot the owner cannot use right now)
	@LuaInterface
	public boolean equipBadgeOk(@NotNull Belongings owner) {
		Belongings.Slot slot = slot(owner);
		return slot != Belongings.Slot.NONE && statsRequirementsSatisfied() && !owner.slotBlocked(slot);
	}

	// what the requirement looks like to the owner - unidentified items show their typical value
	public int displayedRequiredSTR() {
		return isLevelKnown() ? requiredSTR() : typicalSTR();
	}

	public String knownStatsText() {
		return Utils.format(TXT_STRENGTH, requiredSTR());
	}

	public String unknownStatsText() {
		return Utils.format(TXT_TYPICAL_STR, typicalSTR());
	}
}
