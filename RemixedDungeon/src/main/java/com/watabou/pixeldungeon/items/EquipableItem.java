
package com.watabou.pixeldungeon.items;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.mechanics.CommonActions;
import com.nyrds.pixeldungeon.mechanics.LuaScript;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.util.StringsManager;
import com.watabou.pixeldungeon.Badges;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.buffs.Buff;
import com.watabou.pixeldungeon.actors.hero.Belongings;
import com.watabou.pixeldungeon.items.rings.KindRingBuff;
import com.watabou.pixeldungeon.sprites.ItemSpriteSheet;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.utils.Bundle;
import com.watabou.utils.Random;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.luaj.vm2.LuaValue;

/**
 * The one equipable framework base. 2026-12-04 fold: absorbed
 * Artifact/Ring/UsableArtifact (the ring family was the first slice; weapon,
 * armor and wand machinery follow in the same base and their classes die in
 * their own slices). Belongings slots are EquipableItem-typed, so nothing
 * outside dispatches on the family classes anymore.
 *
 * Ring kinds are registered as kind-parameterized factories
 * (ItemFactory.registerItemKind, kind -> new EquipableItem(kind)):
 * kind != null marks a ring instance, and every ring-specific method below
 * guards on it - weapon/armor instances (kind == null) take the plain base
 * behavior until their folds land.
 *
 * Ring data/behavior per kind lives in scripts/items/<Kind>.lua built with
 * scripts/lib/ring.lua (was 14 per-ring java classes). Kind == the legacy
 * class simple name, so name/info resources and old saves resolve unchanged;
 * the identification handler keeps the legacy
 * "class com.watabou...rings.<Kind>" bundle keys verbatim. The equipped buff
 * is {@link KindRingBuff} - runtime-only, kind string "artifactBuff<Buff>"
 * exactly as the per-class buffs had.
 *
 * Ring lua hooks (all optional, self = the script table, item = the ring):
 *   desc(self)                 -> { buff, price, upgradable, identified,
 *                                   image, imageFile, info }
 *   random(self, item)         -> truthy = handled (Haggler/Thorns level(+1))
 *   afterEquip(self, item, chr)  -> post-equip effect (Detection: search)
 *   doPickUp(self, item, chr)    -> truthy = fully handled; nil/false = default collect
 *                                   (Haggler/Thorns: identify + badge, then default)
 *   regenerationBonus / stealthBonus / attackSkillBonus / defenceSkillBonus
 *   hasteLevel(self, item, buff, chr) -> buff level bonus queries
 *   resistances(self, item, buff, chr) -> table of resisted buff kind strings
 *   durationFactor(self, item, buff)   -> Elements duration scaler
 *   defenceProc(self, item, buff, defender, enemy, damage) -> damage
 */
public class EquipableItem extends Item {

	public static final String NO_ANIMATION = "none";
	private static final String TXT_STRENGTH    = ":%d";
	private static final String TXT_TYPICAL_STR = "%d?";

	protected int gender;

	@NotNull
	protected Belongings.Slot equipedTo = Belongings.Slot.NONE;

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

	// kind-string gate for the remaining java sites (was instanceof Ring)
	public static boolean isRingKind(String kind) {
		return kind != null && (handledRingKinds.contains(kind) || alwaysKnownRingKinds.contains(kind));
	}

	// ---- ring instance state (kind != null) ----

	@Nullable
	protected String kind;

	private String gem;

	private int ticksToKnow = 200;

	// per-instance wrapper around the shared per-kind module (see Food)
	private LuaScript kindScript;

	private String buffName  = Utils.EMPTY_STRING;
	private boolean alwaysKnown;
	private boolean upgradable   = true;
	private float basePrice      = 80;

	// legacy newInstance path; plain instances are inert (kind == null)
	public EquipableItem() {
	}

	public EquipableItem(@NotNull String kind) {
		this.kind = kind;
		kindScript = new LuaScript("scripts/items/" + kind, this);
		applyKind();
		if (alwaysKnown) {
			// never in the unknown flow: self-identify without touching the
			// ring handler
			super.identify();
		}
		syncGem();
	}

	// true for ring instances created through the kind-parameterized ctor
	// (was instanceof Ring)
	public boolean isRing() {
		return kind != null;
	}

	private boolean inHandler() {
		return !alwaysKnown && handledRingKinds.contains(kind);
	}

