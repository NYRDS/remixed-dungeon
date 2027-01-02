--
-- User: mike
-- Date: 07.11.2017
-- Time: 0:13
-- This file is part of Remixed Pixel Dungeon.
--

local json = require("scripts/lib/json")

-- json.encode({}) yields "[]" (an ARRAY), and the java side rejects a non-object
-- entity desc ("Not an object: []"). An empty lua table must fall back to a
-- dummy-object desc, same as nil.
local function entityDesc(desc)
    if desc == nil or (type(desc) == "table" and next(desc) == nil) then
        return json.encode({_ = ""})
    end
    return json.encode(desc)
end

local GLog  = luajava.bindClass("com.watabou.pixeldungeon.utils.GLog")

-- save-data codec (bd v6cc): fast java serializer in the luaj fork
-- (LuaUtils delegates to org.luaj.vm2.LuaTableIO). saveDecode falls back to
-- serpent for strings written before the swap - old saves must load forever.
local LuaUtils = luajava.bindClass("com.nyrds.lua.LuaUtils")
local serpent = require("scripts/lib/serpent")

local function saveEncode(data)
    return LuaUtils:tableEncode(data)
end

local function saveDecode(str)
    local data = LuaUtils:tableDecode(str)
    if data then
        return data
    end
    local _, loaded = serpent.load(str)
    return loaded
end


local RemixedDungeon = luajava.bindClass("com.nyrds.platform.game.RemixedDungeon")

local GameLoop = luajava.bindClass("com.nyrds.pixeldungeon.game.GameLoop")

local DungeonGenerator = luajava.bindClass("com.nyrds.pixeldungeon.utils.DungeonGenerator")
local PathFinder       = luajava.bindClass("com.watabou.utils.PathFinder")

local Sample           = luajava.bindClass("com.nyrds.platform.audio.Sample")
local Music            = luajava.bindClass("com.nyrds.platform.audio.MusicManager")
local StringsManager   = luajava.bindClass("com.nyrds.platform.util.StringsManager")
local Nlg               = luajava.bindClass("com.watabou.pixeldungeon.utils.Nlg")
local CharUtils        = luajava.bindClass("com.watabou.pixeldungeon.actors.CharUtils")
local ModQuirks        = luajava.bindClass("com.nyrds.pixeldungeon.game.ModQuirks")
local Util             = luajava.bindClass("com.nyrds.util.Util")
local ModdingBase      = luajava.bindClass("com.nyrds.util.ModdingBase")
local CommonActions    = luajava.bindClass("com.nyrds.pixeldungeon.mechanics.CommonActions")
local PetInventoryManager = luajava.bindClass("com.nyrds.pixeldungeon.mechanics.PetInventoryManager")
local SpellHelper        = luajava.bindClass("com.nyrds.pixeldungeon.mechanics.spells.SpellHelper")
local Logbook            = luajava.bindClass("com.watabou.pixeldungeon.Logbook")
local Library            = luajava.bindClass("com.nyrds.pixeldungeon.items.common.Library")
local WndBag            = luajava.bindClass("com.watabou.pixeldungeon.windows.WndBag")
local BackpackMode     = WndBag.Mode
local Treasury         = luajava.bindClass("com.nyrds.pixeldungeon.items.Treasury")

local Buffs  = {
    Buff         = luajava.bindClass("com.watabou.pixeldungeon.actors.buffs.Buff"),
    Stun        = "Stun",
    Roots        = "Roots",
    Paralysis    = "Paralysis",
    Vertigo      = "Vertigo",
    Invisibility = "Invisibility",
    Levitation   = "Levitation",
    Hunger       = "Hunger",
    Poison       = "Poison",
    Frost        = "Frost",
    Burning      = "Burning",
    Light        = "Light",
    Cripple      = "Cripple",
    Charm        = "Charm",
    Blessed      = "Blessed",
    MindVision   = "MindVision",
    Necrotism    = "Necrotism",
    RageBuff     = "RageBuff",
    Terror       = "Terror",
    Amok         = "Amok",
    Awareness    = "Awareness",
    Barkskin     = "Barkskin",
    Sleep        = "Sleep",
    Slow         = "Slow",
    Weakness     = "Weakness",
    Blindness    = "Blindness",
    Bleeding     = "Bleeding",
    Shadows      = "Shadows",
    Ooze         = "Ooze",
    Combo        = "Combo",
    Speed        = "Speed",
    Fury         = "Fury",
    SnipersMark  = "SnipersMark",
    Regeneration = "Regeneration",
    CandleOfMindVisionBuff = "CandleOfMindVisionBuff"
}

