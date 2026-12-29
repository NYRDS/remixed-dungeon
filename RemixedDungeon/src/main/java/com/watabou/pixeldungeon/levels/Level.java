
package com.watabou.pixeldungeon.levels;

import android.annotation.SuppressLint;
import com.nyrds.LuaInterface;
import com.nyrds.Packable;
import com.nyrds.lua.LuaEngine;
import com.nyrds.lua.LuaUtils;
import com.nyrds.pixeldungeon.ai.MobAi;
import com.nyrds.pixeldungeon.items.DummyItem;
import com.nyrds.pixeldungeon.items.Treasury;
import com.nyrds.pixeldungeon.items.common.ItemFactory;
import com.nyrds.pixeldungeon.levels.LevelTools;
import com.nyrds.pixeldungeon.levels.cellCondition;
import com.nyrds.pixeldungeon.levels.objects.LevelObject;
import com.nyrds.pixeldungeon.levels.objects.LevelObjectsFactory;
import com.nyrds.pixeldungeon.levels.objects.Presser;
import com.nyrds.pixeldungeon.levels.objects.Trap;
import com.nyrds.pixeldungeon.mechanics.HasPositionOnLevel;
import com.nyrds.pixeldungeon.mechanics.actors.ScriptedActor;
import com.nyrds.pixeldungeon.mechanics.buffs.BuffFactory;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.utils.CharsList;
import com.nyrds.pixeldungeon.utils.DungeonGenerator;
import com.nyrds.pixeldungeon.utils.ItemsList;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.audio.Sample;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.platform.util.TrackedRuntimeException;
import com.nyrds.util.ModError;
import com.nyrds.util.ModdingBase;
import com.nyrds.util.ModdingMode;
import com.nyrds.util.Util;
import com.watabou.noosa.Scene;
import com.watabou.pixeldungeon.Assets;
import com.watabou.pixeldungeon.Bones;
import com.watabou.pixeldungeon.Challenges;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.RespawnerActor;
import com.watabou.pixeldungeon.actors.blobs.Blob;
import com.watabou.pixeldungeon.actors.blobs.BlobFactory;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.actors.hero.HeroClass;
import com.watabou.pixeldungeon.actors.mobs.Bestiary;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.effects.Pushing;
import com.watabou.pixeldungeon.effects.particles.FlowParticle;
import com.watabou.pixeldungeon.effects.particles.WindParticle;
import com.watabou.pixeldungeon.items.Heap;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.levels.features.Chasm;
import com.watabou.pixeldungeon.levels.features.Door;
import com.watabou.pixeldungeon.levels.features.HighGrass;
import com.watabou.pixeldungeon.levels.traps.TrapHelper;
import com.watabou.pixeldungeon.mechanics.ShadowCaster;
import com.watabou.pixeldungeon.plants.Plant;
import com.watabou.pixeldungeon.plants.Seed;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.scenes.InterlevelScene;
import com.watabou.pixeldungeon.utils.BArray;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.utils.Bundlable;
import com.watabou.utils.Bundle;
import com.watabou.utils.Random;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.Getter;
import lombok.Setter;
import lombok.val;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.TestOnly;
import org.luaj.vm2.LuaTable;


public abstract class Level implements Bundlable {

	private static final String SCRIPTS = "scripts";
	public static final int INVALID_CELL = -1;

	public int _objectsKind = 0;


	public final ArrayList<Integer> candidates = new ArrayList<>();

	public int getExit(Integer index) {
		if (hasExit(index)) {
			return exitMap.get(index);
		}

		if (hasExit(0)) {
			EventCollector.logException("wrong exit index");
			return exitMap.get(0);
		}

		throw new TrackedRuntimeException("no exit with index: " + index.toString());

	}

	public boolean hasExit(Integer index) {
		return exitMap.containsKey(index);
	}


	public void setCompassTarget(int cell) {
		compassTarget = cell;
	}

	public void setCompassTarget(int x, int y) {
		setCompassTarget(cell(x,y));
	}

	// Get compass target for this level
	public int getCompassTarget() {
		if (hasCompassTarget()) {
			return compassTarget;
		}

		throw new TrackedRuntimeException("no compass target, current value of compassTarget: " + compassTarget);
	}

	// Check whether the level has a compass target
	public boolean hasCompassTarget() {
		return cellValid(compassTarget);
	}

	public void setExit(int exit, Integer index) {
		exitMap.put(index, exit);
	}

	public boolean isExit(int pos) {
		return exitMap.containsValue(pos);
	}

	public Map<Integer, Integer> getExitMap() {
		return exitMap;
	}

	public int exitIndex(int pos) {
		for (var entry : exitMap.entrySet()) {
			if (entry.getValue() == pos) {
				return entry.getKey();
			}
		}
		throw new ModError("no exit at"+ levelId + "["+ pos +"]");
	}

	@Deprecated
	@Nullable
	public LevelObject getLevelObject(int pos) {
		EventCollector.logException(new Exception("deprecated method used"));
		return getLevelObject(pos, 0);
	}

	@Nullable
	public LevelObject getLevelObject(int pos, int layer) {
		var objectsLayer = objects.get(layer);
		if (objectsLayer == null) {
			return null;
		}
		return objectsLayer.get(pos);
	}

	@LuaInterface
	public LuaTable getLevelObjects() {
		return LuaUtils.arrayToTable(getAllLevelObjects().toArray());
	}

	@LuaInterface
	public LuaTable getMobs() {
		return LuaUtils.arrayToTable(getCopyOfMobsArray());
	}

	public List<LevelObject> getAllLevelObjects() {
		ArrayList<LevelObject> ret = new ArrayList<>();

		for (val objectLayer: objects.values()) {
			ret.addAll(objectLayer.values());
		}

		return ret;
	}

	@Nullable
	@LuaInterface
	public LevelObject getTopLevelObject(int pos) {
		if(top_objects.containsKey(pos)) {
			return top_objects.get(pos);
		}

		LevelObject top = null;

		for (val objectLayer: objects.values()) {
			LevelObject candidate = objectLayer.get(pos);
			if (top == null) {
				top = candidate;
			} else {
				if (candidate != null && candidate.getLayer() > top.getLayer()) {
					top = candidate;
				}
			}
		}

		top_objects.put(pos, top);

		return top;
	}


	@LuaInterface
	public void putLevelObject(String kind, int cell) {
		putLevelObject(LevelObjectsFactory.createCustomObject(this, kind, cell));
	}

	public void putLevelObject(LevelObject lo) {
		var objectsLayer = objects.get(lo.getLayer());
		if (objectsLayer == null) {
			objectsLayer = new HashMap<>();
			objects.put(lo.getLayer(), objectsLayer);
		}

		final int pos = lo.getPos();
		objectsLayer.put(pos, lo);
		top_objects.remove(pos);

		if(lo.clearCells()) {
			clearCellForObject(pos);
		}

		markObjectFlags(lo, pos);
	}

	public void markObjectFlags(LevelObject lo, int pos) {
		if(lo.nonPassable(CharsList.DUMMY)) {
			passable[pos] = false;
		}

		if(lo.losBlocker()) {
			setLosBlocking(pos, true);
		}
		if(lo.flammable()) {
			flammable[pos] = true;
		}
		if(lo.avoid()){
			avoid[pos] = true;
		}	else {
			avoid[pos] = false;
		}
	}

	public void clearCellForObject(int pos) {
		if(!TerrainFlags.is(map[pos],TerrainFlags.PASSABLE) ||
				TerrainFlags.is(map[pos],TerrainFlags.DEPRECATED) ) {
			map[pos] = Terrain.EMPTY;
		}
	}

	public boolean isCellNonOccupied(int cell) {
		LevelObject lo = getTopLevelObject(cell);
		return Actor.findChar(cell) == null && (lo == null || lo.getLayer() < 0);
	}

	public void onHeroLeavesLevel() {

	}

	public void onHeroDescend(int cell) {
	}

	@NotNull
	public String music() {

		if(ModdingMode.isSoundExists(levelId)) {
			return levelId;
		}

		String music = DungeonGenerator.getLevelProperty(levelId, "music", ModdingBase.NO_FILE);
		if(ModdingMode.isSoundExists(music)) {
			return music;
		}

		music = DungeonGenerator.getLevelProperty(levelId, "fallbackMusic", ModdingBase.NO_FILE);
		if(ModdingMode.isSoundExists(music)) {
			return music;
		}

		return Assets.TUNE;
	}

    public void discover() {
		int length = getLength();

		for (int i = 0; i < length; i++) {
			int terr = map[i];
			mapped[i] = true;
			if (discoverable[i]) {
				visited[i] = true;
				if ((TerrainFlags.flags[terr] & TerrainFlags.SECRET) != 0) {
					set(i, Terrain.discover(terr));
				}
			}
		}
		GameScene.updateMap();
	}

	public boolean noFogOfWar() {
		return DungeonGenerator.getLevelProperty(levelId, "noFogOfWar", false);
	}

	// MP step 3 (bd 5mmz): levels that force the whole floor into view for
	// everyone (CityBossLevel chess arena). Queryable separately from the sim
	// union so Dungeon.observeImpl can apply the reveal on every vision branch
	// - the hostile viewer-set union must not lose it.
	public boolean fovRevealAll() {
		return false;
	}

