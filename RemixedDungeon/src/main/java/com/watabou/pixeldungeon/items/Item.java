
package com.watabou.pixeldungeon.items;

import com.nyrds.LuaInterface;
import com.nyrds.Packable;
import com.nyrds.generated.BundleHelper;
import com.nyrds.lua.LuaUtils;
import com.nyrds.pixeldungeon.items.ItemOwner;
import com.nyrds.pixeldungeon.items.common.AlchemyBridge;
import com.nyrds.pixeldungeon.items.common.ItemFactory;
import com.nyrds.pixeldungeon.items.common.Library;
import com.nyrds.pixeldungeon.items.common.UnknownItem;
import com.nyrds.pixeldungeon.levels.objects.LevelObject;
import com.nyrds.pixeldungeon.levels.objects.Presser;
import com.nyrds.pixeldungeon.mechanics.CommonActions;
import com.nyrds.pixeldungeon.mechanics.HasPositionOnLevel;
import com.nyrds.pixeldungeon.mechanics.LuaScript;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKind;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKindWithId;
import com.nyrds.pixeldungeon.mechanics.PetInventoryManager;
import com.nyrds.pixeldungeon.mechanics.buffs.BuffFactory;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.ml.actions.CharAction;
import com.nyrds.pixeldungeon.ml.actions.UseItem;
import com.nyrds.pixeldungeon.utils.CharsList;
import com.nyrds.pixeldungeon.utils.DungeonGenerator;
import com.nyrds.pixeldungeon.utils.EntityIdSource;
import com.nyrds.pixeldungeon.utils.ItemsList;
import com.nyrds.pixeldungeon.windows.ScriptedWindow;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.audio.Sample;
import com.nyrds.platform.gfx.BitmapData;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.ModdingMode;
import com.nyrds.util.Scrambler;
import com.watabou.noosa.Image;
import com.watabou.noosa.particles.Emitter;
import com.watabou.pixeldungeon.Assets;
import com.watabou.pixeldungeon.Badges;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.CharUtils;
import com.watabou.pixeldungeon.actors.blobs.Blob;
import com.watabou.pixeldungeon.actors.blobs.Freezing;
import com.watabou.pixeldungeon.actors.buffs.Buff;
import com.watabou.pixeldungeon.actors.hero.Belongings;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.actors.hero.HeroClass;
import com.watabou.pixeldungeon.actors.mobs.Bestiary;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.effects.CellEmitter;
import com.watabou.pixeldungeon.effects.Flare;
import com.watabou.pixeldungeon.effects.Identification;
import com.watabou.pixeldungeon.effects.Speck;
import com.watabou.pixeldungeon.effects.SpellSprite;
import com.watabou.pixeldungeon.effects.Splash;
import com.watabou.pixeldungeon.effects.particles.EnergyParticle;
import com.watabou.pixeldungeon.effects.particles.ShadowParticle;
import com.watabou.pixeldungeon.items.bags.Bag;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.levels.Terrain;
import com.watabou.pixeldungeon.levels.TerrainFlags;
import com.watabou.pixeldungeon.mechanics.Ballistica;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.sprites.Glowing;
import com.watabou.pixeldungeon.sprites.ItemSprite;
import com.watabou.pixeldungeon.sprites.ItemSpriteSheet;
import com.watabou.pixeldungeon.sprites.MissileSprite;
import com.watabou.pixeldungeon.ui.QuickSlot;
import com.watabou.pixeldungeon.utils.BArray;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Nlg;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.pixeldungeon.windows.WndBag;
import com.watabou.pixeldungeon.windows.WndOptions;
import com.watabou.pixeldungeon.windows.WndStory;
import com.watabou.utils.Bundlable;
import com.watabou.utils.Bundle;
import com.watabou.utils.PathFinder;
import com.watabou.utils.Random;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import lombok.Getter;
import lombok.Setter;
import lombok.SneakyThrows;
import lombok.val;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.json.JSONException;
import org.json.JSONObject;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;


public class Item extends Actor implements Bundlable, Presser, NamedEntityKindWithId, HasPositionOnLevel, UnknownItem, Nlg.Formed {

	// ---- root family plumbing (2026-12-04 fold, slice e: the potion/scroll/
	// ---- food/key/codex frameworks folded into Item root; the equipable
	// ---- families (ring/melee/.../wand) dispatch in EquipableItem over the
	// ---- same fields) ----

	// the kind string ("PotionOfHealing", ...); null = a plain base instance
	@Nullable
	protected String kind;

	// which family's machinery applies (the desc "family" key): root families
	// "potion"|"scroll"|"food"|"key"|"codex" here, equipable families in
	// EquipableItem; null = plain base behavior
	@Nullable
	protected String family;

	// per-kind LuaScript shared by every family (per-instance wrapper around
	// the shared per-kind module)
	@Nullable
	protected LuaScript kindScript;

	// root family names - the desc "family" key values, injected by the
	// scripts/lib builders (potion.lua/scroll.lua/food.lua/key.lua/codex.lua)
	public static final String FAMILY_POTION = "potion";
	public static final String FAMILY_SCROLL = "scroll";
	public static final String FAMILY_FOOD   = "food";
	public static final String FAMILY_KEY    = "key";
	public static final String FAMILY_CODEX  = "codex";

	private static final Set<String> equipableFamilies = new HashSet<>(Arrays.asList(
			"ring", "melee", "bow", "missile", "arrow", "dart", "shield",
			"armor", "classArmor", "wand"));

	// kind-string gates for the remaining java sites (were instanceofs);
	// the family itself comes from the kind script desc ("family" key,
	// injected by the scripts/lib builders) - see probeFamily
	private static final java.util.concurrent.ConcurrentHashMap<String, String> familyCache =
			new java.util.concurrent.ConcurrentHashMap<>();

	/**
	 * The family a kind script declares in its desc ("family" key). Cached
	 * per kind - it decides both factory routing (root families -> Item,
	 * equipable families -> EquipableItem, none -> CustomItem) and the ctor
	 * dispatch, and mods can add whole families by declaring the key.
	 */
	@Nullable
	public static String probeFamily(@NotNull String kind) {
		String cached = familyCache.get(kind);
		if (cached != null) {
			return cached.isEmpty() ? null : cached;
		}
		String family = probeFamilyUncached(kind);
		familyCache.put(kind, family == null ? Utils.EMPTY_STRING : family);
		return family;
	}

	// the root family this instance's kind declares in its desc ("family"
	// key), "" when none - the library catalogue groups kinds by it
	@LuaInterface
	@NotNull
	public String getFamily() {
		return family == null ? Utils.EMPTY_STRING : family;
	}

	@Nullable
	private static String probeFamilyUncached(@NotNull String kind) {
		try {
			// target = DUMMY: mod desc functions dereference the bound item
			// (item:level() for scaling); a null target nils them out
			LuaScript probe = new LuaScript("scripts/items/" + kind, ItemsList.DUMMY);
			if (!probe.hasMethod("desc")) {
				return null;
			}
			LuaValue desc = probe.run("desc").checktable();
			LuaValue family = desc.rawget("family");
			return family.isnil() ? null : family.tojstring();
		} catch (Exception e) {
			EventCollector.logException(e, "probeFamily: " + kind);
			return null;
		}
	}

	// legacy newInstance path; plain instances are inert (family == null)
	public Item() {
	}

	// kind-parameterized root-family ctor (ItemFactory routes the root
	// families here); equipable kinds go to the EquipableItem kind ctor
	public Item(@NotNull String kind) {
		this.kind = kind;
		family = probeFamily(kind);
		if (FAMILY_POTION.equals(family)) {
			initPotion();
		} else if (FAMILY_SCROLL.equals(family)) {
			initScroll();
		} else if (FAMILY_FOOD.equals(family)) {
			initFood();
		} else if (FAMILY_KEY.equals(family)) {
			initKey();
		} else if (FAMILY_CODEX.equals(family)) {
			initCodex();
		}
	}

	public boolean isPotionFamily() {
		return FAMILY_POTION.equals(family);
	}

	public boolean isScrollFamily() {
		return FAMILY_SCROLL.equals(family);
	}

	public boolean isFoodFamily() {
		return FAMILY_FOOD.equals(family);
	}

	public boolean isKeyFamily() {
		return FAMILY_KEY.equals(family);
	}

	public boolean isCodexFamily() {
		return FAMILY_CODEX.equals(family);
	}

	// factory routing: the root families instantiate plain Item
	public static boolean isRootFamily(@NotNull String family) {
		return FAMILY_POTION.equals(family) || FAMILY_SCROLL.equals(family)
				|| FAMILY_FOOD.equals(family) || FAMILY_KEY.equals(family)
				|| FAMILY_CODEX.equals(family);
	}

	// ==== potion family (was Potion.java) ====

	// kind constants (java kind refs = factory String constants)
	public static final String POTION_HEALING        = "PotionOfHealing";
	public static final String POTION_EXPERIENCE     = "PotionOfExperience";
	public static final String POTION_TOXIC_GAS      = "PotionOfToxicGas";
	public static final String POTION_LIQUID_FLAME   = "PotionOfLiquidFlame";
	public static final String POTION_STRENGTH       = "PotionOfStrength";
	public static final String POTION_PARALYTIC_GAS  = "PotionOfParalyticGas";
	public static final String POTION_LEVITATION     = "PotionOfLevitation";
	public static final String POTION_MIND_VISION    = "PotionOfMindVision";
	public static final String POTION_PURITY         = "PotionOfPurity";
	public static final String POTION_INVISIBILITY   = "PotionOfInvisibility";
	public static final String POTION_MIGHT          = "PotionOfMight";
	public static final String POTION_FROST          = "PotionOfFrost";
	public static final String POTION_MANA           = "PotionOfMana";