-- blob kinds are string keys now (ScriptBlob + BlobFactory); the table keeps
-- the mod-facing RPD.Blobs.<Kind> shape - Blob.seed takes the kind string
local Blobs = {
    Blob = luajava.bindClass("com.watabou.pixeldungeon.actors.blobs.Blob"),
    Fire = "Fire",
    Foliage = "Foliage",
    ConfusionGas = "ConfusionGas",
    LiquidFlame = "LiquidFlame",
    ParalyticGas = "ParalyticGas",
    Darkness = "Darkness",
    Web = "Web",
    ToxicGas = "ToxicGas",
    MiasmaGas = "MiasmaGas",
    Regrowth = "Regrowth",
    WellWater = "WellWater",
    WaterOfHealth = "WaterOfHealth",
    WaterOfTransmutation = "WaterOfTransmutation",
    WaterOfAwareness = "WaterOfAwareness",
    Alchemy = "Alchemy"
}

local PseudoBlobs = {
    Freezing = luajava.bindClass("com.watabou.pixeldungeon.actors.blobs.Freezing")
}

local Ballistica = luajava.bindClass("com.watabou.pixeldungeon.mechanics.Ballistica")
local ShadowCaster = luajava.bindClass("com.watabou.pixeldungeon.mechanics.ShadowCaster")
local Challenges = luajava.bindClass("com.watabou.pixeldungeon.Challenges")

local actions = {
    eat = "Food_ACEat",
    light = "Torch_ACLight",
    apply = "Weightstone_ACApply",
    mine = "Pickaxe_ACMine",
    plant = "Plant_ACPlant",
    reforge = "ShortSword_ACReforge",
    zap = "Wand_ACZap",
    read = "Scroll_ACRead",
    drink = "Drink_ACDrink",
    equip ="EquipableItem_ACEquip",
    throw ="Item_ACThrow",
    drop ="Item_ACDrop",
    ch_steal = "CharAction_Steal",
    ch_taunt = "CharAction_Taunt",
    ch_push = "CharAction_Push",
    ch_order = "CharAction_Order",
    ch_hit = "CharAction_Hit"
}

local Bundle           = "com.watabou.utils.Bundle"

local Objects = {
    Ui = {
        WndMessage     = "com.watabou.pixeldungeon.windows.WndMessage",
        WndStory       = "com.watabou.pixeldungeon.windows.WndStory",
        WndQuest       = "com.watabou.pixeldungeon.windows.WndQuest",
        WndOptionsLua  = "com.nyrds.pixeldungeon.windows.WndOptionsLua",
        WndBag         = "com.watabou.pixeldungeon.windows.WndBag",
        WndLibrary     = "com.nyrds.pixeldungeon.windows.WndLibrary",
        LuaWndBagListener = "com.nyrds.pixeldungeon.windows.LuaWndBagListener",
        Image          = "com.watabou.noosa.Image",
        Banner         = "com.watabou.pixeldungeon.ui.Banner"
    },

    Actors = {
        ScriptedActor = "com.nyrds.pixeldungeon.mechanics.actors.ScriptedActor"
    },

    Actions = {
        UseSpell = "com.nyrds.pixeldungeon.ml.actions.UseSpell"
    },
}

local GameScene = luajava.bindClass("com.watabou.pixeldungeon.scenes.GameScene")
local Dungeon   = luajava.bindClass("com.watabou.pixeldungeon.Dungeon")
local Camera    = luajava.bindClass("com.watabou.noosa.Camera")

local MobAi = luajava.bindClass("com.nyrds.pixeldungeon.ai.MobAi")
local MobItemAi = luajava.bindClass("com.nyrds.pixeldungeon.ai.MobItemAi")
local BuffFactory = luajava.bindClass("com.nyrds.pixeldungeon.mechanics.buffs.BuffFactory")

local Fraction = luajava.bindClass("com.watabou.pixeldungeon.actors.mobs.Fraction")

local Position = "com.nyrds.pixeldungeon.utils.Position"

local CharsList = luajava.newInstance("com.nyrds.pixeldungeon.utils.CharsList")


local ItemFactory     = luajava.bindClass("com.nyrds.pixeldungeon.items.common.ItemFactory")
local ScriptedWindow  = luajava.bindClass("com.nyrds.pixeldungeon.windows.ScriptedWindow")