	public String tileNameByCell(int cell) {
		int tile = getTileType(cell);
		return tileName(tile);
	}

	// raw map tile (no water/pit layer merge - level-gen hooks like
	// onDecorate need the plain value)
	@LuaInterface
	public int getTile(int cell) {
		if (!cellValid(cell)) {
			return INVALID_CELL;
		}
		return map[cell];
	}

	@LuaInterface
	public int getTileType(int cell) {
		int tile = map[cell];
		if (water[cell]) {
			tile = Terrain.WATER;
		} else if (Dungeon.level.pit[cell]) {
			tile = Terrain.CHASM;
		}
		return tile;
	}

	public String tileDescByCell(int cell) {
		int tile = getTileType(cell);
		return tileDesc(tile);
	}

	public void reveal() {
		for (int j = 1; j < height; ++j) {
			for (int i = 1; i < width; ++i) {
				int cell = cell(i, j);
				visited[cell] = mapped[cell] = true;
			}
		}
		GameScene.updateMap();
	}

	@LuaInterface
	public int getViewDistance() {

		if (!isSafe()) {
			viewDistance = Dungeon.isChallenged(Challenges.DARKNESS) ? 1 : viewDistance;
		} else {
			viewDistance = ShadowCaster.MAX_DISTANCE;
		}

		viewDistance = DungeonGenerator.getLevelProperty(levelId, "viewDistance", viewDistance);
		viewDistance = Math.min(viewDistance, ShadowCaster.MAX_DISTANCE);
		viewDistance = Math.max(viewDistance, 1);
		return viewDistance;
	}

	public int getMaxViewDistance() {
		return MAX_VIEW_DISTANCE;
	}

	public int[] getTileLayer(LayerId id) {
		if(customLayers.containsKey(id)) {
			return customLayers.get(id);
		}

		int [] ret = new int[getLength()];
		Arrays.fill(ret,INVALID_CELL);
		return ret;
	}

	public static Collection<Mob> mobsFollowLevelChange(InterlevelScene.Mode changeMode) {

		final Level level = Dungeon.level;

		if(level ==null) { //first level
			return CharsList.emptyMobList;
		}

		ArrayList<Mob> mobsToNextLevel = new ArrayList<>();

		Iterator<Mob> it = level.mobs.iterator();
		while(it.hasNext()) {
			Mob mob = it.next();
			boolean follows = mob.followOnLevelChanged(changeMode);
			GLog.debug("followCheck: %s id=%d ownerId=%d owner=%s -> %s", mob.getEntityKind(), mob.getId(), mob.getOwnerId(), mob.getOwner().getEntityKind(), follows);
			if(follows) {
				mobsToNextLevel.add(mob);
				mob.levelId = level.levelId; // the pet's pos still belongs to the level it leaves
				it.remove();
			}
		}

		// caveman: minion-dupe reported in the spider nest (#3) - log every
		// follower transfer so a repro carries data
		for (Mob mob : mobsToNextLevel) {
			GLog.toFile("follower transfer: %s id=%d from %s mode=%s",
					mob.getEntityKind(), mob.getId(), level.levelId, changeMode);
		}

		Dungeon.saveCurrentLevel(); //save level

		// pets are persisted in the game bundle (Dungeon.saveGame collects them
		// from level.mobs), so the roster is already safe on disk here
		return mobsToNextLevel;
	}

	@LuaInterface
	public enum Feeling {
		NONE, CHASM, WATER, GRASS, UNDEFINED
	}

	// hero-owned pets found in a level save being loaded (old save format);
	// Dungeon collects them from here after loading the level
	public static final List<Mob> recoveredFollowers = new ArrayList<>();

	// explicit annotated getter: lua needs the level width for cell math
	// (replaces the lombok-generated one)
	@LuaInterface
    public int getWidth() {
		return width;
	}

    protected int width  = 32;
	@Getter
    protected int height = 32;

	public static int[] NEIGHBOURS4;
	public static int[] NEIGHBOURS5;
	public static int[] NEIGHBOURS8;
	public static int[] NEIGHBOURS9;
	public static int[] NEIGHBOURS16;

	protected static final int MAX_VIEW_DISTANCE = 8;
	public static final    int MIN_VIEW_DISTANCE = 3;

	public int[]map;


	public enum LayerId {
		Base,Deco,Deco2, Roof_Base, Roof_Deco
	}

	protected Map<LayerId, int[]> customLayers;

	public boolean[] visited;
	public boolean[] mapped;

	protected int viewDistance = ShadowCaster.MAX_DISTANCE;

	//Active Char fov
	public boolean[] fieldOfView;

	public boolean[] passable;
	public boolean[] losBlocking;
	public boolean[] flammable;
	public boolean[] secret;
	public boolean[] solid;
	public boolean[] avoid;
	public boolean[] water;
	public boolean[] pit;

	public boolean[] nearWalls;
	public boolean[] allCells;

	public boolean[] discoverable;

	@Setter
    @Getter
    protected Feeling feeling = Feeling.UNDEFINED;

	@Packable(defaultValue = "-1")
	@Getter
	public int entrance = INVALID_CELL;

	@Packable(defaultValue = "-1")
	public int compassTarget = INVALID_CELL;	// Where compass should point

	@SuppressLint("UseSparseArrays")
	protected final HashMap<Integer, Integer> exitMap = new HashMap<>();

	public String levelId;

	private Set<ScriptedActor>                    scripts = new HashSet<>();
	public  Set<Mob>                              mobs    = new LinkedHashSet<>(); // insertion-ordered: deterministic iteration for lockstep
	public  Map<String, Blob>                     blobs   = new HashMap<>();
	private Map<Integer, Heap>                    heaps   = new HashMap<>();
	public final Map<Integer,Map<Integer,LevelObject>> objects = new HashMap<>();

	public final Map<Integer, LevelObject> top_objects = new HashMap<>();

	protected final ArrayList<Item> itemsToSpawn = new ArrayList<>();

	public int color1 = 0x004400;
	public int color2 = 0x88CC44;

	protected static boolean pitRoomNeeded    = false;
	protected static boolean weakFloorCreated = false;

	private static final String MAP               = "map";

	private static final String VISITED        = "visited";
	private static final String MAPPED         = "mapped";
	private static final String EXIT           = "exit";
	private static final String HEAPS          = "heaps";

	private static final String MOBS           = "mobs";
	private static final String BLOBS          = "blobs";
	private static final String WIDTH          = "width";
	private static final String HEIGHT         = "height";
	private static final String SECONDARY_EXIT = "secondaryExit";
	private static final String OBJECTS        = "objects";

	public String levelKind() {
		return this.getClass().getSimpleName();
	}

	@LuaInterface
	public Heap getHeap(int pos) {
		Heap heap = heaps.get(pos);
		if (heap != null) {
			if (heap.isEmpty()) {
				EventCollector.logException("level " + Utils.format("Empty heap at pos %d", pos));
				return null;
			}
			return heap;
		}
		return null;
	}

	public void removeHeap(int pos) {
		heaps.remove(pos);
	}

	@LuaInterface
	public List<Heap> allHeaps() {
		return new ArrayList<>(heaps.values());
	}

	public int cell(int i, int j) {
		int cell = j * getWidth() + i;
		if (cellValid(cell)) {
			return cell;
		}
		return INVALID_CELL;
	}

	public void create() {
		create(32, 32);
	}

	protected void initSizeDependentStuff() {
		GLog.debug("Level: initSizeDependentStuff: "+levelId);
		Dungeon.initSizeDependentStuff(getWidth(), getHeight());
		NEIGHBOURS4 = new int[]{-getWidth(), +1, +getWidth(), -1};
		NEIGHBOURS5 = new int[]{0, -getWidth(), +1, +getWidth(), -1};
		NEIGHBOURS8 = new int[]{+1, -1, +getWidth(), -getWidth(),
				+1 + getWidth(), +1 - getWidth(), -1 + getWidth(),
				-1 - getWidth()};
		NEIGHBOURS9 = new int[]{0, +1, -1, +getWidth(), -getWidth(),
				+1 + getWidth(), +1 - getWidth(), -1 + getWidth(),
				-1 - getWidth()};
		NEIGHBOURS16 = new int[]{+1, +2, -1, -2,
				+getWidth(), -getWidth(), -getWidth()*2, +getWidth()*2,
				+1 + getWidth(), +1 -getWidth(), +2 +getWidth(), +2 -getWidth(),
				+1 + getWidth()*2, +1 -getWidth()*2, +2 +getWidth()*2, +2 -getWidth()*2,
				-1 + getWidth(), -1 -getWidth(), -2 +getWidth(), -2 -getWidth(),
				-1 + getWidth()*2, -1 -getWidth()*2, -2 +getWidth()*2, -2 -getWidth()*2};


		map = new int[getLength()];

		initTilesVariations();

		visited = new boolean[getLength()];
		mapped = new boolean[getLength()];

		fieldOfView = new boolean[getLength()];

		passable = new boolean[getLength()];
		losBlocking = new boolean[getLength()];
		flammable = new boolean[getLength()];
		secret = new boolean[getLength()];
		solid = new boolean[getLength()];
		avoid = new boolean[getLength()];
		water = new boolean[getLength()];
		pit = new boolean[getLength()];

		nearWalls = new boolean[getLength()];
		allCells = new boolean[getLength()];

		discoverable = new boolean[getLength()];

		Blob.setWidth(getWidth());
		Blob.setHeight(getHeight());

		LuaEngine.require(LuaEngine.SCRIPTS_LIB_STORAGE).get("resetLevelData").call();
	}