	public static final String SCROLL_IDENTIFY         = "ScrollOfIdentify";
	public static final String SCROLL_MAGIC_MAPPING    = "ScrollOfMagicMapping";
	public static final String SCROLL_RECHARGING       = "ScrollOfRecharging";
	public static final String SCROLL_REMOVE_CURSE     = "ScrollOfRemoveCurse";
	public static final String SCROLL_TELEPORTATION    = "ScrollOfTeleportation";
	public static final String SCROLL_UPGRADE          = "ScrollOfUpgrade";
	public static final String SCROLL_CHALLENGE        = "ScrollOfChallenge";
	public static final String SCROLL_TERROR           = "ScrollOfTerror";
	public static final String SCROLL_LULLABY          = "ScrollOfLullaby";
	public static final String SCROLL_WEAPON_UPGRADE   = "ScrollOfWeaponUpgrade";
	public static final String SCROLL_PSIONIC_BLAST    = "ScrollOfPsionicBlast";
	public static final String SCROLL_MIRROR_IMAGE     = "ScrollOfMirrorImage";
	public static final String SCROLL_DOMINATION       = "ScrollOfDomination";
	public static final String SCROLL_SUMMONING        = "ScrollOfSummoning";
	public static final String SCROLL_CURSE            = "ScrollOfCurse";
	public static final String SCROLL_BLANK            = "BlankScroll";

	public static final String FOOD_RATION             = "Ration";
	public static final String FOOD_OVERPRICED_RATION  = "OverpricedRation";
	public static final String FOOD_PASTY              = "Pasty";
	public static final String FOOD_PSEUDO_PASTY       = "PseudoPasty";
	public static final String FOOD_MYSTERY_MEAT       = "MysteryMeat";
	public static final String FOOD_CHARGRILLED_MEAT   = "ChargrilledMeat";
	public static final String FOOD_FROZEN_CARPACCIO   = "FrozenCarpaccio";
	public static final String FOOD_ROTTEN_MEAT        = "RottenMeat";
	public static final String FOOD_ROTTEN_PASTY       = "RottenPasty";
	public static final String FOOD_ROTTEN_RATION      = "RottenRation";
	public static final String FOOD_CANDY_OF_DEATH     = "CandyOfDeath";
	public static final String FOOD_PUMPKIN_PIE        = "PumpkinPie";
	public static final String FOOD_ROTTEN_PUMPKIN_PIE = "RottenPumpkinPie";
	public static final String FOOD_CHRISTMAS_TURKEY   = "ChristmasTurkey";
	public static final String FOOD_CANDY              = "Candy";

	public static final String AC_MOISTEN = "Potion_ACMoisten";

	public static final String ITEMS_POTIONS_PNG = "items/potions.png";

	private static final float TIME_TO_DRINK = 1f;
	private static final float TIME_TO_MOISTEN = 1f;
	private static final int DISTANCE_SWEEP = 2;
	private static final float TIME_TO_READ = 1f;
	public static final float TIME_TO_EAT = 3f;
	public static final float TIME_TO_UNLOCK = 1f;

	// legacy class packages: identification bundle keys keep these exact
	// forms so per-class-era saves and kind-era saves stay interchangeable
	private static final String POTION_LEGACY_PACKAGE = "com.watabou.pixeldungeon.items.potions";
	private static final String SCROLL_LEGACY_PACKAGE = "com.watabou.pixeldungeon.items.scrolls";

	private static final String[] potions = {
			POTION_HEALING, POTION_EXPERIENCE, POTION_TOXIC_GAS, POTION_LIQUID_FLAME,
			POTION_STRENGTH, POTION_PARALYTIC_GAS, POTION_LEVITATION, POTION_MIND_VISION,
			POTION_PURITY, POTION_INVISIBILITY, POTION_MIGHT, POTION_FROST, POTION_MANA };

	private static final String[] scrolls = {
			SCROLL_IDENTIFY, SCROLL_MAGIC_MAPPING, SCROLL_RECHARGING, SCROLL_REMOVE_CURSE,
			SCROLL_TELEPORTATION, SCROLL_UPGRADE, SCROLL_CHALLENGE, SCROLL_TERROR,
			SCROLL_LULLABY, SCROLL_WEAPON_UPGRADE, SCROLL_PSIONIC_BLAST, SCROLL_MIRROR_IMAGE,
			SCROLL_DOMINATION, SCROLL_SUMMONING, SCROLL_CURSE };

	// known-harmful when identified: default action is throw, drink asks twice
	private static final HashSet<String> harmfulPotionKinds = new HashSet<>(
			Arrays.asList(POTION_LIQUID_FLAME, POTION_TOXIC_GAS, POTION_PARALYTIC_GAS, POTION_FROST));

	// known-beneficial: throwing them away asks twice
	private static final HashSet<String> beneficialPotionThrowKinds = new HashSet<>(
			Arrays.asList(POTION_EXPERIENCE, POTION_HEALING, POTION_LEVITATION, POTION_MIND_VISION,
					POTION_STRENGTH, POTION_INVISIBILITY, POTION_MIGHT, POTION_MANA));

	private static final HashSet<String> inscribableScrolls = new HashSet<>(Arrays.asList(
			SCROLL_IDENTIFY, SCROLL_MAGIC_MAPPING, SCROLL_RECHARGING, SCROLL_REMOVE_CURSE,
			SCROLL_TELEPORTATION, SCROLL_UPGRADE, SCROLL_CHALLENGE, SCROLL_TERROR,
			SCROLL_LULLABY, SCROLL_PSIONIC_BLAST, SCROLL_MIRROR_IMAGE, SCROLL_DOMINATION,
			SCROLL_SUMMONING, SCROLL_CURSE));

	private static final Integer[] potionImages;
	private static final Integer[] scrollImages = {
			ItemSpriteSheet.SCROLL_KAUNAN, ItemSpriteSheet.SCROLL_SOWILO,
			ItemSpriteSheet.SCROLL_LAGUZ, ItemSpriteSheet.SCROLL_YNGVI,
			ItemSpriteSheet.SCROLL_GYFU, ItemSpriteSheet.SCROLL_RAIDO,
			ItemSpriteSheet.SCROLL_ISAZ, ItemSpriteSheet.SCROLL_MANNAZ,
			ItemSpriteSheet.SCROLL_NAUDIZ, ItemSpriteSheet.SCROLL_BERKANAN,
			ItemSpriteSheet.SCROLL_ODAL, ItemSpriteSheet.SCROLL_TIWAZ,
			ItemSpriteSheet.SCROLL_ANSUZ, ItemSpriteSheet.SCROLL_IWAZ,
			ItemSpriteSheet.SCROLL_ALGIZ, ItemSpriteSheet.SCROLL_DAGAZ };

	private static ItemStatusHandlerKinds potionHandler;
	private static ItemStatusHandlerKinds scrollHandler;

	static {
		potionImages = new Integer[13];
		for (int i = 0; i < 13; i++) {
			potionImages[i] = 32 + i;
		}
		// potions are constructed before Dungeon.init in some boot paths
		// (alchemy recipe validation), and the ctor's knownHarmful() would
		// NPE on a null handler; self-init like the rings do,
		// Dungeon.init/restore still replace this with the per-run handler
		initPotionColors();
	}

	public static void initPotionColors() {
		potionHandler = new ItemStatusHandlerKinds(POTION_LEGACY_PACKAGE, potions, potionImages);
	}

	public static void savePotionStatus(Bundle bundle) {
		potionHandler.save(bundle);
	}

	public static void restorePotionStatus(Bundle bundle) {
		potionHandler = new ItemStatusHandlerKinds(POTION_LEGACY_PACKAGE, potions, potionImages, bundle);
	}

	@LuaInterface
	public static HashSet<String> getKnownPotions() {
		return potionHandler.known();
	}

	@LuaInterface
	public static HashSet<String> getUnknownPotions() {
		return potionHandler.unknown();
	}

	public static boolean allPotionsKnown() {
		return potionHandler.allKnown();
	}

	// the canonical healing-drink effect, kept reachable from java
	// (ChaosStaff crit heals; was PotionOfHealing.heal). Lazy: constructing
	// an Item during Item.<clinit> races the CharsList static init.
	private static Item healShim;

	public static void heal(Char ch, float portion) {
		if (healShim == null) {
			healShim = new Item(POTION_HEALING);
		}
		ch.heal((int) (ch.ht() * portion), healShim);
		Buff.detach(ch, BuffFactory.POISON);
		Buff.detach(ch, BuffFactory.CRIPPLE);
		Buff.detach(ch, BuffFactory.WEAKNESS);
		Buff.detach(ch, BuffFactory.BLEEDING);
	}

	private static final int[] splashColors = new int[13];
	static {
		BitmapData bmp = ModdingMode.getBitmapData(ITEMS_POTIONS_PNG);
		int rows = bmp.getWidth() / ItemSprite.SIZE;
		for (int i = 0; i < splashColors.length; i++) {
			int row = i / rows;
			int col = i % rows;
			splashColors[i] = bmp.getPixel(col * ItemSprite.SIZE + 8, row * ItemSprite.SIZE + 10);
		}
	}

	// scroll rune handler
	public static void initScrollLabels() {
		scrollHandler = new ItemStatusHandlerKinds(SCROLL_LEGACY_PACKAGE, scrolls, scrollImages);
	}

	public static void saveScrollStatus(Bundle bundle) {
		scrollHandler.save(bundle);
	}

	public static void restoreScrollStatus(Bundle bundle) {
		scrollHandler = new ItemStatusHandlerKinds(SCROLL_LEGACY_PACKAGE, scrolls, scrollImages, bundle);
	}