-- data wands (java classes deleted): the infinite-use mob helpers come from
-- the Wand framework via ItemFactory kinds. Construction is lazy - eager
-- wand scripts-loading wedges the boot-time require (commonClasses loads
-- before the game exists).
local Wands = {}
setmetatable(Wands, {
    __index = function(t, k)
        local map = { wandOfBlink = "WandOfBlink",
                      wandOfTelekinesis = "WandOfTelekinesis",
                      wandOfFirebolt = "WandOfFirebolt" }
        local kind = map[k]
        if kind == nil then return nil end
        -- sandbox static dispatch needs the colon form: dot-call shifts args
        -- and dies "userdata expected, got string"
        local w = ItemFactory:itemByName(kind)
        rawset(t, k, w)
        return w
    end,
})
local MobFactory      = luajava.bindClass("com.nyrds.pixeldungeon.mobs.common.MobFactory")
local EffectsFactory  = luajava.bindClass("com.nyrds.pixeldungeon.effects.EffectsFactory")
local LevelObjectsFactory  = luajava.bindClass("com.nyrds.pixeldungeon.levels.objects.LevelObjectsFactory")
local SpellFactory = luajava.bindClass("com.nyrds.pixeldungeon.mechanics.spells.SpellFactory")
local MobSpawner = luajava.bindClass("com.nyrds.pixeldungeon.mobs.common.MobSpawner")

local Effects = luajava.bindClass("com.watabou.pixeldungeon.effects.Effects")

local Tweeners = {
    PosTweener  = luajava.bindClass("com.watabou.noosa.tweeners.PosTweener"),
    JumpTweener = luajava.bindClass("com.watabou.noosa.tweeners.JumpTweener"),
    AlphaTweener = luajava.bindClass("com.watabou.noosa.tweeners.AlphaTweener")
}

local Sfx = {
    CellEmitter = luajava.bindClass("com.watabou.pixeldungeon.effects.CellEmitter"),
    BlobEmitter = luajava.bindClass("com.watabou.pixeldungeon.effects.BlobEmitter"),
    Emitter = luajava.bindClass("com.watabou.noosa.particles.Emitter"),
    FlameParticle = luajava.bindClass("com.watabou.pixeldungeon.effects.particles.FlameParticle"),
    SnowParticle = luajava.bindClass("com.watabou.pixeldungeon.effects.particles.SnowParticle"),
    ShaftParticle = luajava.bindClass("com.watabou.pixeldungeon.effects.particles.ShaftParticle"),
    Speck = luajava.bindClass("com.watabou.pixeldungeon.effects.Speck"),
    ShadowParticle = luajava.bindClass("com.watabou.pixeldungeon.effects.particles.ShadowParticle"),
    SpellSprite = luajava.bindClass("com.watabou.pixeldungeon.effects.SpellSprite"),
    DarknessParticle = luajava.bindClass("com.watabou.pixeldungeon.effects.particles.DarknessParticle"),
    EarthParticle = luajava.bindClass("com.watabou.pixeldungeon.effects.particles.EarthParticle"),
    EnergyParticle = luajava.bindClass("com.watabou.pixeldungeon.effects.particles.EnergyParticle"),
    FlowParticle = luajava.bindClass("com.watabou.pixeldungeon.effects.particles.FlowParticle"),
    LeafParticle = luajava.bindClass("com.watabou.pixeldungeon.effects.particles.LeafParticle"),
    PoisonParticle = luajava.bindClass("com.watabou.pixeldungeon.effects.particles.PoisonParticle"),
    PurpleParticle = luajava.bindClass("com.watabou.pixeldungeon.effects.particles.PurpleParticle"),
    SparkParticle = luajava.bindClass("com.watabou.pixeldungeon.effects.particles.SparkParticle"),
    WebParticle = luajava.bindClass("com.watabou.pixeldungeon.effects.particles.WebParticle"),
    WindParticle = luajava.bindClass("com.watabou.pixeldungeon.effects.particles.WindParticle"),
    WoolParticle = luajava.bindClass("com.watabou.pixeldungeon.effects.particles.WoolParticle"),
    BloodParticle = luajava.bindClass("com.watabou.pixeldungeon.effects.particles.BloodParticle"),
    ElmoParticle = luajava.bindClass("com.watabou.pixeldungeon.effects.particles.ElmoParticle"),
    MagicMissile = luajava.bindClass("com.watabou.pixeldungeon.effects.MagicMissile"),
    SpellSprite = luajava.bindClass("com.watabou.pixeldungeon.effects.SpellSprite"),
    DeathStroke= luajava.bindClass("com.nyrds.pixeldungeon.effects.DeathStroke"),
    Wound = luajava.bindClass("com.watabou.pixeldungeon.effects.Wound"),
    Splash = luajava.bindClass("com.watabou.pixeldungeon.effects.Splash"),
    Flare = luajava.bindClass("com.watabou.pixeldungeon.effects.Flare"), -- Roar.lua static attach; keep even though scroll reads use Scroll:showFlare
    HighlightCell = luajava.bindClass("com.watabou.pixeldungeon.effects.HighlightCell")
}