	// how many build() passes the last create() needed before one succeeded
	// (1 = first try); read by the headless level benchmark
	public int buildAttempts;

	public void create(int w, int h) {

		width = w;
		height = h;
		buildAttempts = 0;

		if(width < 9 || height < 9) {
			throw new ModError(String.format("%s: %dx%d - too small for regular level",levelId, width, height));
		}

		initSizeDependentStuff();

		if (!isBossLevel()) {
			addItemToSpawn(Treasury.getLevelTreasury().random(Treasury.Category.FOOD));
			if (Dungeon.posNeeded()) {
				addItemToSpawn(ItemFactory.itemByName(Item.POTION_STRENGTH));
				Dungeon.potionOfStrength++;
			}
			if (Dungeon.soeNeeded()) {
				addItemToSpawn(ItemFactory.itemByName(Item.SCROLL_UPGRADE));
				Dungeon.scrollsOfUpgrade++;
			}
			if (Dungeon.asNeeded()) {
				addItemToSpawn(ItemFactory.itemByName("Stylus"));
				Dungeon.arcaneStyli++;
			}

			if (Random.Int(5) == 0) {
				addItemToSpawn(Treasury.getLevelTreasury().random(Treasury.Category.RANGED));
			}

			if (Random.Int(15) == 0 && Dungeon.depth > 5) {
				addItemToSpawn(ItemFactory.itemByName(Item.FOOD_PSEUDO_PASTY));
			}

			if (Random.Int(2) == 0) {
				addItemToSpawn(Treasury.getLevelTreasury().random(Treasury.Category.BULLETS));
			}

			feeling = DungeonGenerator.getLevelFeeling(levelId);
			if (! isBossLevel() && feeling == Feeling.UNDEFINED) {
				if (Dungeon.depth > 2) {
					switch (Random.Int(10)) {
						case 0:
							feeling = Feeling.CHASM;
							break;
						case 1:
							feeling = Feeling.WATER;
							break;
						case 2:
							feeling = Feeling.GRASS;
							break;
						default:
							feeling = Feeling.NONE;
					}
				}
			}
		}

		boolean pitNeeded = Dungeon.depth > 1 && weakFloorCreated;

		if (noBuild()) return;

		do {
			Arrays.fill(map, feeling == Feeling.CHASM ? Terrain.CHASM
					: Terrain.WALL);

			pitRoomNeeded = pitNeeded;
			weakFloorCreated = false;
			buildAttempts++;

		} while (!build());
		decorate();
		buildFlagMaps();
		cleanWalls();
		createMobs();
		createItems();
		createScript();
	}

	protected boolean noBuild() {
		if(DungeonGenerator.getLevelProperty(levelId, "noBuild", false)) {
			LevelTools.makeEmptyLevel(this, true);
			createScript();
			buildFlagMaps();
			cleanWalls();
			return true;
		}
		return false;
	}

	protected void createScript() {
		var scriptSet = DungeonGenerator.getLevelPropertySet(levelId, "script");

		if(scriptSet.isEmpty()) {
			scriptSet.add(DungeonGenerator.getLevelProperty(levelId, "script", null));
		}

		scriptSet.remove(null);

		for(var script:scriptSet) {
			addScriptedActor(new ScriptedActor(script));
		}
	}

	public void reset() {

		for (Mob mob : getCopyOfMobsArray()) {
			if (!mob.reset() && !(mob.getOwner() instanceof Hero)) {
				mobs.remove(mob);
			}
		}
		createMobs();
	}

	@Override
	public void restoreFromBundle(Bundle bundle) {

		scripts = new HashSet<>();
		mobs = new LinkedHashSet<>();
		heaps = new HashMap<>();
		blobs = new HashMap<>();

		width = bundle.optInt(WIDTH, 32); // old levels compat
		height = bundle.optInt(HEIGHT, 32);

		initSizeDependentStuff();

		map = bundle.getIntArray(MAP);

		for(LayerId layerId: LayerId.values()) {
			int [] layer = bundle.getIntArray(layerId.name());
			if(layer.length == map.length) {
				customLayers.put(layerId, layer);
			}
		}

		LevelTools.upgradeMap(this);

		visited = bundle.getBooleanArray(VISITED);
		mapped = bundle.getBooleanArray(MAPPED);

		int[] exits = bundle.getIntArray(EXIT);
		if (exits.length > 0) {
			for (int i = 0; i < exits.length; ++i) {
				setExit(exits[i], i);
			}
		} else {
			setExit(bundle.getInt(EXIT), 0);
			int secondaryExit = bundle.optInt(SECONDARY_EXIT, INVALID_CELL);
			if (cellValid(secondaryExit)) {
				setExit(secondaryExit, 1);
			}
		}

		weakFloorCreated = false;

		for (Heap heap : bundle.getCollection(HEAPS, Heap.class)) {
			if (!heap.isEmpty()) {
				heaps.put(heap.pos, heap);
			}
		}

		for (LevelObject object : bundle.getCollection(OBJECTS, LevelObject.class)) {
			putLevelObject(object);
		}

		var loadedMobs = bundle.getCollection(MOBS, Mob.class);

		for (Mob mob : loadedMobs) {
			if (mob != null) {
				if (mob.valid() && cellValid(mob.getPos()) && !CharsList.isDestroyed(mob.getId())) {
					GLog.debug("load: %s %d", mob.getEntityKind(), mob.getId());
					if (mob.getOwner() instanceof Hero) {
						// saves made before pets moved to the game bundle keep them here;
						// hand them over to Dungeon instead of this level
						recoveredFollowers.add(mob);
					} else {
						mobs.add(mob);
					}
				} else {
					GLog.debug("skip: %s %d", mob.getEntityKind(), mob.getId());
				}
			}
		}

		for (Blob blob : bundle.getCollection(BLOBS, Blob.class)) {
			blobPut(blob.getEntityKind(), blob);
		}

		for (ScriptedActor actor : bundle.getCollection(SCRIPTS, ScriptedActor.class)) {
			addScriptedActor(actor);
		}

		buildFlagMaps();
		cleanWalls();
	}

	@Override
	public void storeInBundle(Bundle bundle) {
		bundle.put(MAP, map);

		for(LayerId layerId: LayerId.values()) {
			bundle.put(layerId.name(),customLayers.get(layerId));
		}

		bundle.put(VISITED, visited);
		bundle.put(MAPPED, mapped);

		int[] exits = new int[exitMap.size()];

		for (int i = 0; i < exitMap.size(); ++i) {
			exits[i] = exitMap.get(i);
		}

		bundle.put(EXIT, exits);

		bundle.put(HEAPS, heaps.values());

		bundle.put(OBJECTS, getAllLevelObjects());

		// hero-owned pets travel with the hero and are stored in the game save,
		// persisting them here too would leave stale copies behind
		List<Mob> mobsToSave = new ArrayList<>();
		for (Mob mob : mobs) {
			if (!(mob.getOwner() instanceof Hero)) {
				mobsToSave.add(mob);
			}
		}
		bundle.put(MOBS, mobsToSave);
		bundle.put(BLOBS, blobs.values());

		bundle.put(SCRIPTS, scripts);

		bundle.put(WIDTH, width);
		bundle.put(HEIGHT, height);
	}

	public boolean dontPack() {
		return false;
	}

	public int tunnelTile() {
		return feeling == Feeling.CHASM ? Terrain.EMPTY_SP : Terrain.EMPTY;
	}

	public String getTilesTex() {

		if(Dungeon.isIsometricMode()) {
			return tilesTexXyz();
		}

		String tiles = DungeonGenerator.getLevelProperty(levelId, "tiles", null);
		if (tiles != null) {
			return tiles;
		}

		if (tilesTexEx().isEmpty()) {
			return tilesTex();
		}

		if (ModdingBase.inMod() && !ModdingMode.isResourceExistInMod(tilesTexEx())
				&& ModdingMode.isResourceExistInMod(tilesTex())) {
			return tilesTex();
		}

		return tilesTexEx();
	}

	public String tilesTex() {
		return Assets.TILES_SEWERS;
	}

	protected String tilesTexEx() {
		return Utils.EMPTY_STRING;
	}

	protected String tilesTexXyz() {
		return Assets.TILES_SEWERS_XYZ;
	}

	@NotNull
	public String getWaterTex() {
		String water = DungeonGenerator.getLevelProperty(levelId, "water", null);
		if (water != null) {
			return water;
		}

		return waterTex();
	}

	protected String waterTex() {
		return Assets.WATER_SEWERS;
	}

	abstract protected boolean build();

	protected void removeLosFromCell(int exit) {
		LevelObject obj;
		while((obj = getTopLevelObject(exit))!=null) {
			remove(obj);
		}
	}

	abstract protected void decorate();

	abstract protected void createMobs();

	abstract protected void createItems();