	@LuaInterface
	public static HashSet<String> getKnownScrolls() {
		return scrollHandler.known();
	}

	@LuaInterface
	public static HashSet<String> getUnknownScrolls() {
		return scrollHandler.unknown();
	}

	public static boolean allScrollsKnown() {
		return scrollHandler.allKnown();
	}

	@NotNull
	public static Item createRandomScroll() {
		ArrayList<String> inscribable = new ArrayList<>(inscribableScrolls);
		return ItemFactory.itemByName(inscribable.get(Random.Int(inscribable.size())));
	}

	// HUD counter for the depth's iron keys (was IronItem.countIronKeys)
	public static int curDepthKeys = 0;

	public static void countIronKeys() {
		if (Dungeon.isLoading()) {
			return;
		}

		curDepthKeys = 0;

		var levelId = DungeonGenerator.getCurrentLevelId();

		for (Item item : Dungeon.hero().getBelongings().backpack) {
			if (item.isKeyFamily() && "IronKey".equals(item.getEntityKind())
					&& ((Item) item).keyLevelId.equals(levelId)) {
				curDepthKeys++;
			}
		}
	}

	// ---- root family instance state ----

	// potion (was Potion)
	protected int potionLabelIndex = -1;
	private String potionColor = Utils.EMPTY_STRING;
	private boolean potionShattered = false;
	private float potionBasePrice = 20;

	// scroll (was Scroll)
	private String scrollRune = Utils.EMPTY_STRING;
	private float scrollKindPrice = 15;

	// inventory-scroll flow (was InventoryScroll/ScrollUse + the three thin
	// classes): WndBag mode + title strings from the kind desc
	private String inventoryMode = Utils.EMPTY_STRING;
	private String inventoryTitle = Utils.EMPTY_STRING;
	protected static boolean identifiedByUse = false;
	private Char scrollReader;

	// food (was Food)
	public float foodEnergy = 0;
	public String foodMessage = StringsManager.getVar(R.string.Food_Message);
	private float foodKindPrice = -1; // -1 = not sellable (authored price 0 stays 0)

	// key (was Key; @Packable "levelId" key kept verbatim)
	@Packable(defaultValue = "unknown")
	public String keyLevelId = "unknown";

	// codex (was Codex; @Packable keys kept verbatim)
	@Packable(defaultValue = "-1")
	public int codexId = -1;

	@Packable
	public String codexText;

	// ---- root family init (kind ctors) ----

	private void initPotion() {
		kindScript = new LuaScript("scripts/items/" + kind, this);
		stackable = true;
		setDefaultAction(CommonActions.AC_DRINK);
		imageFile = ITEMS_POTIONS_PNG;
		if (potionHandler != null) {
			image = potionHandler.index(kind);
		}
		potionColor = StringsManager.getVars(R.array.Potion_Colors)[ItemStatusHandlerKinds.indexByImage(image, potionImages)];
		applyRootKind();
		if (knownHarmful()) {
			setDefaultAction(AC_THROW);
		}
	}

	private void initScroll() {
		// scroll kinds may carry a top-level image function (BlankScroll's
		// blank-parchment cell); without it the base Item image 0 renders the
		// skull placeholder
		{
			LuaScript scrollScript = new LuaScript("scripts/items/" + kind, "scripts/lib/emptykind", this);
			int imageOverride = scrollScript.runOptional("image", -1);
			if (imageOverride >= 0) {
				setImage(imageOverride);
			}
		}
		kindScript = ModdingMode.isResourceExists("scripts/items/" + kind + ".lua")
				? new LuaScript("scripts/items/" + kind, this)
				: null;
		stackable = true;
		setDefaultAction(CommonActions.AC_READ);
		applyRootKind();

		if (kind.equals(SCROLL_BLANK)) {
			return;
		}
		if (scrollHandler != null) {
			image = scrollHandler.index(kind);
		}
		scrollRune = StringsManager.getVars(R.array.Scroll_Runes)[ItemStatusHandlerKinds.indexByImage(image, scrollImages)];
	}

	private void initFood() {
		kindScript = new LuaScript("scripts/items/" + kind, this);
		stackable = true;
		setDefaultAction(CommonActions.AC_EAT);
		applyRootKind();
	}

	private void initKey() {
		keyLevelId = DungeonGenerator.getCurrentLevelId();
		stackable = false;
		kindScript = new LuaScript("scripts/items/" + kind, "scripts/lib/emptykind", this);
		int imageOverride = kindScript.runOptional("image", -1);
		if (imageOverride >= 0) {
			setImage(imageOverride);
		}
	}

	private void initCodex() {
		stackable = false;
		imageFile = "items/books.png";
		image = 4;
	}

	private void applyRootKind() {
		// Item's name/info fields initialize before any ctor body runs, i.e.
		// before kind is set - re-resolve them now that the kind is known
		name = getClassParam("Name", StringsManager.getVar(R.string.Item_Name), false);
		info = getClassParam("Info", StringsManager.getVar(R.string.Item_Info), false);

		if (kindScript == null || !kindScript.hasMethod("desc")) {
			return;
		}
		LuaValue desc = kindScript.run("desc").checktable();

		if (isPotionFamily()) {
			// was Potion.applyKind
			potionLabelIndex = desc.rawget("labelIndex").optint(-1);
			potionBasePrice = (float) desc.rawget("price").optdouble(20);
		} else if (isScrollFamily()) {
			// was Scroll.applyKindDesc + the thin-class instance initializers
			scrollKindPrice = (float) desc.rawget("price").optdouble(15);
			inventoryMode = desc.rawget("mode").optjstring(Utils.EMPTY_STRING);
			inventoryTitle = StringsManager.maybeId(desc.rawget("inventoryTitle").optjstring(Utils.EMPTY_STRING));
		} else if (isFoodFamily()) {
			// was Food.applyKind
			foodEnergy = (float) desc.rawget("energy").optdouble(0);
			foodMessage = StringsManager.maybeId(desc.rawget("message").optjstring(foodMessage));
			foodKindPrice = (float) desc.rawget("price").optdouble(-1);
			int img = desc.rawget("image").optint(-1);
			if (img >= 0) {
				image = img;
			}
			String imgFile = desc.rawget("imageFile").optjstring(null);
			if (imgFile != null) {
				imageFile = imgFile;
			}
		}
	}

	// ==== root family behaviors (new methods, no Item-base collisions) ====

	// ---- potion family ----

	public boolean knownHarmful() {
		return potionKnown() && harmfulPotionKinds.contains(kind);
	}

	public boolean potionKnown() {
		return potionHandler.isKnown(kind);
	}

	@LuaInterface
	public void setPotionKnown() {
		if (!potionKnown()) {
			potionHandler.know(kind);
		}

		Badges.validateAllPotionsIdentified();
	}

	@LuaInterface
	public String color() {
		return potionColor;
	}

	protected boolean canShatter() {
		if (!potionShattered) {
			potionShattered = true;
			return true;
		}
		return false;
	}

	public void shatter(int cell) {
		if (kindScript.hasMethod("shatter")) {
			kindScript.run("shatter", cell);
			return;
		}
		GLog.i(Utils.format(R.string.Potion_Shatter, color()));
		Sample.INSTANCE.play(Assets.SND_SHATTER);
		splash(cell);
	}

	protected void drink(Char hero) {
		detach(hero.getBelongings().backpack);

		onThrow(hero.getPos(), hero, hero);

		Sample.INSTANCE.play(Assets.SND_DRINK);

		hero.doOperate(TIME_TO_DRINK);
		potionShattered = false;
	}

	private void moisten(Char hero) {
		GameScene.selectItem(hero, moistenSelector, WndBag.Mode.MOISTABLE, StringsManager.getVar(R.string.Potion_SelectForMoisten));
		hero.doOperate(TIME_TO_MOISTEN);
	}

	private final WndBag.Listener moistenSelector = (item, selector) -> {
		if (item != null) {
			if (EquipableItem.isArrowKind(item)) {
				moistenArrow((EquipableItem) item, item.getOwner());
			}
			if (item.isScrollFamily()) {
				moistenScroll(item, item.getOwner());
			}
			if (item.isFoodFamily() && item.isRotten()) {
				moistenRottenFood(item, item.getOwner());
			}
		}
	};

	protected void apply(Char hero) {
		if (kindScript.hasMethod("apply")) {
			kindScript.run("apply", hero);
			return;
		}
		shatter(hero.getPos());
	}

	private boolean isMagicWell(Level level, int cell) {
		return level.blobAmountAt("WaterOfAwareness", cell) > 0
				|| level.blobAmountAt("WaterOfHealth", cell) > 0
				|| level.blobAmountAt("WaterOfTransmutation", cell) > 0;
	}

	@LuaInterface
	public void splash(int cell) {
		// frost-shatter of a carried potion on a dying char reports pos -1:
		// no cell, no splash (the shatter itself still ran)
		if (!GameScene.isSceneReady() || !Dungeon.level.cellValid(cell)) {
			return;
		}
		Splash.at(cell, splashColors[ItemStatusHandlerKinds.indexByImage(image, potionImages)], 5);
	}

	public float potionBasePrice() {
		return potionBasePrice;
	}

	@LuaInterface
	public double qualityFactor() {
		return 1;
	}