local CharSprite      = luajava.bindClass("com.watabou.pixeldungeon.sprites.CharSprite")
local Facilitations   = luajava.bindClass("com.watabou.pixeldungeon.Facilitations")
local Accessory       = luajava.bindClass("com.nyrds.pixeldungeon.items.accessories.Accessory")
local GameControl     = luajava.bindClass("com.nyrds.pixeldungeon.utils.GameControl")
local AlchemyPot      = luajava.bindClass("com.watabou.pixeldungeon.levels.features.AlchemyPot")
local Badges = luajava.bindClass("com.watabou.pixeldungeon.Badges")
local ItemUtils = luajava.bindClass("com.nyrds.pixeldungeon.items.ItemUtils")
local MasteryItem = luajava.bindClass("com.nyrds.pixeldungeon.items.common.MasteryItem")
local Statistics = luajava.bindClass("com.watabou.pixeldungeon.Statistics")
local Random = luajava.bindClass("com.watabou.utils.Random")
local TerrainFlags = luajava.bindClass("com.watabou.pixeldungeon.levels.TerrainFlags")
local LevelTools = luajava.bindClass("com.nyrds.pixeldungeon.levels.LevelTools")
local Sokoban = luajava.bindClass("com.watabou.pixeldungeon.levels.sokoban.SokobanFacade")
local TaskEngine = luajava.bindClass("com.nyrds.lua.LuaTaskEngine") -- bd 7i0q: long-task worker engine
local Wand = luajava.bindClass("com.watabou.pixeldungeon.items.EquipableItem") -- Wand folded into EquipableItem
local ChaosCommon = luajava.bindClass("com.nyrds.pixeldungeon.items.chaos.ChaosCommon")
local Char = luajava.bindClass("com.watabou.pixeldungeon.actors.Char")
local Utils = luajava.bindClass("com.watabou.pixeldungeon.utils.Utils")
local ResultDescriptions = luajava.bindClass("com.watabou.pixeldungeon.ResultDescriptions")
local ResultReason = luajava.bindClass("com.watabou.pixeldungeon.ResultDescriptions$Reason")
local Electricity = luajava.bindClass("com.watabou.pixeldungeon.levels.traps.Electricity")
local Lightning = luajava.bindClass("com.watabou.pixeldungeon.effects.Lightning")
local ArmorGlyph = luajava.bindClass("com.watabou.pixeldungeon.items.armor.Glyph")
local Enchantment = luajava.bindClass("com.watabou.pixeldungeon.items.weapon.Enchantment")