	public void addVisuals(Scene scene) {
		for (int i = 0; i < getLength(); i++) {
			if (pit[i]) {
				scene.add(new WindParticle.Wind(i));
				if (i >= getWidth() && water[i - getWidth()]) {
					scene.add(new FlowParticle.Flow(i - getWidth()));
				}
			}
		}
	}

	public int nMobs() {
		return 0;
	}

	@LuaInterface
	public void spawnMob(Mob mob) {
		spawnMob(mob, 0);
	}

	public void spawnMob(Mob mob, float delay){
		spawnMob(mob,delay,mob.getPos());
	}

	public void spawnMob(Mob mob, float delay, int fromCell) {

		if (!cellValid(mob.getPos())) {

			if(Util.isDebug()) {
				throw new RuntimeException(String.format(Locale.ROOT, "trying to spawn: %s on invalid cell: %d", mob.getEntityKind(), mob.getPos()));
			}

			EventCollector.logException(String.format(Locale.ROOT, "trying to spawn: %s on invalid cell: %d", mob.getEntityKind(), mob.getPos()));
			return;
		}

		mobs.add(mob);

		int targetPos = mob.getPos();

		if(targetPos != fromCell) {
			Actor.addDelayed(new Pushing(mob, fromCell, targetPos), -1);
		}

		mob.setPos(fromCell);

		Actor.addDelayed(mob, delay);
		Actor.occupyCell(mob);

		if (GameScene.isSceneReady()) {
			mob.updateSprite();
		}

		if (GameScene.isSceneReady()) {
			mob.onSpawn(this);
			if (mob.isPet() || fieldOfView[targetPos]) {
				press(targetPos,mob);
			}
		}
	}

	public Mob createMob() {
		Mob mob = Bestiary.mob(this);
		setMobSpawnPos(mob);
		return mob;
	}

	protected void setMobSpawnPos(Mob mob) {
		int pos = mob.respawnCell(this);

		if (!cellValid(pos)) {
			return;
		}

		mob.setPos(pos);

		if (!passable[pos]) {
			mob.setState(MobAi.getStateByTag("Wandering"));
		}

	}

	public Actor respawner() {
		if (isBossLevel()) {
			return null;
		}

		return new RespawnerActor(this);
	}

	public int randomRespawnCell() {
		return randomRespawnCell(passable);
	}

	public int randomRespawnCell(boolean[] selectFrom) {

		if (isBossLevel() || noFogOfWar()) {
			return INVALID_CELL;
		}

		return getRandomTerrain(
				(level, cell) -> selectFrom[cell]
				&& cell != level.entrance
				&& !Dungeon.isCellVisible(cell)
				&& Actor.findChar(cell) == null
				&& getTopLevelObject(cell) == null
		);
	}

	@LuaInterface
	public int randomPassableCell() {
		return getRandomTerrain((level, cell) -> level.passable[cell]
		&& cell != level.entrance
		&& Actor.findChar(cell) == null);
	}



	@LuaInterface
	@TestOnly
	public int randomTestDestination() {
		return getNearestTerrain(Dungeon.hero().getPos(), new RandomDestinationForAutoTest());
	}

	public int randomDestination() {
		int cell;
		do {
			cell = Random.Int(getLength());
		} while (!passable[cell]);
		return cell;
	}

	public void addItemToSpawn(@NotNull Item item) {
		if (!(item instanceof DummyItem)) {
			var checkedItem = Treasury.getLevelTreasury().check(item);
			itemsToSpawn.add(checkedItem);
		}
	}

	@NotNull
	public Item itemToSpanAsPrize() {
		if (Random.Int(itemsToSpawn.size() + 1) > 0) {
			Item item = Random.element(itemsToSpawn);
			itemsToSpawn.remove(item);
			return item;
		}
		return ItemsList.DUMMY;
	}

	@LuaInterface
	public void buildFlagMaps() {

		for (int i = 0; i < getLength(); i++) {
			int flags = TerrainFlags.flags[map[i]];
			passable[i] = (flags & TerrainFlags.PASSABLE) != 0;
			losBlocking[i] = (flags & TerrainFlags.LOS_BLOCKING) != 0;
			flammable[i] = (flags & TerrainFlags.FLAMMABLE) != 0;
			secret[i] = (flags & TerrainFlags.SECRET) != 0;
			solid[i] = (flags & TerrainFlags.SOLID) != 0;
			avoid[i] = (flags & TerrainFlags.AVOID) != 0;
			water[i] = (flags & TerrainFlags.LIQUID) != 0;
			pit[i] = (flags & TerrainFlags.PIT) != 0;
		}

		for(val lo:getAllLevelObjects()) {
			int pos = lo.getPos();
			markObjectFlags(lo, pos);
		}

		int lastRow = getLength() - getWidth();
		for (int i = 0; i < getWidth(); i++) {
			passable[i] = avoid[i] = false;
			passable[lastRow + i] = avoid[lastRow + i] = false;
		}
		for (int i = getWidth(); i < lastRow; i += getWidth()) {
			passable[i] = avoid[i] = false;
			passable[i + getWidth() - 1] = avoid[i + getWidth() - 1] = false;
		}

		for (int i = getWidth(); i < getLength() - getWidth(); i++) {
			allCells[i] = true;
			nearWalls[i] = false;
			if (passable[i]) {
				int count = 0;
				for (int a : NEIGHBOURS4) {
					int tile = map[i + a];
					if (tile == Terrain.WALL || tile == Terrain.WALL_DECO) {
						count++;
					}
				}
				if (count > 0) {
					nearWalls[i] = true;
				}
			}

			if (water[i]) {
				int t = Terrain.WATER_TILES;
				for (int j = 0; j < NEIGHBOURS4.length; j++) {
					if ((TerrainFlags.flags[map[i + NEIGHBOURS4[j]]] & TerrainFlags.UNSTITCHABLE) != 0) {
						t += 1 << j;
					}
				}
				map[i] = t;
			}

			if (pit[i]) {
				if (!pit[i - getWidth()]) {
					int c = map[i - getWidth()];
					if (c == Terrain.EMPTY_SP || c == Terrain.STATUE_SP) {
						map[i] = Terrain.CHASM_FLOOR_SP;
					} else if (water[i - getWidth()]) {
						map[i] = Terrain.CHASM_WATER;
					} else if ((TerrainFlags.flags[c] & TerrainFlags.UNSTITCHABLE) != 0) {
						map[i] = Terrain.CHASM_WALL;
					} else {
						map[i] = Terrain.CHASM_FLOOR;
					}
				}
			}
		}
	}

	@LuaInterface
	public void cleanWalls() {
		for (int i = 0; i < getLength(); i++) {

			boolean d = false;

			for (int a : NEIGHBOURS9) {
				int n = i + a;
				if (n >= 0 && n < getLength() && map[n] != Terrain.WALL
						&& map[n] != Terrain.WALL_DECO) {
					d = true;
					break;
				}
			}

			if (d) {
				d = false;

				for (int a : NEIGHBOURS9) {
					int n = i + a;
					if (n >= 0 && n < getLength() && !pit[n]) {
						d = true;
						break;
					}
				}
			}

			discoverable[i] = d;
		}
	}

	@LuaInterface
	public void set(int x, int y, int terrain) {
		int cell = cell(x, y);
		set(cell, terrain);
	}

	@LuaInterface
	public void set(int cell, int terrain) {

		if(!cellValid(cell)) {
			EventCollector.logException(Utils.format("Attempt set invalid cell %d on %s to %d", cell, levelId, terrain));
			return;
		}

		map[cell] = terrain;

		int flags = TerrainFlags.flags[terrain];
		passable[cell] = (flags & TerrainFlags.PASSABLE) != 0;
		setLosBlocking(cell, (flags & TerrainFlags.LOS_BLOCKING) != 0);
		flammable[cell] = (flags & TerrainFlags.FLAMMABLE) != 0;
		secret[cell] = (flags & TerrainFlags.SECRET) != 0;
		solid[cell] = (flags & TerrainFlags.SOLID) != 0;
		avoid[cell] = (flags & TerrainFlags.AVOID) != 0;
		pit[cell] = (flags & TerrainFlags.PIT) != 0;
		water[cell] = terrain == Terrain.WATER
				|| terrain >= Terrain.WATER_TILES;

		if( !passable[cell] || pit[cell]) {
			LevelObject obj;
			while((obj=getTopLevelObject(cell))!=null) {
				remove(obj);
			}
		}

		val lo = getTopLevelObject(cell);
		if (lo!=null) {
			markObjectFlags(lo, cell);
		}
	}

	@LuaInterface
	public void drop(Item item, int cell, Heap.Type type) {
		if(!cellValid(cell)) {
			return;
		}

		if(item == ItemsList.DUMMY) {
			return;
		}

		if(!item.stackable && item.quantity()>1) { // Hack for Maze
			int quantity = item.quantity();

			Bundle bundle = new Bundle();

			item.quantity(1);
			item.storeInBundle(bundle);

			for (int i = 0;i< quantity;i++) {
				Item separateItem = ItemFactory.itemByName(item.getEntityKind());
				separateItem.restoreFromBundle(bundle);
				drop(separateItem,cell);
			}
			return;
		}

		drop(item, cell).type = type;
	}