	// PotionOfPurity shatter: clear Toxic/Paralytic/Confusion gas within 2 cells
	// of the impact (was PotionOfPurity.shatter's pathfinder sweep)
	@LuaInterface
	public void purityShatter(int cell) {
		Level level = getOwner().level();
		PathFinder.buildDistanceMap(cell, BArray.not(level.losBlocking, null), (int) (DISTANCE_SWEEP * qualityFactor()));
		boolean procd = false;
		Blob[] blobs = {
				level.blobAt("ToxicGas"),
				level.blobAt("ParalyticGas"),
				level.blobAt("ConfusionGas")
		};
		for (Blob blob : blobs) {
			if (blob == null) {
				continue;
			}
			for (int i = 0; i < level.getLength(); i++) {
				if (PathFinder.distance[i] < Integer.MAX_VALUE) {
					int value = blob.cur[i];
					if (value > 0) {
						blob.cur[i] = 0;
						blob.setVolume(blob.getVolume() - value);
						procd = true;
						CellEmitter.get(i).burst(Speck.factory(Speck.DISCOVER), 1);
					}
				}
			}
		}
		boolean heroAffected = PathFinder.distance[Dungeon.hero().getPos()] < Integer.MAX_VALUE;

		if (procd) {
			splash(cell);
			Sample.INSTANCE.play(Assets.SND_SHATTER);
			setPotionKnown();
			if (heroAffected) {
				GLog.p(StringsManager.getVar(R.string.PotionOfPurity_Freshness));
			}
		} else {
			// caveman: do NOT call shatter() here - the kind script's shatter hook
			// dispatches back into purityShatter, an infinite lua<->java recursion
			// (found by the lua auto test, 7.7GB log + OOM). The lines below already
			// mirror the base no-hook shatter behavior.
			GLog.i(Utils.format(R.string.Potion_Shatter, color()));
			Sample.INSTANCE.play(Assets.SND_SHATTER);
			splash(cell);
			if (heroAffected) {
				GLog.i(StringsManager.getVar(R.string.PotionOfPurity_Freshness));
				setPotionKnown();
			}
		}
	}

	// PotionOfFrost shatter: freeze everything within 2 cells of the impact
	@LuaInterface
	public void frostShatter(int cell) {
		if (!canShatter()) {
			return;
		}
		Level level = Dungeon.level;
		PathFinder.buildDistanceMap(cell, BArray.not(level.losBlocking, null), (int) (DISTANCE_SWEEP * qualityFactor()));
		for (int i = 0; i < level.getLength(); i++) {
			if (PathFinder.distance[i] < Integer.MAX_VALUE) {
				Freezing.affect(i);
			}
		}
		splash(cell);
		Sample.INSTANCE.play(Assets.SND_SHATTER);
		setPotionKnown();
	}

	protected int reallyMoistArrows(EquipableItem arrow, Char owner) {
		int quantity = detachMoistenItems(arrow, (int) (10 * qualityFactor()));
		moistenEffective(owner);
		GLog.i(StringsManager.getVar(R.string.Potion_ArrowMoisten));
		return quantity;
	}

	protected void moistenRottenFood(Item rottenFood, Char owner) {
		if (kindScript.hasMethod("moistenRottenFood")) {
			kindScript.run("moistenRottenFood", rottenFood, owner);
			return;
		}
		moistenUseless(owner);
	}

	protected void moistenScroll(Item scroll, Char owner) {
		if (kindScript.hasMethod("moistenScroll")) {
			// truthy lua return = replacement scroll kind string
			LuaValue ret = kindScript.run("moistenScroll", scroll, owner);
			if (ret.isstring()) {
				int quantity = detachMoistenItems(scroll, scroll.quantity());
				Item replacement = ItemFactory.itemByName(ret.tojstring());
				replacement.quantity(quantity);
				owner.collect(replacement);
				return;
			}
			return; // lua handled it (fly-away etc.)
		}
		moistenUseless(owner);
	}

	protected void moistenArrow(EquipableItem arrow, Char owner) {
		if (kindScript.hasMethod("moistenArrow")) {
			LuaValue ret = kindScript.run("moistenArrow", arrow, owner);
			if (ret.isstring()) {
				int quantity = reallyMoistArrows(arrow, owner);
				Item moistened = ItemFactory.itemByName(ret.tojstring());
				moistened.quantity(quantity);
				owner.collect(moistened);
				return;
			}
			return; // lua handled it
		}
		moistenUseless(owner);
	}

	private void moistenUseless(@NotNull Char owner) {
		detach(owner.getBelongings().backpack);
		GLog.i(StringsManager.getVar(R.string.Potion_MoistenUseless));
		owner.doOperate(TIME_TO_MOISTEN);
	}

	@LuaInterface
	public void moistenEffective(@NotNull Char owner) {
		detach(owner.getBelongings().backpack);
		identify();
		owner.doOperate(TIME_TO_MOISTEN);
	}

	@LuaInterface
	public int detachMoistenItems(Item item, int maxQuantity) {
		setPotionKnown();
		int quantity = item.quantity();

		if (quantity <= maxQuantity) {
			Char owner = getOwner();

			if (item.equals(owner.getItemFromSlot(Belongings.Slot.WEAPON))) {
				owner.getBelongings().setItemForSlot(ItemsList.DUMMY, Belongings.Slot.WEAPON);
			} else {
				item.detachAll(owner.getBelongings().backpack);
			}
		} else {
			item.quantity(item.quantity() - maxQuantity);
			quantity = maxQuantity;
		}
		return quantity;
	}

	// ---- scroll family ----

	// the read effect lives in scripts/items/<Kind>.lua (hook doRead); the two
	// grid-sweep reads (magic mapping, summoning) call their named java
	// helpers from there
	protected void doRead(@NotNull Char reader) {
		if (kindScript != null) {
			kindScript.run("doRead", reader);
		}
	}

	public boolean scrollKnown() {
		return scrollHandler.isKnown(kind);
	}

	@LuaInterface
	public void setScrollKnown() {
		if (!scrollKnown()) {
			scrollHandler.know(kind);
		}

		Badges.validateAllScrollsIdentified();
	}

	// ScrollOfMagicMapping effect: map the whole level, reveal secrets
	@LuaInterface
	public void magicMappingRead(@NotNull Char reader) {
		Level level = reader.level();
		int length = level.getLength();
		int[] map = level.map;
		boolean[] mapped = level.mapped;
		boolean[] discoverable = level.discoverable;
		boolean noticed = false;
		for (int i = 0; i < length; i++) {
			int terr = map[i];
			if (discoverable[i]) {
				mapped[i] = true;
				if ((TerrainFlags.flags[terr] & TerrainFlags.SECRET) != 0) {
					level.set(i, Terrain.discover(terr));
					GameScene.updateMap(i);
					if (Dungeon.isCellVisible(i)) {
						GameScene.discoverTile(i);
						discoverStatic(i);
						noticed = true;
					}
				}
			}
		}
		for (var lo : level.getAllLevelObjects()) {
			if (lo.secret()) {
				lo.discover();
				discoverStatic(lo.getPos());
				noticed = true;
			}
		}
		reader.observe();
		GLog.i(StringsManager.getVar(R.string.ScrollOfMagicMapping_Layout));
		if (noticed) {
			Sample.INSTANCE.play(Assets.SND_SECRET);
		}
		SpellSprite.show(reader, SpellSprite.MAP);
		Sample.INSTANCE.play(Assets.SND_READ);
		CharUtils.dispelInvisibility(reader);
		setScrollKnown();
		reader.spend(TIME_TO_READ);
	}

	// was ScrollOfMagicMapping.discover - the search-jaunt sparkle
	@LuaInterface
	public static void discoverStatic(int cell) {
		CellEmitter.get(cell)
				.start(Speck.factory(Speck.DISCOVER), 0.1f, 4);
	}

	// ScrollOfSummoning effect: a random (pettable) mob appears beside the reader
	@LuaInterface
	public void summoningRead(@NotNull Char reader) {
		Level level = Dungeon.level;
		if (level.isBossLevel() || !level.cellValid(level.randomRespawnCell())) {
			GLog.w(Utils.format(R.string.Using_Failed_Because_Magic, this));
			return;
		}
		int cell = level.getEmptyCellNextTo(reader.getPos());
		if (level.cellValid(cell)) {
			Mob mob = Bestiary.mob(level);
			GLog.i(StringsManager.getVar(R.string.ScrollOfSummoning_Info_2));
			if (mob.canBePet()) {
				Mob.makePet(mob, reader.getId());
			} else {
				GLog.w(Utils.format(R.string.Mob_Cannot_Be_Pet, mob));
			}
			CharUtils.appear(mob, cell);
		} else {
			GLog.w(StringsManager.getVar(R.string.No_Valid_Cell));
		}
		setScrollKnown();
		SpellSprite.show(reader, SpellSprite.SUMMON);
		Sample.INSTANCE.play(Assets.SND_READ);
		CharUtils.dispelInvisibility(reader);
		reader.spend(TIME_TO_READ);
	}

	// --- shared scroll helpers (were Scroll statics; RPD.Scroll surface) ---

	// was ScrollOfRemoveCurse.uncurseItem
	@LuaInterface
	public static boolean uncurseItem(boolean procced, Item item) {
		if (item != null && item.isCursed()) {
			item.setCursed(false);
			procced = true;
		}
		return procced;
	}

	// was ScrollOfRemoveCurse.uncurse(Belongings)
	@LuaInterface
	public static boolean uncurseAll(@NotNull Char reader) {
		Belongings belongings = reader.getBelongings();
		Iterator<Item> itemIterator = belongings.iterator();
		boolean procced = false;
		while (itemIterator.hasNext()) {
			procced = uncurseItem(procced, itemIterator.next());
		}
		return procced;
	}

	// was ScrollOfRemoveCurse.uncurse(hero, item) single-item form with fx
	@LuaInterface
	public static void uncurseAndFx(@NotNull Char hero, Item item) {
		boolean procced = uncurseItem(false, item);
		if (procced) {
			hero.getSprite().emitter().start(ShadowParticle.UP, 0.05f, 10);
		}
	}