local RPD = {
    RemixedDungeon = RemixedDungeon,
    GameLoop = GameLoop,
    GameScene = GameScene,
    Dungeon = Dungeon,
    DungeonGenerator = DungeonGenerator,
    PathFinder = PathFinder,
    CharSprite = CharSprite,
    Facilitations = Facilitations,
    Wand = Wand,
    -- ScrollOfMagicMapping java class removed (data scroll batch); the
    -- discover sparkle lives on the Scroll framework now. Old callers used
    -- RPD.ScrollOfMagicMapping:discover(cell) - RPD.Scroll:discoverStatic(cell)
    -- is the replacement.
    -- Scroll folded into Item root (scroll family); statics live on Item
    Scroll = luajava.bindClass("com.watabou.pixeldungeon.items.Item"),
    Accessory = Accessory,
    GameControl = GameControl,
    AlchemyPot = AlchemyPot,
    Badges = Badges,
    Accessory = luajava.bindClass("com.nyrds.pixeldungeon.items.accessories.Accessory"),
    Statistics = Statistics,
    Random = Random,
    TerrainFlags = TerrainFlags,
    Effects = Effects,
    ItemUtils = ItemUtils,
    MasteryItem = MasteryItem,
    -- NB: never eagerly bind item classes whose static init CONSTRUCTS items
    -- (e.g. PotionOfHealing builds pseudoPotion): boot-time bindClass runs
    -- their clinit before the item status handlers exist and NPEs the title.
    Devour = luajava.bindClass("com.nyrds.pixeldungeon.effects.Devour"),
    DungeonTilemap = luajava.bindClass("com.watabou.pixeldungeon.DungeonTilemap"),
    ModdingMode = luajava.bindClass("com.nyrds.util.ModdingMode"),
    ModQuirks = ModQuirks,
    Util = Util,
    ModdingBase = ModdingBase,
    CommonActions = CommonActions,
    PetInventoryManager = PetInventoryManager,
    WndBag = WndBag,
    BackpackMode = BackpackMode,
    SpellFactory = SpellFactory,
    SpellHelper = SpellHelper,
    Logbook = Logbook,
    Library = Library,
    CharsList = CharsList,
    CharUtils = CharUtils,
    MobSpawner = MobSpawner,
    LevelTools = LevelTools,
    -- Sokoban generator facade (heavy solver/generator in java; scripts/lib/sokoban.lua wraps it)
    Sokoban = Sokoban,
    -- level kind-script painters (scripts/levels/<Kind>.lua)
    Painter = luajava.bindClass("com.watabou.pixeldungeon.levels.painters.Painter"),
    -- quest trySpawn relay for level kind scripts (was java-side only; the
    -- levels fold moved the spawn calls into scripts/levels/<Kind>.lua)
    QuestBridge = luajava.bindClass("com.watabou.pixeldungeon.QuestBridge"),
    SimpleWand = Wand,
    ChaosCommon = ChaosCommon,
    StringsManager = StringsManager,
    Char = Char,
    -- RPD.Utils is LuaUtils; java watabou Utils rides under JavaUtils
    JavaUtils = Utils,
    Nlg = Nlg,
    ResultDescriptions = ResultDescriptions,
    ResultReason = ResultReason,
    Electricity = Electricity,
    Lightning = Lightning,
    ScriptBlob = luajava.bindClass("com.watabou.pixeldungeon.actors.blobs.ScriptBlob"),
    Glyph = ArmorGlyph,
    Enchantment = Enchantment,
    Utils = luajava.bindClass("com.nyrds.lua.LuaUtils"),
    saveEncode = saveEncode,
    saveDecode = saveDecode,
    QuickSlot = luajava.bindClass("com.watabou.pixeldungeon.ui.QuickSlot"),
    BackpackMode = BackpackMode,
    Treasury = Treasury,

    System = {
        Input = luajava.bindClass("com.nyrds.platform.app.Input")
    },

    Slots = {
        none         = "NONE",
        weapon       = "WEAPON",
        armor        = "ARMOR",
        leftHand     = "LEFT_HAND",
        artifact     = "ARTIFACT",
        leftArtifact = "LEFT_ARTIFACT"
    },

    SystemTime = luajava.bindClass("com.watabou.utils.SystemTime"),
    TaskEngine = TaskEngine,
    Terrain = luajava.bindClass("com.watabou.pixeldungeon.levels.Terrain"),
    Actor = luajava.bindClass("com.watabou.pixeldungeon.actors.Actor"),
    MobFactory = MobFactory,
    ItemFactory = ItemFactory,
    LevelObjectsFactory = LevelObjectsFactory,
    EffectsFactory = EffectsFactory,
    -- the alchemy model moved to lua (scripts/lib/alchemy.lua); the mod
    -- surface (registerRecipeFromLua etc.) keeps its name
    AlchemyRecipes = require "scripts/lib/alchemy",
    Journal = luajava.bindClass("com.watabou.pixeldungeon.Journal"),
    Slot = luajava.bindClass("com.watabou.pixeldungeon.actors.hero.Belongings$Slot"),
    Chasm = luajava.bindClass("com.watabou.pixeldungeon.levels.features.Chasm"),
    TrapHelper = luajava.bindClass("com.watabou.pixeldungeon.levels.traps.TrapHelper"),
    CellInfoHelper = luajava.bindClass("com.watabou.pixeldungeon.levels.CellInfoHelper"),
    BadgeHelper = luajava.bindClass("com.watabou.pixeldungeon.effects.BadgeHelper"),
    ItemSprite  = luajava.bindClass("com.watabou.pixeldungeon.sprites.ItemSprite"),
    WndHelper   = luajava.bindClass("com.nyrds.pixeldungeon.windows.WndHelper"),

    ResurrectHelper = luajava.bindClass("com.watabou.pixeldungeon.windows.ResurrectHelper"),
    PortalHelper = luajava.bindClass("com.nyrds.pixeldungeon.windows.PortalHelper"),
    TradeHelper = luajava.bindClass("com.nyrds.pixeldungeon.items.TradeHelper"),
    Icons = luajava.bindClass("com.watabou.pixeldungeon.ui.Icons"),
    Mob   = luajava.bindClass("com.watabou.pixeldungeon.actors.mobs.Mob"),
    Heap  = luajava.bindClass("com.watabou.pixeldungeon.items.Heap"),
    -- classes behind migrated misc item kinds
    AmuletScene  = luajava.bindClass("com.watabou.pixeldungeon.scenes.AmuletScene"),
    -- ClassArmor folded into EquipableItem (armor family); the old name
    -- stays for script/mod compat (ArmorKit static upgrade lives there)
    ClassArmor   = luajava.bindClass("com.watabou.pixeldungeon.items.EquipableItem"),

    Ballistica = Ballistica,
    ShadowCaster = ShadowCaster,
    Level = luajava.bindClass("com.watabou.pixeldungeon.levels.Level"),
    Challenges = Challenges,

    GLog = GLog,
    MobAi = MobAi,
    MobItemAi = MobItemAi,
    BuffFactory = BuffFactory,
    Fraction = Fraction,

    Buffs = Buffs,
    BuffIndicator = luajava.bindClass("com.watabou.pixeldungeon.ui.BuffIndicator"),


    Actions = actions,

    Blobs = Blobs,
    PseudoBlobs = PseudoBlobs,

    Tweeners = Tweeners,

    Sfx = Sfx,

    Objects = Objects,

    Wands = Wands,

    new = function(class, ...)
        return luajava.newInstance(class, ...)
    end,

    affectBuff = function (chr, buffClass, duration)
        return Buffs.Buff:affect(chr, buffClass, duration)
    end,

    permanentBuff = function (chr, buffClass)
        return Buffs.Buff:permanent(chr, buffClass)
    end,

    removeBuff = function (chr, buffClass)
        Buffs.Buff:detach(chr, buffClass)
    end,

    placePseudoBlob = function (blobClass, cell)
        blobClass:affect(cell)
    end,

    ---@param cell number
    ---@param amount number
    placeBlob = function (blobClass, cell, amount, level)
        level = level or Dungeon.level

        if not Dungeon.level then
            Blobs.Blob:seed(level, cell, amount, blobClass )
        else
            GameScene:add( Blobs.Blob:seed(level, cell, amount, blobClass ) )
        end
    end,

    playSound = function(sound)
        Sample.INSTANCE:play(sound)
    end,

    playMusic = function(music, looped)
        Music.INSTANCE:play(music, looped)
    end,

    stopMusic = function()
        Music.INSTANCE:stop()
    end,

    textById = function(id)
        return StringsManager:maybeId(id)
    end,

    glog = function (text,...)
        GLog:i(tostring(text),{...})
    end,

    glogw = function (text,...)
        GLog:w(tostring(text),{...})
    end,

    glogp = function (text,...)
        GLog:p(tostring(text),{...})
    end,

    glogn = function (text,...)
        GLog:n(tostring(text),{...})
    end,

    -- run a long pure-compute lua job on the worker engine (own bare lua
    -- engine + daemon thread; bd 7i0q). The GAME path never leaves this
    -- engine - use it only for state-isolated work that shares nothing with
    -- game lua (sunfish search, heavy generation math), never for anything
    -- touching RPD/Dungeon.
    --   runTask(module, entryFn, args, callback)
    -- module: dotted module path, loaded BY the worker engine via require;
    --   the module must return a table holding entryFn.
    -- args: plain data only (nil/boolean/number/string/table; no functions,
    --   no cycles) - rebuilt engine-side, nothing game-linked crosses over.
    -- callback: called on the game thread with one table:
    --   { ok = true, result = <plain data returned by entryFn> } or
    --   { ok = false, error = "<lua error + traceback>" }.
    -- returns a task id (logging only). On html (no threads) the task runs
    -- inline and the callback fires before runTask returns.
    runTask = function(module, entryFn, args, callback)
        -- caveman: colon-call - bound-class statics dispatch through the
        -- receiver slot in this luaj fork (dot-call shifts every arg by one)
        return TaskEngine:run(module, entryFn, args, callback)
    end,

    debug = function (text,...)
        GLog:toFile(tostring(text),{...})
        --GLog:n(tostring(text),{...})
    end,

    getXy = function (chr)
        local pos = chr:getPos()
        return {Dungeon.level:cellX(pos),Dungeon.level:cellY(pos)}
    end,

    setAi = function(mob, state)
        mob:setState(MobAi:getStateByTag(state))
    end,

    blinkTo = function(mob, target)
        Wands.wandOfBlink:mobWandUse(mob, target)
    end,

    teleportTo = function(levelId, x, y)
        local position = luajava.newInstance(Position,levelId, x, y)
        Dungeon.hero:teleportTo(position)
    end,

    newPosition = function(levelId, x, y)
        return luajava.newInstance(Position, levelId, x, y)
    end,

    ---@param handler function
    chooseOption = function(handler, title, text, ...)
        assert(type(handler)=='function', "chooseOption handler must be a function")

        local wnd = luajava.newInstance(Objects.Ui.WndOptionsLua, handler, title, text, {...})
        GameScene:show(wnd)
    end,

    showStoryWindow = function(story_id)
        local wnd = luajava.newInstance(Objects.Ui.WndStory,story_id)
        GameScene:show(wnd)
    end,

    -- the shop options dialog is a scripted window now (windows r2 s6) -
    -- the java WndShopOptions class died, the buy/sell flows live there
    showTradeWindow = function(shopkeeper,client)
        ScriptedWindow:show("wndShopOptions", shopkeeper, client)
    end,

    showBuyWindow = function(shopkeeper,client)
        ScriptedWindow:showMethod("wndShopOptions", "showBuyWnd", shopkeeper, client)
    end,

    showSellWindow = function(shopkeeper,client)
        ScriptedWindow:showMethod("wndShopOptions", "showSellWnd", shopkeeper, client)
    end,

    showQuestWindow = function(chr, text_id)
        local text = StringsManager:maybeId(text_id)
        local wnd = luajava.newInstance(Objects.Ui.WndQuest,chr,text)
        --chr:say(text)
        GameScene:show(wnd)
    end,

    zapEffect = function (from, to, zapEffect)
        GameScene:zapEffect(from, to, zapEffect)
    end,

    topEffect = function(cell,effectName)
        return GameScene:clipEffect(cell,1,effectName)
    end,

    objectEffect = function(cell,effectName)
        return GameScene:clipEffect(cell,2,effectName)
    end,

    bottomEffect = function(cell,effectName)
        return GameScene:clipEffect(cell,0,effectName)
    end,

    speckEffectFactory = function (particleType, evolutionType)
        return Sfx.Speck:factory(particleType, evolutionType)
    end,

    pourSpeck = function (emitter, factory, interval)
        emitter:pour(factory, interval)
        emitter.autoKill = false
    end,

    attachMoveTweener = function(img,dx,dy,time)
        Tweeners.PosTweener:attachTo(img,dx,dy,time)
    end,

    attachJumpTweener = function(chr, target, height, time)
        Tweeners.JumpTweener:attachTo(chr:getSprite(), target, height, time)
    end,

    carcass = function(mobClass)
        local mob = MobFactory:createMob(mobClass, entityDesc(nil))
        return mob:carcass()
    end,

    item = function(itemClass, quantity)
        quantity = quantity or 1
        local item = ItemFactory:itemByName(itemClass)
        item:quantity(quantity)
        return Treasury:get():check(item)
    end,

    createItem = function(itemClass, itemDesc)
        local item = ItemFactory:createItem(itemClass, entityDesc(itemDesc))
        assert(item, "can't create item "..itemClass)
        return Treasury:get():check(item)
    end,

    removeAllItems = function(chr)
        local items = { "weapon", "armor", "leftHand", "ring1", "ring2" }
        local belongings = chr:getBelongings()

        for _, slot in pairs(items) do
            local item = belongings[slot]
            item:removeItemFrom(chr)
        end

        local itemsToRemove = {}

        for i = 0, belongings.backpack.items:size()-1 do
            table.insert(itemsToRemove,belongings.backpack.items:get(i))
        end

        for _,item in pairs(itemsToRemove) do
            item:removeItemFrom(chr)
        end
    end,

    spawnMob = function(mobClass, cell, mobDesc)
        -- an empty lua table encodes to "[]" and createMob needs an object
        if mobDesc ~= nil and next(mobDesc) == nil then
            mobDesc = nil
        end
        local mob = MobFactory:createMob(mobClass, entityDesc(mobDesc))
        mob:setPos(cell)
        assert(mob, "can't spawn mob "..mobClass)
        Dungeon.level:spawnMob(mob)
        return mob
    end,

    levelObject = function(objectClass, cell)
        local object = LevelObjectsFactory:objectByName(objectClass)
        assert(object, "can't create object "..objectClass)
        object:setPos(cell)
        Dungeon.level:addLevelObject(object)
        return object
    end,

    createLevelObject = function(desc, cell)
        local level = Dungeon.level

        if not level:cellValid(cell) then
            local error_msg = "Trying to create %s on invalid cell %d"
            GLog:toFile(error_msg,{desc, cell})
            GLog:n(error_msg,{desc, cell})

            return nil
        end

        desc.x = Dungeon.level:cellX(cell)
        desc.y = Dungeon.level:cellY(cell)

        local object = LevelObjectsFactory:createObject(Dungeon.level, json.encode(desc))

        Dungeon.level:addLevelObject(object)
        return object
    end,

    forCellsAround = function(cell, action)
        local level = Dungeon.level

        local x = level:cellX(cell)
        local y = level:cellY(cell)

        -- border cells are real map cells: the 2D cellValid() drops the whole
        -- outer ring, which made edge gold veins unmineable (beta.13 report)
        for i = x - 1, x + 1 do
            for j = y - 1, y + 1 do
                if (i~=x or j~=y) and i >= 0 and j >= 0
                    and i < level:getWidth() and j < level:getHeight() then
                    action(level:cell(i,j))
                end
            end
        end
    end,

    forEachCellOnRay = function(from,to,magic,hitChars,hitObjects, action )
        GLog:i(tostring(from) .." " ..tostring(to).." "..tostring(magic).." "..tostring(hitChars).." "..tostring(hitObjects).." "..tostring(action),{""})
        local tgt = Ballistica:cast(from, to, magic, hitChars, hitObjects)

        for i=2, Ballistica.trace.length do
            local cell = Ballistica.trace[i]
            action(cell)
            if cell == tgt then
                break
            end
        end

        return tgt
    end,

    shakeCamera = function(time, power)
        Camera.main:shake(time, power)
    end,

    checkBadge = function(badgeName)
        return Badges:isUnlocked(Badges.Badge:valueOf(badgeName))
    end,

    packEntity = function(entity)
        local bundle = luajava.newInstance(Bundle)
        bundle:putEntity("entity",entity)
        return bundle:serialize()
    end,

    unpackEntity = function(str)
        return luajava.newInstance(Bundle,str):get("entity")
    end,

    toLua = function(entity)
        local bundle = luajava.newInstance(Bundle)
        bundle:putEntity("entity",entity)
        return json.decode(bundle:serialize())["entity"]
    end,

    fromLua = function(entityDesc)
        local jsonDesc = json.encode({entity = entityDesc})
        return luajava.newInstance(Bundle, jsonDesc):get("entity")
    end,

    statusLabel = function(target, key)
        if target == nil then
            return StringsManager:maybeId(key)
        end
        return Nlg:statusLabel(key, target:getGender())
    end,

    format = function(fmt, ...)
        local args, order = {...}, {}

        fmt = StringsManager:maybeId(fmt)

        -- a slot template ({0}, {1:obj}, {0:#Family}) is rendered by the java
        -- side only: it knows the name forms of entities and the plural
        -- families, so hand the arguments over untouched
        if fmt:find("{%d+") then
            local n = select("#", ...)
            if n == 0 then return Nlg:lua0(fmt)
            elseif n == 1 then return Nlg:lua1(fmt, ...)
            elseif n == 2 then return Nlg:lua2(fmt, ...)
            elseif n == 3 then return Nlg:lua3(fmt, ...)
            else return Nlg:lua4(fmt, select(1, 4, ...)) end
        end

        -- undo StringsManager auto-quote wrapping of printf specs (3af2952a1):
        -- quoted "%1$d" specs and the %"% d"-style artifacts the quoting regex
        -- leaves when it crosses a literal %% pair (shields.lua invalid option '%"')
        fmt = fmt:gsub('"(%%[%d%$]*[-+ #0%d.,()]*[doxXfFeEgGaA])"', '%1')

        fmt = fmt:gsub('%%(%d+)%$', function(i)
            table.insert(order, args[tonumber(i)])
            return '%'
        end)


        if #order > 0 then
            return string.format(fmt, table.unpack(order))
        else
            return string.format(fmt, table.unpack(args))
        end
    end,

    join = function(items, sep)
        local out = ""
        for i, item in ipairs(items) do
            if i > 1 then
                out = Nlg:lua2("{0}{1}", out, sep)
            end
            out = Nlg:lua2("{0}{1}", out, item)
        end
        return out
    end,

    lua2json = function(entity)
        return json.encode({data = entity})
    end,

    oneOf = function(items)
        local randomIndex = math.random(#items)
        return items[randomIndex]
    end
}

RPD.creteItem = RPD.createItem -- for old Epic

return RPD