	@LuaInterface
	public void animatedDrop(Item item, int cell) {
		if(item == ItemsList.DUMMY) {
			return;
		}

		if(!cellValid(cell)) {
			EventCollector.logException("trying to do animated drop "+item.getEntityKind()+" on invalid cell "+ cell);
			return;
		}

		var heap = drop(item,cell);

		assert(heap!=null);

		if(heap.sprite != null) {
			//assert (heap.sprite != null);
			heap.sprite.drop();
		}
	}


	@NotNull
	@LuaInterface
	public Heap drop(Item item, int cell) {
		if(!cellValid(cell)) {
			EventCollector.logException("trying to drop "+item.getEntityKind()+" on invalid cell "+ cell);
			return null;
		}

		item = Treasury.getLevelTreasury().check(item);

		if (solid[cell] && map[cell] != Terrain.DOOR){
			for (int n : Level.NEIGHBOURS8) {
				int p = n + cell;
				if (cellValid(p)) {
					if (!solid[p]) {
						cell = p;
						break;
					}
				}
			}
		}

		final int emptyCellNextTo = getEmptyCellNextTo(cell);
		Char occupant = Actor.findChar(cell);
		if (occupant != null && occupant.isNpc()) {
			if (cellValid(emptyCellNextTo)) {
				cell = emptyCellNextTo;
			}
		}

		Heap heap = heaps.get(cell);

		if (heap != null && (heap.type == Heap.Type.LOCKED_CHEST
				|| heap.type == Heap.Type.CRYSTAL_CHEST)) {
			int n;
			do {
				n = cell + Level.NEIGHBOURS8[Random.Int(8)];
			} while (!passable[n] && !avoid[n]);
			return drop(item, n);
		}

		boolean newHeap = false;

		if (heap == null) {
			heap = new Heap();
			heap.pos = cell;
			newHeap = true;
		}

		heap.drop(item);

		// an item rejected by Heap.drop (invalid, quantity 0) must not leave a
		// registered empty heap - it shows a sprite nothing can interact with
		if(newHeap && !heap.isEmpty()) {
			if (map[cell] == Terrain.CHASM || pit[cell]) {
				Dungeon.addToChasmTransit(heap);
				GameScene.discard(heap);
			} else {
				heaps.put(cell, heap);
				GameScene.add(heap);
			}
		}

		if (!Dungeon.isLoading()) {
			press(cell, item);
		}

		return heap;
	}

	public void levelObjectMoved(LevelObject obj) {
		if(remove(obj)) {
			putLevelObject(obj);
		}
	}

	public void addLevelObject(LevelObject obj) {
		putLevelObject(obj);
		GameScene.add(obj);
	}

	@LuaInterface
	public void plant(Seed seed, int pos) {

	    LevelObject lo = getTopLevelObject(pos);

		if (lo != null) {
			lo.bump(seed);
		}

		Plant plant = seed.couch(pos);
		putLevelObject(plant);

		GameScene.add(plant);
	}

	@LuaInterface
	public boolean remove(@NotNull LevelObject levelObject) {

		var objectsLayer = objects.get(levelObject.getLayer());

		if (objectsLayer == null) {
			return false;
		}

		final int levelObjectPos = levelObject.getPos();

		if(cellValid(levelObjectPos)) {

			if(levelObject.nonPassable(CharsList.DUMMY)) {
				passable[levelObjectPos] = true;
			}

			if(levelObject.losBlocker()) {
				setLosBlocking(levelObjectPos, false);
			}

			if(levelObject.flammable()) {
				flammable[levelObjectPos] = false;
			}

			if(levelObject.avoid()) {
				avoid[levelObjectPos] = false;
			}
		}
		top_objects.remove(levelObjectPos);
		return objectsLayer.values().remove(levelObject);
	}

	public boolean isCellAreFlags(int x, int y, int terrainFlags) {
		int cell = cell(x,y);
		return isCellAreFlags(cell, terrainFlags);
	}
	public boolean isCellAreFlags(int cell, int terrainFlags) {
		if(!cellValid(cell)) {
			return false;
		}
		return TerrainFlags.is(map[cell],terrainFlags);
	}
	public boolean isCellSafeForPrize(int cell) {
		if(!TerrainFlags.is(map[cell],TerrainFlags.PASSABLE )) {
			return false;
		}

		if(map[cell] == Terrain.FIRE_TRAP) {
			return false;
		}

		if(map[cell] == Terrain.SECRET_FIRE_TRAP) {
			return false;
		}

		if(getTopLevelObject(cell)!=null) {
			return false;
		}

		return true;
	}

	public int pitCell() {
		return randomRespawnCell();
	}

	public void dropBones() {
		drop( Bones.get(), getRandomTerrainCell(Terrain.EMPTY), Heap.Type.SKELETON);
	}

	protected void pressHero(int cell, Hero hero) {
		if (TerrainFlags.is(map[cell], TerrainFlags.TRAP)) {
            GLog.i(StringsManager.getVar(R.string.Level_HiddenPlate));
			set(cell, Terrain.discover(map[cell]));
			TrapHelper.heroPressed(hero);
		}
	}

	public void press(int cell, Presser actor) {
		Char chr = null;

		if (actor != null) {
			if(actor instanceof Char) {
				chr = (Char) actor;
				if (pit[cell] && !chr.isFlying()) {
					Chasm.charFall(chr.getPos(), chr);
					return;
				}

				if(actor instanceof Hero) {
					pressHero(cell,(Hero)chr);
				}
			}

			if(actor instanceof LevelObject) {
				if (pit[cell]) {
					((LevelObject)actor).fall();
					return;
				}
			}

			if(actor instanceof Item || actor instanceof LevelObject) {
				set(cell, Terrain.discover(map[cell]));
			}

			if (actor.affectLevelObjects()) {
				LevelObject levelObject = getTopLevelObject(cell);
				if (levelObject != null && levelObject != actor) {
					levelObject.bump(actor);
				}
			}
		}

		switch (map[cell]) {
			case Terrain.TOXIC_TRAP:
				Trap.triggerLua("ToxicTrap", cell, chr);
				break;

			case Terrain.FIRE_TRAP:
				Trap.triggerLua("FireTrap", cell, chr);
				break;

			case Terrain.PARALYTIC_TRAP:
				Trap.triggerLua("ParalyticTrap", cell, chr);
				break;

			case Terrain.POISON_TRAP:
				Trap.triggerLua("PoisonTrap", cell, chr);
				break;

			case Terrain.ALARM_TRAP:
				Trap.triggerLua("AlarmTrap", cell, chr);
				break;

			case Terrain.LIGHTNING_TRAP:
				Trap.triggerLua("LightningTrap", cell, chr);
				break;

			case Terrain.GRIPPING_TRAP:
				Trap.triggerLua("GrippingTrap", cell, chr);
				break;

			case Terrain.SUMMONING_TRAP:
				Trap.triggerLua("SummoningTrap", cell, chr);
				break;

			case Terrain.DOOR:
				Door.enter(cell);
				break;
		}

		if (!(actor instanceof Mob)) {
			switch (map[cell]) {
				case Terrain.HIGH_GRASS:
					HighGrass.trample(this, cell, chr);
					break;
			}
		}

		if (TerrainFlags.is(map[cell], TerrainFlags.TRAP)) {
			if (Dungeon.isCellVisible(cell)) {
				Sample.INSTANCE.play(Assets.SND_TRAP);
			}

			if (actor instanceof Hero) {
				((Hero) actor).interrupt();
			}

			set(cell, Terrain.INACTIVE_TRAP);
			GameScene.updateMap(cell);
		}
	}

	// every helper below takes the caller's fov array (bd jgxi): writing the
	// hardcoded fieldOfView field broke computeViewerFov's pure per-viewer
	// contract - special senses mutated the shared union from a presentation
	// call and never reached the per-viewer array at all
	private void markFovCellSafe(int p, boolean[] fov) {
		if (p > 0 && p < fov.length) {
			fov[p] = true;
		}
	}

	private void updateFovForObjectAt(int p, boolean[] fov) {
		for (int a : NEIGHBOURS9) {
            if(!cellValid(p+a)) {
                continue;
            }
			markFovCellSafe(p + a, fov);
		}
	}

	// pets extend the hero's sight only while the hero actually sees the pet,
	// and never into cells the level keeps hidden - otherwise a pet parked
	// out of sight (e.g. at the stairs after descend) burns a lit 3x3 patch
	// into the explored map. Gated on the caller's fov: the shared
	// fieldOfView here made the gate read the party union's state instead of
	// this viewer's own sight.
	private void updateFovForPetAt(int p, boolean[] fov) {
		if (!cellValid(p) || !fov[p] || !discoverable[p]) {
			return;
		}

		for (int a : NEIGHBOURS9) {
			int cell = p + a;
			if (cellValid(cell) && discoverable[cell]) {
				markFovCellSafe(cell, fov);
			}
		}
	}

	// party vision: every living player hero's own view, OR-ed. Mobs pick
	// targets through fieldOfView (MobAi.chooseEnemy), so the union is what
	// lets an enemy notice an inactive hero standing away from the active one
	private boolean[] partyFov;

	// bd 4gn2: bumped by every runtime mutation that changes what the
	// shadowcast sees; part of the per-actor FoV cache key below
	public long losVersion = 0;