	// was ScrollOfCurse.curse(hero, item) single-item form
	@LuaInterface
	public static void curseItem(@NotNull Char hero, Item item) {
		if (!item.isCursed()) {
			item.setCursed(true);
			item.setCursedKnown(true);
			if (item.isCursed()) {
				hero.getSprite().emitter().start(ShadowParticle.UP, 0.05f, 10);
			}
		}
	}

	// was Item.identifyItem
	@LuaInterface
	public static void identifyItem(@NotNull Char ch, @NotNull Item item) {
		Identification identification =
				new Identification(ch.getSprite().center().offset(0, -16));
		GameScene.addToMobLayer(identification);
		item.identify();
		GLog.i(Utils.format(R.string.ScrollOfIdentify_Info1, item));
		Badges.validateItemLevelAcquired(item);
	}

	// the Flare effect for read scripts, minted java-side so the per-kind
	// lua needs no Flare instance plumbing
	@LuaInterface
	public static void showFlare(@NotNull Char target, int n, int width, int color, float time) {
		Flare flare = new Flare(n, width);
		if (color != 0) {
			flare.color(color, true);
		}
		flare.show(target.getSprite(), time);
	}

	// was Item.upgradeFx(hero) - upgrade sparkle
	@LuaInterface
	public static void upgradeFx(@NotNull Char hero) {
		hero.getSprite().emitter().start(Speck.factory(Speck.UP), 0.2f, 3);
	}

	// was ScrollOfRecharging.charge(hero) - recharge sparkle
	@LuaInterface
	public static void chargeFx(@NotNull Char hero) {
		hero.getSprite().centerEmitter().burst(EnergyParticle.FACTORY, 15);
	}

	// inventory-scroll flow (was InventoryScroll + ScrollUse + the three thin
	// java classes): desc "mode"/"inventoryTitle" + the script onItemSelected
	// hook; the reader picks an item, cancellation asks back
	private void inventoryScrollRead(@NotNull Char reader) {
		if (!scrollKnown()) {
			setScrollKnown();
			identifiedByUse = true;
		} else {
			identifiedByUse = false;
		}

		scrollReader = reader;

		GameScene.selectItem(reader, scrollUseListener(), WndBag.Mode.valueOf(inventoryMode), inventoryTitle);
	}

	private WndBag.Listener scrollUseListener() {
		return (item, selector) -> {
			if (item != null) {
				if (kindScript != null && kindScript.hasMethod("onItemSelected")) {
					kindScript.run("onItemSelected", item, selector);
				}
				selector.spend(TIME_TO_READ);
				Sample.INSTANCE.play(Assets.SND_READ);
				CharUtils.dispelInvisibility(selector);
			} else if (identifiedByUse) {
				confirmScrollCancellation();
			} else {
				collect(selector.getBelongings().backpack);
			}
		};
	}

	private void confirmScrollCancellation() {
		GameScene.show(new WndOptions(name(),
				StringsManager.getVar(R.string.InventoryScroll_Warning),
				StringsManager.getVar(R.string.InventoryScroll_Yes),
				StringsManager.getVar(R.string.InventoryScroll_No)) {
			@Override
			public void onSelect(int index) {
				switch (index) {
					case 0:
						getOwner().spend(TIME_TO_READ);
						identifiedByUse = false;
						break;
					case 1:
						GameScene.selectItem(scrollReader, scrollUseListener(), WndBag.Mode.valueOf(inventoryMode), inventoryTitle);
						break;
				}
			}

			public void onBackPressed() {
			}
		});
	}

	// ---- food family ----

	// rotten kinds mark themselves via the molder hook; java UX (moisten
	// selector, item button enable) only asks the boolean
	public boolean isRotten() {
		return isFoodFamily() && kindScript != null && kindScript.hasMethod("molder");
	}

	// rotten kinds keep purify reachable from java (PotionOfPurity moisten
	// path); the fresh target is authored in the script
	public Item purify() {
		if (isFoodFamily() && kindScript != null && kindScript.hasMethod("purify")) {
			LuaValue ret = kindScript.run("purify");
			if (ret.isstring()) {
				return ItemFactory.itemByName(ret.tojstring());
			}
		}
		return this;
	}

	// ---- key family ----

	public int keyDepth() {
		return DungeonGenerator.getLevelDepth(keyLevelId);
	}

	// ---- codex family ----

	protected void codexDoRead(Char hero) {
		if (codexText != null && !codexText.isEmpty() && !codexText.equals("Unknown")) {
			WndStory.showCustomStory(codexText);
		} else {
			WndStory.showCustomStory(StringsManager.getVars(R.array.Codex_Story)[getCodexId()]);
		}
	}

	private int getCodexId() {
		int maxId = StringsManager.getVars(R.array.Codex_Story).length;
		if (codexId < 0) {
			codexId = Random.Int(maxId);
		}

		if (codexId > maxId - 1) {
			codexId = 0;
		}

		return codexId;
	}


    private static final String TXT_TO_STRING = "{0}";
    private static final String TXT_TO_STRING_X = "{0} x{1}";
    private static final String TXT_TO_STRING_LVL = "{0}{1}";
    private static final String TXT_TO_STRING_LVL_X = "{0}{1} x{2}";


    private static final float TIME_TO_THROW = 1.0f;
    protected static final float TIME_TO_PICK_UP = 1.0f;
    private static final float TIME_TO_DROP = 0.5f;

    protected static final String AC_DROP = "Item_ACDrop";
    protected static final String AC_THROW = "Item_ACThrow";
    private static final String AC_PICK_UP = "Item_ACPickup";
    private static final String AC_ALCHEMY = "Item_ACAlchemy";

    @NotNull
    private String defaultAction = AC_THROW;

    @Packable(defaultValue = "-1")//EntityIdSource.INVALID_ID
    public int id = EntityIdSource.INVALID_ID;

    @NotNull
    protected String name = getClassParam("Name", StringsManager.getVar(R.string.Item_Name), false);
    @NotNull
    protected String info = getClassParam("Info", StringsManager.getVar(R.string.Item_Info), false);
    @NotNull
    protected final String info2 = getClassParam("Info2", StringsManager.getVar(R.string.Item_Info2), false);

    @Setter
    protected int image = 0;
    protected final int overlayIndex = -1;

    static private final String overlayFile = "items/overlays.png";
    protected String imageFile;

    public boolean stackable = false;

    private int quantity = Scrambler.scramble(1);

    private int level = Scrambler.scramble(0);


    @Getter
    @Setter
    private Image customImage = null;

    @Packable
    @Getter
    @Setter
    public boolean levelKnown = false;

    @Packable
    @Getter
    @Setter
    public boolean cursed;

    @Packable
    @Getter
    @Setter
    public boolean cursedKnown;

    @Setter
    @Getter
    @Packable(defaultValue = "-1")
    public int quickSlotIndex = -1;


    private static final Comparator<Item> itemComparator = (lhs, rhs) -> {

        if (lhs.isIdentified() && !rhs.isIdentified()) {
            return -1;
        }

        if (!lhs.isIdentified() && rhs.isIdentified()) {
            return 1;
        }

        if (!lhs.isIdentified() && !rhs.isIdentified()) {
            return 0;
        }

        return lhs.price() - rhs.price();
    };

    @LuaInterface
    public LuaTable actions_l(Char hero) {
        return LuaUtils.CollectionToTable(actions(hero));
    }

    public ArrayList<String> actions(Char hero) {
        ArrayList<String> actions = new ArrayList<>();

        // the alchemy action shows while the hero could brew something with
        // this item right now (the gate lives in scripts/lib/alchemy.lua)
        boolean hasRecipesWithItem = AlchemyBridge.itemCanBrew(hero, getEntityKind());

        if (heap == null) {
            if (!isEquipped(hero)) {
                actions.add(AC_DROP);
            }
            actions.add(AC_THROW);

            // Add ALCHEMY action if player has recipes that include this item and has enough ingredients
            if (hasRecipesWithItem) {
                actions.add(AC_ALCHEMY);
            }

            // Pet inventory actions
            if (hero instanceof Hero) {
                Hero h = (Hero) hero;
                if (PetInventoryManager.hasPets(h)) {
                    if (!isEquipped(h)) {
                        actions.add(CommonActions.AC_GIVE_TO_PET);
                    }
                }
            } else if (hero instanceof Mob) {
                Mob pet = (Mob) hero;
                if (pet.isPet() && pet.getOwner() != null && pet.getOwner() instanceof Hero) {
                    actions.add(CommonActions.AC_TAKE_FROM_PET);
                    // Equip/Unequip handled by EquipableItem.actions() using generic AC_EQUIP/AC_UNEQUIP
                }
            }
        } else {
            actions.add(AC_PICK_UP);
        }

        if (isPotionFamily()) {
            // was Potion.actions: harmful kinds default to throw
            if (knownHarmful()) {
                setDefaultAction(AC_THROW);
            }
            actions.add(CommonActions.AC_DRINK);
            actions.add(AC_MOISTEN);
        } else if (isScrollFamily()) {
            // was Scroll.actions
            actions.add(CommonActions.AC_READ);
        } else if (isFoodFamily()) {
            // was Food.actions
            actions.add(CommonActions.AC_EAT);
        } else if (isCodexFamily()) {
            // was Codex.actions
            actions.add(CommonActions.AC_READ);
        }

        return actions;
    }

    public boolean doPickUp(@NotNull Char hero) {
        if (collect(hero.getBelongings().backpack)) {
            GameScene.pickUp(this);
            Sample.INSTANCE.play(Assets.SND_ITEM);
            hero.spend(TIME_TO_PICK_UP);

            if (hero.getHeroClass() == HeroClass.PRIEST) {
                setChargeKnown(true);
            }
            return true;
        } else {
            return false;
        }
    }