	private void applyKind() {
		// Item's name/info initialize before the kind is known - re-resolve
		name = getClassParam("Name", StringsManager.getVar(R.string.Item_Name), false);
		info = getClassParam("Info", StringsManager.getVar(R.string.Item_Info), false);

		if (!kindScript.hasMethod("desc")) {
			return;
		}
		LuaValue desc = kindScript.run("desc").checktable();
		buffName    = desc.rawget("buff").optjstring(Utils.EMPTY_STRING);
		basePrice   = (float) desc.rawget("price").optdouble(80);
		upgradable  = desc.rawget("upgradable").optboolean(true);
		alwaysKnown = desc.rawget("identified").optboolean(false);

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
		gem = StringsManager.getVars(R.array.Ring_Gems)[ItemStatusHandler.indexByImage(image, images)];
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
			GLog.w(StringsManager.getVar(R.string.Ring_Identify), gemName, trueName());
			Badges.validateItemLevelAcquired(this);
		}
	}

	@Override
	public String getEntityKind() {
		if (kind != null) {
			return kind;
		}
		return super.getEntityKind();
	}

	@Override
	public String name() {
		if (kind == null || alwaysKnown) {
			return super.name();
		}
		return isKnown() ? name : Utils.format(R.string.Ring_Name, gem);
	}

	@Override
	public String desc() {
		if (kind == null || alwaysKnown) {
			return super.desc();
		}
		return isKnown() ? StringsManager.getVar(kind + "_Info") : Utils.format(R.string.Ring_Info, gem);
	}

	@Override
	public String info() {
		if (kind == null || alwaysKnown) {
			return super.info();
		}
		if (isEquipped(Dungeon.hero)) {
			return Utils.format(R.string.Ring_Info3a, desc(), name(), (isCursed() ? StringsManager.getVar(R.string.Ring_Info3b) : "."));
		} else if (isCursed() && isCursedKnown()) {
			return Utils.format(R.string.Ring_Info4, desc(), name());
		} else {
			return desc();
		}
	}

	@Override
	public boolean isIdentified() {
		if (kind == null) {
			return super.isIdentified();
		}
		return super.isIdentified() && isKnown();
	}

	@Override
	public boolean isUpgradable() {
		if (kind == null) {
			return super.isUpgradable();
		}
		return upgradable;
	}

	public boolean isKnown() {
		if (kind == null || alwaysKnown) {
			return true;
		}
		return ringHandler.isKnown(kind);
	}

	public void setKnown() {
		if (kind == null) {
			return;
		}
		if (!isKnown()) {
			ringHandler.know(kind);
		}

		Badges.validateAllRingsIdentified();
	}

	@Override
	public Item identify() {
		if (kind != null) {
			setKnown();
		}
		return super.identify();
	}

	@Override
	public Item upgrade() {
		super.upgrade();

		if (kind == null) {
			return this;
		}

		Buff.detachAllBySource(getOwner(), this);

		Buff buff = buff();
		if (buff != null) {
			buff.setSource(this);
			buff.attachTo(getOwner());
		}

		return this;
	}

	@Override
	public Item random() {
		if (kind == null) {
			return super.random();
		}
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

	@Nullable
	public KindRingBuff buff() {
		if (kind == null || buffName.isEmpty()) {
			return null;
		}
		return new KindRingBuff(this, buffName);
	}

	@Override
	public int price() {
		if (kind == null) {
			return super.price();
		}
		return adjustPrice((int) basePrice);
	}

	@Override
	public String bag() {
		if (kind != null) {
			return "Keyring";
		}
		return super.bag();
	}

	@Override
	public boolean doPickUp(@NotNull Char hero) {
		if (kind != null && kindScript.hasMethod("doPickUp") && kindScript.run("doPickUp", hero).toboolean()) {
			return true;
		}
		return super.doPickUp(hero);
	}

	// ---- end ring family ----

	@Override
	public void _execute(@NotNull Char chr, @NotNull String action ) {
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
	public void doDrop(@NotNull Char hero ) {
		if (!isEquipped( hero ) || doUnequip( hero, false, false )) {
			super.doDrop( hero );
		}
	}

	@Override
	public void cast(final @NotNull Char user, int dst ) {

		if (isEquipped( user )) {
			if (quantity() == 1 && !this.doUnequip( user, false, false )) {
				return;
			}
		}

		super.cast( user, dst );
	}

	public float time2equip(@NotNull Char hero ) {
		return time2equipBase()/(hero.speed()+0.01f);
	}


	public float time2equipBase() {
		return 1;
	}

	@Override
	public ArrayList<String> actions(Char hero ) {
		ArrayList<String> actions = super.actions( hero );
		actions.add(isEquipped(hero) ? CommonActions.AC_UNEQUIP : CommonActions.AC_EQUIP);
		return actions;
	}

	//Equip condition
	public boolean doEquip(@NotNull Char hero ) {
		Belongings belongings = hero.getBelongings();
		if (!belongings.equip(this, slot(belongings))) {
			return false;
		}
		if (kind != null) {
			// was Ring.doEquip: post-equip kind effect (Detection: search)
			kindScript.runOptionalNoRet("afterEquip", hero);
		}
		return true;
	}

	//on equip
	public void activate(@NotNull Char ch) {
		equipedTo = ch.getBelongings().itemSlot(this);
		if (kind != null) {
			// was Artifact.activate: the equipped ring's buff attaches by
			// source and detaches on unequip (EquipableItem.deactivate)
			Buff buff = buff();
			if (buff != null) {
				buff.setSource(this);
				buff.attachTo(ch);
			}
		}
	}

	public void deactivate(@NotNull Char ch) {
		equipedTo = Belongings.Slot.NONE;
		Buff.detachAllBySource(ch,this);
	}

	@LuaInterface
	public String slotName() {
		return equipedTo.name();
	}

	protected boolean doUnequip(Char hero, boolean collect, boolean single) {

		if (isCursed()) {
			GLog.w(StringsManager.getVar(R.string.EquipableItem_Unequip), name() );
			return false;
		}

		Belongings belongings = hero.getBelongings();

		if(!belongings.unequip(this)) {
			return false;
		}

		hero.spend( time2equip( hero ) );

		if (collect && !collect( belongings.backpack )) {
			doDrop(hero);
		}

		return true;
	}

	public boolean doUnequip( Char hero, boolean collect ) {
		return doUnequip( hero, collect, true );
	}

	public String getVisualName() {
		return getEntityKind();
	}

	// rings equip to the artifact slots; weapon/armor kinds override
	// (was the abstract Artifact.slot)
	public Belongings.Slot slot(Belongings belongings) {
		return Belongings.Slot.ARTIFACT;
	}

	public int typicalSTR() {
		return 0;
	}

	public Belongings.Slot blockSlot() {
		return Belongings.Slot.NONE;
	}

	public float accuracyFactor(Char user) {
		return 1f;
	}

	//dual
	public float attackDelayFactor(Char user) {
		return 1f;
	}

	//dual
	public int damageRoll(Char user) {
		return 0;
	}

	//dual
	public void attackProc(Char attacker, Char defender, int damage ) {
	}

	public String getAttackAnimationClass() {
		return NO_ANIMATION;
	}

	public boolean goodForMelee() {
		return true;
	}

	public void equippedCursed() {
		if (kind != null) {
			// was Artifact.equippedCursed (rings say it in their own words)
			GLog.n(Utils.format(R.string.Ring_Info2, name()));
			return;
		}
		GLog.n(StringsManager.getVar(R.string.KindOfWeapon_EquipCursed), name() );
	}

	public int requiredSTR() {
		return 0;
	}

	public int effectiveDr() {
		return 0;
	}

	public int defenceProc(Char attacker, Char defender, int damage) {
		return damage;
	}

	//Armor visuals
	public boolean hasHelmet(){
		return false;
	}
	public boolean hasCollar() {
		return false;
	}
	public boolean isCoveringHair() {
		return false;
	}
	public boolean isCoveringFacialHair() {return false;}

	//former SpecialWeapon
	public int range() {
		return 1;
	}

	public void preAttack(Char tgt ) {
	}

	public void postAttack(Char tgt ) {
	}

	public boolean statsRequirementsSatisfied() {
		return displayedRequiredSTR() <= getOwner().effectiveSTR();
	}

	// what the requirement looks like to the owner - unidentified items show their typical value
	public int displayedRequiredSTR() {
		return isLevelKnown() ? requiredSTR() : typicalSTR();
	}

	public String knownStatsText() {
		return Utils.format(TXT_STRENGTH, requiredSTR());
	}

	public String unknownStatsText() {
		return  Utils.format(TXT_TYPICAL_STR, typicalSTR());
	}
}