	// every runtime write to losBlocking goes through here so the FoV cache
	// key cannot miss one - Level.set terrain flips and level objects
	// (markObjectFlags / remove, incl. Trap's direct calls). The build-time
	// bulk fill in initSizeDependentStuff predates any cache and stays direct.
	private void setLosBlocking(int cell, boolean value) {
		if (losBlocking[cell] != value) {
			losBlocking[cell] = value;
			losVersion++;
		}
	}

	public void updateFieldOfView(Char c) {

		//GLog.i("fov: %s",c.toString());

		if (noFogOfWar()) {
			Arrays.fill(fieldOfView, true);
			return;
		}

		if (c instanceof Hero && Dungeon.hasHeroParty()) {
			if (partyFov == null || partyFov.length != fieldOfView.length) {
				partyFov = new boolean[fieldOfView.length];
			}
			Arrays.fill(fieldOfView, false);
			for (Hero partyHero : Dungeon.heroes()) {
				if (!partyHero.isAlive() || !cellValid(partyHero.getPos())) {
					continue;
				}
				updateFieldOfViewImpl(partyHero, partyFov);
				BArray.or(fieldOfView, partyFov, fieldOfView);
			}
			return;
		}

		if (c.fovCacheable()) {
			int viewDistance = c.buffLevel(BuffFactory.SHADOWS) > 0 ? 1 : c.getViewDistance();
			boolean blind = c.buffLevel(BuffFactory.BLINDNESS) > 0;

			if (c.fovCacheValid(this, c.getPos(), viewDistance, blind)) {
				System.arraycopy(c.fovCacheArray(), 0, fieldOfView, 0, fieldOfView.length);
				return;
			}

			updateFieldOfViewImpl(c, fieldOfView);
			c.storeFovCache(this, c.getPos(), viewDistance, blind, fieldOfView);
			return;
		}

		updateFieldOfViewImpl(c, fieldOfView);
	}

	// MP step 3a (bd 5mmz): pure per-viewer FoV - exactly `viewer`'s own sight
	// on this level, written into the caller-owned array, no shared state
	// touched. Both vision consumers build on it: updateFieldOfView (the
	// mob-noticing union) and Dungeon.observeImpl (the local viewer set's
	// presentation cache). ShadowCaster reads the active level internally, so
	// the function is pure for the level it is called on - lockstep keeps that
	// level identical on every client.
	public void computeViewerFov(Char viewer, boolean[] fov) {
		updateFieldOfViewImpl(viewer, fov);
	}

	private void updateFieldOfViewImpl(Char c, boolean[] fov) {

		int cx = cellX(c.getPos());
		int cy = cellY(c.getPos());

		int viewDistance = c.buffLevel(BuffFactory.SHADOWS) > 0 ? 1 : c.getViewDistance();
		boolean sighted = !(c.buffLevel(BuffFactory.BLINDNESS) > 0) && c.isAlive();

		if (sighted) {
			ShadowCaster.castShadow(cx, cy, fov, viewDistance);
		} else {
			Arrays.fill(fov, false);
		}

		int sense = c.buffLevel(BuffFactory.MIND_VISION);

		if (!sighted || sense > 1) {
			int ax = Math.max(0, cx - sense);
			int bx = Math.min(cx + sense, getWidth() - 1);
			int ay = Math.max(0, cy - sense);
			int by = Math.min(cy + sense, getHeight() - 1);

			int len = bx - ax + 1;
			int pos = ax + ay * getWidth();
			for (int y = ay; y <= by; y++, pos += getWidth()) {
				Arrays.fill(fov, pos, pos + len, true);
			}

			int from = cell(ax, ay), to = cell(bx, by);
			for (; from < to; from++) {
				fov[from] &= discoverable[from];
			}
		}

		if(c instanceof Hero) {
			for (Integer mobId: c.getPets()) {
				updateFovForPetAt(CharsList.getById(mobId).getPos(), fov);
			}
		}

		if (c.isAlive()) {
			if (c.buffLevel(BuffFactory.MIND_VISION) > 0) {
				for (Mob mob : mobs) {
					updateFovForObjectAt(mob.getPos(), fov);
				}
				// a disguised mimic is a creature, not loot - mind vision senses
				// it through walls like any other mob (beta.13 report: mimics
				// stayed hidden under the Potion of Mind Vision)
				for (Heap heap : heaps.values()) {
					if (heap.type == Heap.Type.MIMIC) {
						updateFovForObjectAt(heap.pos, fov);
					}
				}
			} else if (c.getHeroClass() == HeroClass.HUNTRESS) {
				for (Mob mob : mobs) {
					int p = mob.getPos();
					if (distance(c.getPos(), p) == 2) {
						updateFovForObjectAt(p, fov);
					}
				}
			}
			if (c.buffLevel(BuffFactory.AWARENESS)>0) {
				for (Heap heap : heaps.values()) {
					updateFovForObjectAt(heap.pos, fov);
				}
			}
		}
	}

	@LuaInterface
	public int distance(int a, int b) {
		int ax = cellX(a);
		int ay = cellY(a);
		int bx = cellX(b);
		int by = cellY(b);
		return Math.max(Math.abs(ax - bx), Math.abs(ay - by));
	}

	public float distanceL2(HasPositionOnLevel oa, HasPositionOnLevel ob) {
		return distanceL2(oa.getPos(), ob.getPos());
	}

	public float distanceL2(int a, int b) {
		int ax = cellX(a);
		int ay = cellY(a);
		int bx = cellX(b);
		int by = cellY(b);
		return (float) Math.sqrt((ax - bx) * (ax - bx) + (ay - by) * (ay - by));
	}

	public boolean adjacent(int a, int b) {
		int diff = Math.abs(a - b);
		return diff == 1 || diff == getWidth() || diff == getWidth() + 1
				|| diff == getWidth() - 1;
	}

	@LuaInterface
	public String tileName(int tile) {

		if (tile >= Terrain.WATER_TILES) {
            return StringsManager.getVar(R.string.Level_TileWater);
        }

		if (tile != Terrain.CHASM && (TerrainFlags.flags[tile] & TerrainFlags.PIT) != 0) {
			return tileName(Terrain.CHASM);
		}

		switch (tile) {
			case Terrain.CHASM:
                return StringsManager.getVar(R.string.Level_TileChasm);
            case Terrain.EMPTY:
			case Terrain.EMPTY_SP:
			case Terrain.EMPTY_DECO:
			case Terrain.SECRET_TOXIC_TRAP:
			case Terrain.SECRET_FIRE_TRAP:
			case Terrain.SECRET_PARALYTIC_TRAP:
			case Terrain.SECRET_POISON_TRAP:
			case Terrain.SECRET_ALARM_TRAP:
			case Terrain.SECRET_LIGHTNING_TRAP:
                return StringsManager.getVar(R.string.Level_TileFloor);
            case Terrain.GRASS:
                return StringsManager.getVar(R.string.Level_TileGrass);
            case Terrain.WALL:
			case Terrain.WALL_DECO:
			case Terrain.SECRET_DOOR:
                return StringsManager.getVar(R.string.Level_TileWall);
            case Terrain.DOOR:
                return StringsManager.getVar(R.string.Level_TileClosedDoor);
            case Terrain.OPEN_DOOR:
                return StringsManager.getVar(R.string.Level_TileOpenDoor);
            case Terrain.ENTRANCE:
                return StringsManager.getVar(R.string.Level_TileEntrance);
            case Terrain.EXIT:
                return StringsManager.getVar(R.string.Level_TileExit);
            case Terrain.EMBERS:
                return StringsManager.getVar(R.string.Level_TileEmbers);
            case Terrain.LOCKED_DOOR:
                return StringsManager.getVar(R.string.Level_TileLockedDoor);
            case Terrain.PEDESTAL:
                return StringsManager.getVar(R.string.Level_TilePedestal);
            case Terrain.BARRICADE:
                return StringsManager.getVar(R.string.Level_TileBarricade);
            case Terrain.HIGH_GRASS:
                return StringsManager.getVar(R.string.Level_TileHighGrass);
            case Terrain.LOCKED_EXIT:
                return StringsManager.getVar(R.string.Level_TileLockedExit);
            case Terrain.UNLOCKED_EXIT:
                return StringsManager.getVar(R.string.Level_TileUnlockedExit);
            case Terrain.SIGN:
                return StringsManager.getVar(R.string.Level_TileSign);
            case Terrain.WELL:
                return StringsManager.getVar(R.string.Level_TileWell);
            case Terrain.EMPTY_WELL:
                return StringsManager.getVar(R.string.Level_TileEmptyWell);
            case Terrain.STATUE:
			case Terrain.STATUE_SP:
                return StringsManager.getVar(R.string.Level_TileStatue);
            case Terrain.TOXIC_TRAP:
                return StringsManager.getVar(R.string.Level_TileToxicTrap);
            case Terrain.FIRE_TRAP:
                return StringsManager.getVar(R.string.Level_TileFireTrap);
            case Terrain.PARALYTIC_TRAP:
                return StringsManager.getVar(R.string.Level_TileParalyticTrap);
            case Terrain.POISON_TRAP:
                return StringsManager.getVar(R.string.Level_TilePoisonTrap);
            case Terrain.ALARM_TRAP:
                return StringsManager.getVar(R.string.Level_TileAlarmTrap);
            case Terrain.LIGHTNING_TRAP:
                return StringsManager.getVar(R.string.Level_TileLightningTrap);
            case Terrain.GRIPPING_TRAP:
                return StringsManager.getVar(R.string.Level_TileGrippingTrap);
            case Terrain.SUMMONING_TRAP:
                return StringsManager.getVar(R.string.Level_TileSummoningTrap);
            case Terrain.INACTIVE_TRAP:
                return StringsManager.getVar(R.string.Level_TileInactiveTrap);
            case Terrain.BOOKSHELF:
                return StringsManager.getVar(R.string.Level_TileBookshelf);
            case Terrain.ALCHEMY:
                return StringsManager.getVar(R.string.Level_TileAlchemy);
            default:
                return StringsManager.getVar(R.string.Level_TileDefault);
        }
	}