    @LuaInterface
    public void doDrop(@NotNull Char chr) {
        chr.spend(TIME_TO_DROP);
        dropAt(chr);
    }

    // Places this item at chr's position with the drop animation, without charging chr any time.
    // Use for environmental drops (grass, plants, generated loot) where the char isn't acting.
    public void dropAt(@NotNull Char chr) {
        int pos = chr.getPos();
        chr.level().animatedDrop(detachAll(chr.getBelongings().backpack), pos);
    }

    public void doThrow(@NotNull Char chr) {
        if (isPotionFamily() && potionKnown() && beneficialPotionThrowKinds.contains(kind)) {
            // was Potion.doThrow: confirm throwing away a known-beneficial potion
            GameScene.show(
                new WndOptions(StringsManager.getVar(R.string.Potion_Beneficial),
                        StringsManager.getVar(R.string.Potion_SureThrow),
                        StringsManager.getVar(R.string.Potion_Yes),
                        StringsManager.getVar(R.string.Potion_No)) {
                    @Override
                    public void onSelect(int index) {
                        if (index == 0) {
                            Item.this.doThrow(chr);
                        }
                    }
                }
            );
            return;
        }
        chr.selectCell(new Thrower(this));
    }

    @LuaInterface
    public void execute(@NotNull Char chr, @NotNull String action) {
        GLog.debug("%s: %s by %s", getEntityKind(), action, chr.getEntityKind());
        chr.getBelongings().setSelectedItem(this);
        _execute(chr, action);
        chr.getBelongings().setSelectedItem(ItemsList.DUMMY);
    }

    protected void _execute(@NotNull Char chr, @NotNull String action) {
        if (isPotionFamily()) {
            // was Potion._execute
            if (action.equals(CommonActions.AC_DRINK)) {
                if (knownHarmful()) {
                    GameScene.show(
                            new WndOptions(StringsManager.getVar(R.string.Potion_Harmfull),
                                    StringsManager.getVar(R.string.Potion_SureDrink),
                                    StringsManager.getVar(R.string.Potion_Yes),
                                    StringsManager.getVar(R.string.Potion_No)) {
                                @Override
                                public void onSelect(int index) {
                                    if (index == 0) {
                                        drink(chr);
                                    }
                                }
                            }
                    );
                } else {
                    drink(chr);
                }
            } else if (action.equals(AC_MOISTEN)) {
                moisten(chr);
            } else {
                rootExecuteDefault(chr, action);
            }
            return;
        }
        if (isScrollFamily()) {
            // was Scroll._execute + InventoryScroll flow
            if (action.equals(CommonActions.AC_READ)) {
                if (chr.hasBuff(BuffFactory.BLINDNESS)) {
                    GLog.w(StringsManager.getVar(R.string.Scroll_Blinded));
                } else if (!inventoryMode.isEmpty()) {
                    // the selection-driven scrolls (Identify/Upgrade/
                    // WeaponUpgrade): read effect = the inventory pick
                    detach(chr.getBelongings().backpack);
                    inventoryScrollRead(chr);
                    chr.readyAndIdle();
                } else {
                    detach(chr.getBelongings().backpack);
                    doRead(chr);
                    chr.readyAndIdle();
                }
            } else {
                rootExecuteDefault(chr, action);
            }
            return;
        }
        if (isFoodFamily()) {
            // was Food._execute: lua eat hook may own the whole flow
            if (action.equals(CommonActions.AC_EAT)) {
                if (kindScript != null && kindScript.hasMethod("eat")) {
                    kindScript.run("eat", chr);
                    rootExecuteTail(chr, action);
                    return; // lua owns the whole eat (PseudoPasty), no onExecute tail
                }
                chr.eat(this, foodEnergy, foodMessage);
            } else {
                rootExecuteDefault(chr, action);
            }
            rootExecuteTail(chr, action);
            return;
        }
        if (isCodexFamily()) {
            // was Codex._execute
            if (action.equals(CommonActions.AC_READ)) {
                if (chr.hasBuff(BuffFactory.BLINDNESS)) {
                    GLog.w(StringsManager.getVar(R.string.Codex_Blinded));
                } else {
                    codexDoRead(chr);
                }
            } else {
                rootExecuteDefault(chr, action);
            }
            return;
        }
        rootExecute(chr, action);
    }

    // the pre-fold switch body (shared default for family items too)
    private void rootExecute(@NotNull Char chr, @NotNull String action) {
        switch (action) {
            case AC_DROP:
                doDrop(chr);
                break;
            case AC_THROW:
                doThrow(chr);
                break;
            case AC_PICK_UP:
                CharUtils.tryPickUp(chr, this);
                break;
            case AC_ALCHEMY:
                ScriptedWindow.show("wndItemAlchemy", this, chr);
                break;
            case CommonActions.AC_GIVE_TO_PET:
                if (chr instanceof Hero) {
                    PetInventoryManager.openPetSelect((Hero) chr, this);
                }
                break;
            case CommonActions.AC_TAKE_FROM_PET:
                if (chr instanceof Mob) {
                    Mob pet = (Mob) chr;
                    if (pet.getOwner() instanceof Hero) {
                        PetInventoryManager.takeItemFromPet(
                            (Hero) pet.getOwner(), pet, this);
                    }
                }
                break;
        }
    }

    // family items falling through to the base actions (drop/throw/alchemy)
    private void rootExecuteDefault(@NotNull Char chr, @NotNull String action) {
        rootExecute(chr, action);
    }

    // was Food._execute's onExecute hook tail
    private void rootExecuteTail(@NotNull Char chr, @NotNull String action) {
        if (kindScript != null && kindScript.hasMethod("onExecute")) {
            kindScript.run("onExecute", chr, action);
        }
    }

    public void execute(@NotNull Char hero) {

        if (hero.getHeroClass().forbidden(getDefaultAction())) {
            setDefaultAction(AC_THROW);
        }

        String defaultAction = getDefaultAction();

        if (actions(hero).contains(defaultAction)) {
            CharAction action = new UseItem(this, defaultAction);
            action.act(hero);
        }
    }

    protected void onThrow(int cell, @NotNull Char thrower, Char target) {
        if (isPotionFamily()) {
            // was Potion.onThrow: drink on self, shatter elsewhere, magic
            // wells take the potion whole
            if (thrower.getPos() == cell) {
                apply(thrower);
            } else {
                Level level = thrower.level();
                if (level.pit[cell]) {
                    dropTo(cell, thrower);
                } else {
                    if (isMagicWell(level, cell)) {
                        // magic wells take the potion whole: it lands, then the
                        // water identifies / transmutes / tosses it out (beta.10 round)
                        level.drop(this, cell);
                    } else {
                        LevelObject lo = level.getTopLevelObject(cell);
                        if (lo != null && lo.affectItems()) {
                            lo.bump(this); //traps and the like still react, but the potion breaks
                        }
                        shatter(cell);
                    }
                }
            }
            return;
        }
        if (isFoodFamily() && kindScript != null && kindScript.hasMethod("molder")) {
            // was Food.onThrow: rotten kinds - the gas burst eats the thrown
            // item 3/4 of the time (the molder hook answers "gas spawned?")
            Level level = thrower.level();
            LevelObject lo = level.getTopLevelObject(cell);
            if ((lo != null && lo.affectItems()) || level.pit[cell]) {
                dropTo(cell, thrower);
            } else if (!kindScript.run("molder", cell).toboolean()) {
                dropTo(cell, thrower);
            }
            return;
        }
        dropTo(cell, thrower);
    }

    @LuaInterface
    public void dropTo(int cell) {
        dropTo(cell, getOwner());
    }

    public void dropTo(int cell, @NotNull Char thrower) {
        if (quickSlotIndex != -1) {
            QuickSlot.refresh(thrower);
        }

        thrower.level().animatedDrop(this, cell);
    }

    public boolean collect(@NotNull Bag container) {
        setOwner(container.getOwner());

        ArrayList<Item> items = container.items;

        if (items.contains(this)) {
            return true;
        }

        for (Item item : items) {
            if (item instanceof Bag && ((Bag) item).grab(this)) {
                return collect((Bag) item);
            }
        }

        if (stackable) {
            for (Item item : items) {
                if (item.getEntityKind().equals(getEntityKind()) && item.level() == level()) {
                    item.quantity(item.quantity() + quantity());
                    QuickSlot.refresh(getOwner());
                    return true;
                }
            }
        }

        // the hero's root backpack gets one extra slot (was: instanceof
        // actors/hero/Backpack, folded into the "Backpack" bag kind)
        if (items.size() < (container.getEntityKind().equals("Backpack") ? container.getSize() + 1 : container.getSize())) {
            items.add(this);
            items.sort(itemComparator);

            if (owner == Dungeon.hero() && owner.isAlive()) {
                Badges.validateItemLevelAcquired(this);
                QuickSlot.refresh(getOwner());
            }

            return true;
        }

        if (owner == Dungeon.hero() && owner.isAlive()) {
            GLog.n(StringsManager.getVar(R.string.Item_PackFull), this);
        }

        setOwner(CharsList.DUMMY);

        return false;
    }

    public boolean collect(@NotNull ItemOwner owner) {
        return owner.getBelongings().collect(this);
    }

    @Nullable
    public final Item detach(Bag container) {
        return detach(container, 1);
    }

    @Nullable
    public final Item detach(Bag container, int n) {
        if (quantity() <= 0) {
            return null;
        } else {
            if (quantity() <= n) {
                return detachAll(container);
            } else {
                quantity(quantity() - n);
                if (container.getOwner() instanceof Hero) {
                    QuickSlot.refresh(getOwner());
                }

                Item detached = ItemFactory.itemByName(getEntityKind());
                detached.quantity(n);
                detached.level(level());
                detached.onDetach();
                return detached;
            }
        }
    }

    public final Item detachAll(@NotNull Bag container) {

        if (container.contains(this)) {
            container.remove(this);
            onDetach();
        }

        QuickSlot.refresh(container.getOwner());
        return this;
    }

    protected void onDetach() {
        setOwner(CharsList.DUMMY);
        Actor.remove(this);
    }

    public Item upgrade() {

        setCursed(false);
        setCursedKnown(true);
        this.level(this.level() + 1);

        QuickSlot.refresh(getOwner());

        return this;
    }

    public Item upgrade(int n) {
        for (int i = 0; i < n; i++) {
            upgrade();
        }

        return this;
    }

    public Item degrade() {
        this.level(this.level() - 1);

        QuickSlot.refresh(owner);

        return this;
    }

    public Item degrade(int n) {
        for (int i = 0; i < n; i++) {
            degrade();
        }

        return this;
    }

    public int visiblyUpgraded() {
        return isLevelKnown() ? level() : 0;
    }

    public boolean isUpgradable() {
        if (isPotionFamily() || isScrollFamily() || isFoodFamily() || isKeyFamily()) {
            // was Potion/Scroll/Food/Key.isUpgradable
            return false;
        }
        return true;
    }

    public boolean isIdentified() {
        if (isPotionFamily()) {
            // was Potion.isIdentified
            return potionKnown();
        }
        if (isScrollFamily()) {
            // was Scroll.isIdentified (BlankScroll always identified)
            return kind.equals(SCROLL_BLANK) || scrollKnown();
        }
        if (isFoodFamily() || isKeyFamily()) {
            // was Food/Key.isIdentified
            return true;
        }
        return isLevelKnown() && isCursedKnown();
    }

    public boolean isEquipped(@NotNull Char chr) {
        return chr.getBelongings().isEquipped(this);
    }

    public void charDied(Char chr, NamedEntityKind cause) {
    }

    @LuaInterface
    public void removeItemFrom(@NotNull Char hero) {
        setCursed(false);
        if (isEquipped(hero)) {
            ((EquipableItem) this).doUnequip(hero, false);
        }
        hero.getBelongings().removeItem(this);
        onDetach();

        QuickSlot.refresh(hero);
    }

    @LuaInterface
    public Item identify() {
        if (isPotionFamily()) {
            // was Potion.identify
            setPotionKnown();
            return this;
        }
        if (isScrollFamily()) {
            // was Scroll.identify
            setScrollKnown();
            return superItemIdentify();
        }
        setLevelKnown(true);
        setCursedKnown(true);

        Library.identify(Library.ITEM, getEntityKind());

        return this;
    }

    private Item superItemIdentify() {
        setLevelKnown(true);
        setCursedKnown(true);
        Library.identify(Library.ITEM, getEntityKind());
        return this;
    }

    // UnknownItem contract (potion/scroll root families; HeroClass loadout
    // knownItems calls setKnown on these)
    public boolean isKnown() {
        if (isPotionFamily()) {
            return potionKnown();
        }
        if (isScrollFamily()) {
            return scrollKnown();
        }
        return true;
    }

    public void setKnown() {
        if (isPotionFamily()) {
            setPotionKnown();
        } else if (isScrollFamily()) {
            setScrollKnown();
        }
    }

    @NotNull
    @LuaInterface
    @Override
    public String toString() {

        if (isLevelKnown() && level() != 0) {
            String lvl = String.format("%+d", level());
            if (quantity() > 1) {
                return Utils.format(TXT_TO_STRING_LVL_X, name(), lvl, quantity());
            } else {
                return Utils.format(TXT_TO_STRING_LVL, name(), lvl);
            }
        } else {
            if (quantity() > 1) {
                return Utils.format(TXT_TO_STRING_X, name(), quantity());
            } else {
                return Utils.format(TXT_TO_STRING, name());
            }
        }
    }

    /** The item name in a grammatical role, see {@link Nlg.Formed}. */
    @Override
    public String nameForm(String role) {
        String plain = name();
        if (role == null || role.isEmpty() || "nom".equals(role)) {
            return plain;
        }
        // the stored forms are inflections of <Kind>_Name: a name that shows
        // something else (an unknown or generated name) is inflected as it is
        boolean plainName = plain.equals(StringsManager.getVar(getEntityKind() + "_Name"));
        return plainName ? Nlg.entityForm(getEntityKind(), plain, role, features())
                : Nlg.inflect(plain, role);
    }

    /** The grammatical features words agree with (see Nlg.Formed): the
     * {@code <Kind>_Gender} string of the kind, singular, a common noun. */
    @Override
    public Nlg.Features features() {
        return new Nlg.Features(
                Utils.genderFromString(StringsManager.getVar(getEntityKind() + "_Gender")), false, false);
    }

    public String name() {
        if (isPotionFamily()) {
            // was Potion.name
            return potionKnown() ? name : Utils.format(R.string.Potion_Name, potionColor);
        }
        if (isScrollFamily() && !kind.equals(SCROLL_BLANK)) {
            // was Scroll.name (BlankScroll keeps its authored name)
            return scrollKnown() ? name : Utils.format(R.string.Scroll_Name, scrollRune);
        }
        return name;
    }

    public final String trueName() {
        return name;
    }

    public Glowing glowing() {
        return null;
    }

    @LuaInterface
    public String info() {
        if (isPotionFamily()) {
            // was Potion.info
            return potionKnown() ? desc() : Utils.format(R.string.Potion_Info, potionColor);
        }
        if (isScrollFamily() && !kind.equals(SCROLL_BLANK)) {
            // was Scroll.info
            return scrollKnown() ? desc() : Utils.format(R.string.Scroll_Info, scrollRune);
        }
        return desc();
    }

    public String desc() {
        return info;
    }

    @LuaInterface
    public int quantity() {
        return Scrambler.descramble(quantity);
    }

    public Item quantity(int value) {

        if (value < 0) {
            EventCollector.logException("negative quantity for:" + getEntityKind());
        }

        quantity = Scrambler.scramble(value);
        return this;
    }

    public int price() {
        if (isPotionFamily()) {
            // was Potion.price
            return (int) ((potionKnown() ? potionBasePrice() : 20) * quantity() * qualityFactor());
        }
        if (isScrollFamily()) {
            // was Scroll.price; BlankScroll 10/qty, ScrollOfIdentify 30 known
            if (kind.equals(SCROLL_BLANK)) {
                return 10 * quantity();
            }
            if (kind.equals(SCROLL_IDENTIFY)) {
                return scrollKnown() ? 30 * quantity() : (int) (15 * quantity());
            }
            return (int) ((scrollKnown() ? scrollKindPrice : 15) * quantity());
        }
        if (isFoodFamily()) {
            // was Food.price
            if (foodKindPrice < 0) {
                return 0;
            }
            return (int) foodKindPrice * quantity();
        }
        if (isCodexFamily()) {
            // was Codex.price
            return 5 * quantity();
        }
        return 0;
    }

    protected int adjustPrice(int price) {
        if (isCursed() && isCursedKnown()) {
            price /= 2;
        }
        if (isLevelKnown()) {
            if (level() > 0) {
                price *= (level() + 1);
            } else if (level() < 0) {
                price /= (1 - level());
            }
        }

        int charmedLevel = getOwner().buffLevel(BuffFactory.CHARM);

        if (charmedLevel > 0) {
            price /= (1 + charmedLevel);
        }

        if (price < 1) {
            price = 1;
        }

        return price;
    }

    public Item random() {
        return this;
    }

    public String status() {
        if (isKeyFamily()) {
            // was Key.status: the depth marker
            return keyDepth() + "*";
        }
        return quantity() != 1 ? Integer.toString(quantity()) : Utils.EMPTY_STRING;
    }

    // ItemSlot status line: null = no text; artifacts and script kinds
    // (CustomItem getText/getColor hooks) supply charge counters
    public String getText() {
        return null;
    }

    public int getColor() {
        return 0;
    }

    private static final String QUANTITY = "quantity";
    private static final String LEVEL = "level";

    @Override
    protected void act() {
        deactivateActor();
    }

    @Override
    public void storeInBundle(Bundle bundle) {
        super.storeInBundle(bundle);
        bundle.put(QUANTITY, quantity());
        bundle.put(LEVEL, level());
    }

    @Override
    public void restoreFromBundle(Bundle bundle) {
        super.restoreFromBundle(bundle);
        getId();

        quantity(bundle.getInt(QUANTITY));

        int level = bundle.getInt(LEVEL);
        if (level > 0) {
            upgrade(level);
        } else if (level < 0) {
            degrade(-level);
        }

        setOwner(getOwner());
        //We still need this because upgrade erase cursed flag
        setCursed(bundle.optBoolean("cursed", false));

        if (quickSlotIndex >= 0) {
            QuickSlot.selectItem(this, quickSlotIndex);
        }
    }

    public boolean dontPack() {
        return super.dontPack();
    }