	@LuaInterface
	public String tileDesc(int tile) {

		switch (tile) {
			case Terrain.CHASM:
                return StringsManager.getVar(R.string.Level_TileDescChasm);
            case Terrain.WATER:
                return StringsManager.getVar(R.string.Level_TileDescWater);
            case Terrain.ENTRANCE:
                return StringsManager.getVar(R.string.Level_TileDescEntrance);
            case Terrain.EXIT:
			case Terrain.UNLOCKED_EXIT:
                return StringsManager.getVar(R.string.Level_TileDescExit);
            case Terrain.EMBERS:
                return StringsManager.getVar(R.string.Level_TileDescEmbers);
            case Terrain.HIGH_GRASS:
                return StringsManager.getVar(R.string.Level_TileDescHighGrass);
            case Terrain.LOCKED_DOOR:
                return StringsManager.getVar(R.string.Level_TileDescLockedDoor);
            case Terrain.LOCKED_EXIT:
                return StringsManager.getVar(R.string.Level_TileDescLockedExit);
            case Terrain.BARRICADE:
                return StringsManager.getVar(R.string.Level_TileDescBarricade);
            case Terrain.SIGN:
                return StringsManager.getVar(R.string.Level_TileDescSign);
            case Terrain.TOXIC_TRAP:
			case Terrain.FIRE_TRAP:
			case Terrain.PARALYTIC_TRAP:
			case Terrain.POISON_TRAP:
			case Terrain.ALARM_TRAP:
			case Terrain.LIGHTNING_TRAP:
			case Terrain.GRIPPING_TRAP:
			case Terrain.SUMMONING_TRAP:
                return StringsManager.getVar(R.string.Level_TileDescTrap);
            case Terrain.INACTIVE_TRAP:
                return StringsManager.getVar(R.string.Level_TileDescInactiveTrap);
            case Terrain.STATUE:
			case Terrain.STATUE_SP:
                return StringsManager.getVar(R.string.Level_TileDescStatue);
            case Terrain.ALCHEMY:
                return StringsManager.getVar(R.string.Level_TileDescAlchemy);
            case Terrain.EMPTY_WELL:
                return StringsManager.getVar(R.string.Level_TileDescEmptyWell);
            default:
				if (tile >= Terrain.WATER_TILES) {
					return tileDesc(Terrain.WATER);
				}
				if ((TerrainFlags.flags[tile] & TerrainFlags.PIT) != 0) {
					return tileDesc(Terrain.CHASM);
				}
				return Utils.EMPTY_STRING;
		}
	}

    @LuaInterface
    public int getLength() {
		return width * height;
	}

	public boolean cellValid(int x, int y) {
		return x > 0 && y > 0 && x < getWidth() - 1 && y < getHeight() - 1;
	}

	@LuaInterface
	public boolean cellValid(int cell) {
		return cell >= 0 && cell < getLength();
	}

	@LuaInterface
	public int getSolidCellNextTo(int cell) {
		ArrayList<Integer> candidates = new ArrayList<>();

		for (int n : Level.NEIGHBOURS8) {
			int p = n + cell;
			if (cellValid(p) && (solid[p]) && Actor.findChar(p) == null) {
				candidates.add(p);
			}
		}

		return oneCellFrom(candidates);
	}

	@LuaInterface
	public int getEmptyCellNextTo(int cell) {
		ArrayList<Integer> candidates = new ArrayList<>();

		for (int n : Level.NEIGHBOURS8) {
			int p = n + cell;
			if (cellValid(p) && (avoid[p] || passable[p]) && Actor.findChar(p) == null) {
				candidates.add(p);
			}
		}

		return oneCellFrom(candidates);
	}

	// Step-off target for an NPC standing on a level-object tile (e.g. spawned on a sign).
	// Returns the nearest empty, non-stairs (entrance or exit) standable cell, searching outward
	// by BFS. If every adjacent cell is occupied or a stair, the search keeps expanding through
	// standable tiles (even occupied ones) so the NPC can still escape instead of being stranded on
	// the object. Bounded by maxDepth so it doesn't teleport the NPC across the whole level.
	// Returns INVALID_CELL if nothing qualifying is reachable within range.
	public int getEmptyNonStairsCellNextTo(int cell) {
		if (!cellValid(cell)) {
			return INVALID_CELL;
		}

		boolean[] visited = new boolean[getLength()];
		ArrayDeque<Integer> frontier = new ArrayDeque<>();
		frontier.add(cell);
		visited[cell] = true;

		final int maxDepth = 8;
		for (int depth = 0; depth < maxDepth && !frontier.isEmpty(); depth++) {
			ArrayList<Integer> candidates = new ArrayList<>();
			ArrayDeque<Integer> next = new ArrayDeque<>();

			for (int cur : frontier) {
				for (int n : Level.NEIGHBOURS8) {
					int p = cur + n;
					if (!cellValid(p) || visited[p]) {
						continue;
					}
					visited[p] = true;
					if (!(avoid[p] || passable[p])) {
						continue; // can't stand on or traverse
					}
					if (Actor.findChar(p) == null && !isExit(p) && map[p] != Terrain.ENTRANCE) {
						candidates.add(p);
					}
					next.add(p); // expand through standable tiles even when occupied / stairs
				}
			}

			if (!candidates.isEmpty()) {
				// caveman: prefer roomy cells over corridor throats - a passive NPC
				// parked in a 1-wide corridor blocks the only way through
				ArrayList<Integer> roomy = new ArrayList<>();
				for (int c : candidates) {
					int free = 0;
					for (int n : Level.NEIGHBOURS4) {
						int p = c + n;
						if (cellValid(p) && (passable[p] || avoid[p])) {
							free++;
						}
					}
					if (free >= 3) {
						roomy.add(c);
					}
				}
				return Random.element(!roomy.isEmpty() ? roomy : candidates); // nearest wave, roomy pick, random within it
			}
			frontier = next;
		}
		return INVALID_CELL;
	}

	public int getSafeCellNextTo(int cell) {
		ArrayList<Integer> candidates = new ArrayList<>();

		for (int n : Level.NEIGHBOURS8) {
			int p = n + cell;
			if (cellValid(p) && passable[p] && Actor.findChar(p) == null) {
				candidates.add(p);
			}
		}

		return oneCellFrom(candidates);
	}

	public boolean isBossLevel() {
		return false;
	}

	protected void seal() {
	}

	public void unseal() {
	}

	public int getDistToNearestTerrain(int cell, int terr) {
		int minima = getLength();
		for (int i = 0; i < getLength(); i++) {
			if (map[i] == terr) {
				int delta = distance(cell, i);
				if (delta < minima) {
					minima = delta;
				}
			}
		}
		return minima;
	}

	public int getRandomTerrain(cellCondition condition) {

		ArrayList<Integer> candidates = new ArrayList<>();

		for (int i = 0; i < getLength(); i++) {
			if (condition.pass(this, i)) {
				candidates.add(i);
			}
		}

		return oneCellFrom(candidates);
	}

	// caveman: bounded arena-spawn pick. Plain do/while rejection over
	// Random.Int(getLength()) accepts nothing once hero FOV covers every
	// candidate cell (chasm fall lands you mid-arena — levelsTest ice5 hang
	// 2026-11-02) and spins the update thread forever. getRandomTerrain scans
	// the whole map instead; the relaxed condition drops the strict tier's
	// invisibility requirement, INVALID_CELL means even that matched nothing.
	public int randomCell(cellCondition strict, cellCondition relaxed) {
		int cell = getRandomTerrain(strict);
		if (cell == INVALID_CELL) {
			cell = getRandomTerrain(relaxed);
		}
		return cell;
	}


	public int getNearestTerrain(int cell, cellCondition condition) {
		if(!cellValid(cell)) {
			return INVALID_CELL;
		}

		int minima = getLength();
		candidates.clear();

		for (int i = 0; i < getLength(); i++) {
			if (condition.pass(this, i)) {
				int delta = distance(cell, i);

				if(delta < minima) {
					candidates.clear();
					minima = delta;
				}

				if (delta == minima) {
					candidates.add(i);
				}
			}
		}

		return oneCellFrom(candidates);
	}