    @LuaInterface
    public void cast(final @NotNull Char user, int dst) {

        if (quantity() <= 0) {
            return;
        }

        int pos = user.getPos();

        int cell = Ballistica.cast(pos, dst, false, true);

        Level level = user.level();
        if (level.distance(cell, dst) == 1) {
            val lo = level.getTopLevelObject(dst);
            // snap to the object cell only when the path wasn't actually blocked:
            // a blocked stop lands on a char or on a losBlocking cell (wall, closed door).
            // the thrower's own cell counts as free here: standing next to a pot/well
            // and throwing into it, ballistica stops on the thrower (the object cell
            // is not passable) - without this the item bounces back and (for seeds)
            // plants at the thrower's feet instead of landing in the pot
            Char cellChar = Actor.findChar(cell);
            if (lo != null && lo.affectItems()
                    && (cellChar == null || cellChar == user) && !level.losBlocking[cell]) {
                cell = dst;
            }
        }

        user.getSprite().zap(cell);

        Char enemy = Actor.findChar(cell);
        QuickSlot.target(this, enemy);

        float delay = TIME_TO_THROW;
        if (EquipableItem.isMissileFamily(this)) {

            // FIXME
            delay *= ((EquipableItem) this).attackDelayFactor(user);
            if (enemy != null && enemy.hasBuff(BuffFactory.SNIPER_MARK)) {
                delay *= 0.5f;
            }
        }
        final float finalDelay = delay;

        final Item item = detach(user.getBelongings().backpack);

        var sprite = ((MissileSprite) user.
                getSprite().
                getParent().
                recycle(MissileSprite.class));

        int finalCell = cell;
        if (Dungeon.realtime()) {
            // legacy realtime pacing: spend + effects land on missile arrival
            sprite.reset(pos, cell, this, () -> {
                user.spend(finalDelay);
                item.onThrow(finalCell, user, enemy);
            });
        } else {
            // MP lockstep (bd 5mmz S2d): the throw settles HERE, in queue
            // order - the spend and every onThrow roll must not wait on the
            // missile sprite's wall-clock arrival. The missile is cosmetics.
            user.spend(finalDelay);
            item.onThrow(finalCell, user, enemy);
            sprite.reset(pos, cell, this, null);
        }
    }

    @NotNull
    @LuaInterface
    @Getter
    private Char owner = CharsList.DUMMY;


    @Getter
    protected Heap heap = null;

    public void setHeap(Heap heap) {
        this.heap = heap;
        if (heap != null) {
            Actor.add(this);
        }
    }

    protected String getClassParam(String paramName, String defaultValue, boolean warnIfAbsent) {
        return Utils.getClassParam(getEntityKind(), paramName, defaultValue, warnIfAbsent);
    }

    @SneakyThrows
    protected Item morphTo(@NotNull Class<? extends Item> itemClass) {
        Item result = itemClass.newInstance();
        result.quantity(quantity());
        return result;
    }

    public Item burn(int cell) {
        if (isScrollFamily()) {
            // was Scroll.burn: scrolls burn away without leaving an ash pile
            return null;
        }
        if (isFoodFamily()) {
            // was Food.burn: the burn hook morphs to the authored burnt kind
            return foodMorphVia("burn", cell);
        }
        return this;
    }

    public Item freeze(int cell) {
        if (isPotionFamily()) {
            // was Potion.freeze: frost shatters it
            shatter(cell);
            return null;
        }
        if (isFoodFamily()) {
            return foodMorphVia("freeze", cell);
        }
        return this;
    }

    public Item poison(int pos) {
        if (isFoodFamily()) {
            return foodMorphVia("poison", pos);
        }
        return this;
    }

    // was Food.morphVia: the burn/freeze/poison hooks answer a kind string to
    // morph into, nil keeps the identity default
    private Item foodMorphVia(@NotNull String hook, int cell) {
        if (kindScript != null && kindScript.hasMethod(hook)) {
            LuaValue ret = kindScript.run(hook, cell);
            if (ret.isstring()) {
                Item result = ItemFactory.itemByName(ret.tojstring());
                result.quantity(quantity());
                return result;
            }
        }
        return this; // all three java defaults are identity
    }

    public int level() {
        return Scrambler.descramble(level);
    }

    public void level(int level) {
        this.level = Scrambler.scramble(level);
    }

    public Item pick(Char ch, int pos) {
        if (isFoodFamily() && kindScript != null && kindScript.hasMethod("pick")) {
            // was Food.pick: the mimic-trap hook may swap the picked item
            LuaValue ret = kindScript.run("pick", ch, pos);
            if (!ret.isnil()) {
                return (Item) ret.checkuserdata(Item.class);
            }
        }
        return this;
    }

    public String overlayFile() {
        return overlayFile;
    }

    // wndBag.lua's gold-slot check reads it on every bag render
    @LuaInterface
    public String imageFile() {
        String customImageFile = ItemSpritesDescription.getImageFile(this);

        if (customImageFile != null) {
            return customImageFile;
        }

        if (imageFile != null) {
            return imageFile;
        }
        return Assets.ITEMS;
    }

    public int image() {
        Integer customImageIndex = ItemSpritesDescription.getImageIndex(this);

        if (customImageIndex != null) {
            return customImageIndex;
        }

        return image;
    }

    public boolean isFliesStraight() {
        return ItemSpritesDescription.isFliesStraight(this);
    }

    public boolean isFliesFastRotating() {
        return ItemSpritesDescription.isFliesFastRotating(this);
    }

    @Deprecated
    public Char getUser() {
        return getOwner();
    }

    public void fromJson(JSONObject itemDesc) throws JSONException {

        Bundle descBundle = new Bundle();
        BundleHelper.Pack(this, descBundle);
        descBundle.mergeWith(itemDesc);
        BundleHelper.UnPack(this, descBundle);

        quantity(Math.max(itemDesc.optInt("quantity", 1), 1));

        int level = itemDesc.optInt("level", 0);

        if (level > 0) {
            upgrade(level);
        }

        if (level < 0) {
            degrade(-level);
        }

        setCursed(itemDesc.optBoolean("cursed", false));

        if (itemDesc.optBoolean("identified", false)) {
            identify();
        }

        if (isKeyFamily()) {
            // was Key.fromJson: the "levelId" key kept verbatim
            keyLevelId = itemDesc.optString("levelId", keyLevelId);
        }
        if (isCodexFamily()) {
            // was Codex.fromJson: the story text reference
            codexText = StringsManager.maybeId(itemDesc.optString("text"));
        }
    }

    @Override
    public boolean affectLevelObjects() {
        return true;
    }

    @Nullable
    public Emitter.Factory emitter() {
        return null;
    }

    public float emitterInterval() {
        return 0;
    }

    @LuaInterface
    public Item quickSlotContent() {
        if (!stackable) {
            return this;
        }

        if (quantity() > 0) {
            return this;
        }

        return ItemFactory.virtual(this);
    }

    public boolean usableByHero() {
        return quantity() >= 1 && (Dungeon.hero().getItem(getEntityKind()).valid() || isEquipped(Dungeon.hero()));
    }

    public boolean announcePickUp() {
        return true;
    }

    @NotNull
    @LuaInterface
    public String getDefaultAction() {
        return defaultAction;
    }

    @LuaInterface
    public void setDefaultAction(@NotNull String newDefaultAction) {
        if (getOwner().getHeroClass().forbidden(newDefaultAction)) {
            newDefaultAction = AC_THROW;
        }

        this.defaultAction = newDefaultAction;
    }

    @LuaInterface
    @Override
    public String getEntityKind() {
        if (kind != null) {
            return kind;
        }
        // Item's field initializers call getClassParam before the kind ctor
        // assigns the kind - answer a stable tag instead of itemNameByClass
        // noise per root-family construction (bare base instances only exist
        // as PseudoItem/DummyItem, which override this)
        return family != null ? family : "Item";
    }

    @Nullable
    public String itemFamily() {
        return family;
    }

    @Override
    public String getEntitySystem() {
        return "item";
    }

    public int overlayIndex() {
        if (isPotionFamily() && isIdentified()) {
            // was Potion.overlayIndex: the known-potion label overlay
            return potionLabelIndex;
        }
        return overlayIndex;
    }

    public int getId() {
        if (id == EntityIdSource.INVALID_ID) {
            id = EntityIdSource.getNextId();
            ItemsList.add(this, id);
        }
        return id;
    }

    public String bag() {
        if (isPotionFamily()) {
            // was Potion.bag
            return "PotionBelt";
        }
        if (isScrollFamily()) {
            // was Scroll.bag
            return "ScrollHolder";
        }
        if (isKeyFamily()) {
            // was Key.bag
            return "Keyring";
        }
        return Utils.EMPTY_STRING;
    }

    public float heapScale() {
        return 1.f;
    }

    public void charAct() {
    }

    // false for the nameless placeholder handles (ItemsList.DUMMY)
    @LuaInterface
    public boolean valid() {
        return quantity() > 0;
    }

    //former IChaosItem
    public void ownerTakesDamage(int damage) {
    }

    public void ownerDoesDamage(int damage) {
    }

    public void setOwner(Char owner) {
        Actor.add(this);
        this.owner = owner;
        if (owner.valid()) {
            setHeap(null);
        }
    }

    public boolean selectedForAction() {
        return getOwner().getBelongings().getSelectedItem() == this;
    }

    @LuaInterface
    @Deprecated
    public String getClassName() { //for old mods compatibility
        return getEntityKind();
    }


    public boolean getBoolean(String key) {
        return false;
    }

    public void removeItem() {
        if(heap!= null) {
            heap.pickUp(this);
        } else  {
            if(isEquipped(owner)) {
                owner.unequip((EquipableItem) this);
            }

            owner.getBelongings().removeItem(this);
        }
        Actor.remove(this);
    }

    public void consumedOneBy(Char chr) {
        if(heap!=null) {
            // caveman: consume THIS item - the old code popped the heap's first
            // entry, eating someone else's loot out of a mixed stack
            if (quantity() > 1) {
                quantity(quantity() - 1);
                heap.updateHeap();
            } else {
                heap.pickUp(this);
            }
        } else {
            detach(chr.getBelongings().backpack);
        }
    }

    @LuaInterface
    public void setChargeKnown(boolean chargeKnown) {} //RA compatibility

    public void pickedUp(Char hero) {
    }

    @Override
    public int getPos() {
        if(heap!= null) {
            return heap.pos;
        }
        return owner.getPos();
    }

}