	// generic lua-side pedestal/sign/etc seek: nearest top level object of
	// the given kind, min path distance, random tie-break (getNearestTerrain
	// semantics over object kinds — lua has no cellCondition closures)
	@LuaInterface
	public int nearestLevelObject(int cell, String kind, int excludeCell) {
		if(!cellValid(cell)) {
			return INVALID_CELL;
		}

		int minima = getLength();
		candidates.clear();

		for (LevelObject object : getAllLevelObjects()) {
			int pos = object.getPos();

			if (pos == excludeCell || !kind.equals(object.getEntityKind())) {
				continue;
			}

			if (getTopLevelObject(pos) != object) {
				continue; // buried under another object on the same cell
			}

			int delta = distance(cell, pos);

			if(delta < minima) {
				candidates.clear();
				minima = delta;
			}

			if (delta == minima) {
				candidates.add(pos);
			}
		}

		return oneCellFrom(candidates);
	}

	private int oneCellFrom(@NotNull ArrayList<Integer> candidates) {
		if (!candidates.isEmpty()) {
			return Random.element(candidates);
		}

		return INVALID_CELL;
	}

	public ArrayList<Integer> getAllTerrainCells(int terrainType) {
		ArrayList<Integer> candidates = new ArrayList<>();

		for (int i = 0; i < getLength(); i++) {
			if (map[i] == terrainType) {
				candidates.add(i);
			}
		}
		return candidates;
	}

	public ArrayList<Integer> getAllVisibleTerrainCells(int terrainType) {
		ArrayList<Integer> candidates = new ArrayList<>();

		for (int i = 0; i < getLength(); i++) {
			if (map[i] == terrainType && Dungeon.isCellVisible(i)) {
				candidates.add(i);
			}
		}
		return candidates;
	}


	@LuaInterface
	public int getRandomVisibleTerrainCell(int terrainType) {
		return oneCellFrom(getAllVisibleTerrainCells(terrainType));
	}

	@LuaInterface
	public int getRandomTerrainCell(int terrainType) {
		return oneCellFrom(getAllTerrainCells(terrainType));
	}

	@LuaInterface
	public int getRandomObjectCell(String kind) {
		var objects = getAllLevelObjects();

		var retArray = new ArrayList<LevelObject>();

		for (val obj : objects) {
			if(obj.getEntityKind().equals(kind)) {
				retArray.add(obj);
			}
		}

		if(retArray.isEmpty()) {
			return INVALID_CELL;
		}

		val obj = Random.oneOf(retArray.toArray(new LevelObject[0]));
		return obj.getPos();
	}

	public int get(int i, int j) {
		int cell = cell(i, j);
		if (cellValid(cell)) {
			return map[cell];
		}
		return INVALID_CELL;
	}

	public int cellX(int cell) {
		return cell % width;
	}

	public int cellY(int cell) {
		return cell / width;
	}

	@LuaInterface
	public void fillAreaWith(String blobKind, int cell, int xs, int ys, int amount) {
		fillAreaWith(blobKind, cellX(cell), cellY(cell), xs, ys, amount);
	}

	@LuaInterface
	public void fillAreaWith(String blobKind, int x, int y, int xs, int ys, int amount) {
		Blob blob = blobAt(blobKind);
		if (blob == null) {
			blob = BlobFactory.byKind(blobKind);
			if (blob == null) {
				throw new com.nyrds.util.ModError("unknown blob kind: " + blobKind);
			}

			GameScene.add(blob);
		}

		for (int i = x; i <= x + xs; i++) {
			for (int j = y; j <= y + ys; j++) {
				if (cellValid(i, j)) {
					blob.seed(i, j, amount);
				}
			}
		}
		blobPut(blobKind, blob);
	}

	@LuaInterface
	public void clearAreaFrom(String blobKind, int cell, int xs, int ys) {
		clearAreaFrom(blobKind, cellX(cell), cellY(cell), xs, ys);
	}

	@LuaInterface
	public void clearFrom(String blobKind) {
		Blob blob = blobAt(blobKind);
		if (blob == null) {
			return;
		}
		blob.clearAllBlob();
	}

	@LuaInterface
	public void clearAreaFrom(String blobKind, int x, int y, int xs, int ys) {
		Blob blob = blobAt(blobKind);
		if (blob == null) {
			return;
		}

		for (int i = x; i <= x + xs; i++) {
			for (int j = y; j <= y + ys; j++) {
				if (cellValid(i, j)) {
					blob.clearBlob(cell(i, j));
				}
			}
		}
	}

	@LuaInterface
	public int blobAmountAt(String blobKind, int cell) {
		Blob blob = blobAt(blobKind);
		if (blob == null) {
			return 0;
		}

		return blob.cur[cell];
	}

	public Mob getRandomMob() {
		return Random.element(mobs);
	}

	private void initTilesVariations() {
		customLayers = new HashMap<>();
		for(LayerId layerId: LayerId.values()) {
			int [] layer = new int[getLength()];
			Arrays.fill(layer,-1);
			customLayers.put(layerId, layer);
		}
	}

	public boolean customTiles() {
		return false;
	}

	public boolean isSafe() {
		return DungeonGenerator.getLevelProperty(levelId, "isSafe", false);
	}

	public boolean isStatic() {
		return DungeonGenerator.isStatic(levelId);
	}

	public void addScriptedActor(ScriptedActor actor) {
		scripts.add(actor);
		if(!Dungeon.isLoading()) {
			Actor.add(actor);
		}
	}

	public void activateScripts() {
		for(ScriptedActor scriptedActor:scripts) {
			Actor.add(scriptedActor);
			scriptedActor.activate();
		}
	}

	// caveman: per-frame tick for level scripts. called from GameScene.update every frame.
	// unlike act() (turn-based, stalls when hero idle), this runs in real time.
	public void onStep() {
		for(ScriptedActor scriptedActor:scripts) {
			scriptedActor.onStep();
		}
	}

	public boolean getProperty(String key, boolean defVal) {
		return defVal;
	}

	public float getProperty(String key, float defVal) {
		return defVal;
	}

	@LuaInterface
	public String getProperty(String key, String defVal) {
		return defVal;
	}

	public String getTilesetForLayer(LayerId layerId) {
		return getProperty("tiles_"+layerId.name().toLowerCase(), getTilesTex());
	}

	public boolean hasTilesetForLayer(LayerId layerId) {
		return !getProperty("tiles_"+layerId.name().toLowerCase(), "").isEmpty();
	}

	public Mob[] getCopyOfMobsArray() {
		return mobs.toArray(new Mob[0]);
	}

	public int countMobsOfKind(String kind) {
		int ret = 0;
		for(Mob mob: mobs) {
			if(mob.getEntityKind().equals(kind)) {
				ret++;
			}
		}
		return ret;
	}

	@LuaInterface
	public boolean isCellVisited(int cell) {
		if(cellValid(cell)) {
			return visited[cell];
		}

		return false;
	}

	@LuaInterface
	public boolean isCellMapped(int cell) {
		if(cellValid(cell)) {
			return mapped[cell];
		}

		return false;
	}

	@LuaInterface
	public int getNearestVisibleHeapPosition(int cell) {
		return getNearestTerrain(cell, (level, cell1) -> level.fieldOfView[cell1] && (level.getHeap(cell1)!=null));
	}

	@LuaInterface
	public int getNearestVisibleLevelObject(int cell) {
		return getNearestTerrain(cell,
				(level, cell1) -> {
					if(!level.fieldOfView[cell1]) {
						return false;
					}
					LevelObject lo = level.getTopLevelObject(cell);
					return (lo!=null && lo.secret());
				});
	}

	@LuaInterface
	public int getNearestLevelObject(int cell, String kind) {
		return getNearestTerrain(cell, (level, cell1) -> {
			final LevelObject levelObject = level.getTopLevelObject(cell1);
			return (levelObject !=null && levelObject.getEntityKind().equals(kind) );
		});
	}

	@LuaInterface
	public int getRandomLevelObjectPosition(String kind) {
		val objects = getAllLevelObjects();
		List<Integer> candidates = new ArrayList<>();

		for (val object : objects) {
			if(object.getEntityKind().equals(kind)) {
				candidates.add(object.getPos());
			}
		}

		Integer ret = Random.element(candidates);
		if(ret == null) {
			ret = Level.INVALID_CELL;
		}

		return ret;
	}

	@LuaInterface
	public int getRandomVisibleCell() {
		return getRandomTerrain((level, cell) -> level.fieldOfView[cell]);
	}

	@LuaInterface
	public boolean isPlainTile(int cell) {
		return true;
	}

	@LuaInterface
	public boolean isPassable(int cell) {
		return passable[cell];
	}

	@LuaInterface
	public int objectsKind() {
		return DungeonGenerator.getLevelProperty(levelId, "objectsKind", _objectsKind);
	}

	@LuaInterface
	public Blob getBlobByName(String kind) {
		for(Blob blob : blobs.values()) {
			if(blob.getEntityKind().equals(kind)) {
				return blob;
			}
		}
		return null;
	}

	public boolean cellClicked(int cell) {
		for(var actor: scripts){
			if(actor.cellClicked(cell)) {
				return true;
			}
		}
		return false;
	}

	public void blobPut(String kind, Blob blob) {
		Actor.add(blob);
		blobs.put(kind, blob);
	}

	@LuaInterface
	public Blob blobAt(String kind) {
		return blobs.get(kind);
	}
}
