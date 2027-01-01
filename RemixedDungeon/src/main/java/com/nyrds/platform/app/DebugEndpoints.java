package com.nyrds.platform.app;

import com.nyrds.lua.LuaEngine;
import com.nyrds.pixeldungeon.ai.MobAi;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.items.TradeHelper;
import com.nyrds.pixeldungeon.items.common.AlchemyBridge;
import com.nyrds.pixeldungeon.items.common.ItemFactory;
import com.nyrds.pixeldungeon.items.common.Library;
import com.nyrds.pixeldungeon.levels.objects.LevelObjectsFactory;
import com.nyrds.pixeldungeon.levels.objects.Trap;
import com.nyrds.pixeldungeon.mechanics.PetInventoryManager;
import com.nyrds.pixeldungeon.mechanics.spells.Spell;
import com.nyrds.pixeldungeon.mechanics.spells.SpellFactory;
import com.nyrds.pixeldungeon.ml.actions.Attack;
import com.nyrds.pixeldungeon.ml.actions.Interact;
import com.nyrds.pixeldungeon.ml.actions.InteractObject;
import com.nyrds.pixeldungeon.ml.actions.Move;
import com.nyrds.pixeldungeon.ml.actions.Unlock;
import com.nyrds.pixeldungeon.mobs.common.MobFactory;
import com.nyrds.pixeldungeon.utils.CharsList;
import com.nyrds.pixeldungeon.utils.DungeonGenerator;
import com.nyrds.pixeldungeon.utils.GameControl;
import com.nyrds.pixeldungeon.utils.ModDesc;
import com.nyrds.pixeldungeon.utils.Position;
import com.nyrds.pixeldungeon.windows.ScriptedWindow;
import com.nyrds.pixeldungeon.windows.TextMetricsDump;
import com.nyrds.pixeldungeon.windows.UiAudit;
import com.nyrds.pixeldungeon.windows.WndHelper;
import com.nyrds.pixeldungeon.windows.WndInstallingMod;
import com.nyrds.pixeldungeon.windows.WndLibrary;
import com.nyrds.platform.compatibility.RectF;
import com.nyrds.platform.game.Game;
import com.nyrds.platform.gfx.BitmapData;
import com.nyrds.platform.gl.DrawStats;
import com.nyrds.platform.gl.Texture;
import com.nyrds.platform.input.Touchscreen;
import com.nyrds.platform.storage.SaveUtils;
import com.nyrds.util.ModdingMode;
import com.nyrds.util.Mods;
import com.watabou.gltextures.SmartTexture;
import com.watabou.gltextures.TextureCache;
import com.watabou.noosa.Camera;
import com.watabou.noosa.Gizmo;
import com.watabou.noosa.Group;
import com.watabou.noosa.Scene;
import com.watabou.pixeldungeon.Badges;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.Journal;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.CharUtils;
import com.watabou.pixeldungeon.actors.buffs.Buff;
import com.watabou.pixeldungeon.actors.hero.Belongings;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.actors.hero.HeroClass;
import com.watabou.pixeldungeon.actors.hero.HeroSubClass;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.items.EquipableItem;
import com.watabou.pixeldungeon.items.Heap;
import com.watabou.pixeldungeon.items.Item;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.levels.RegularLevel;
import com.watabou.pixeldungeon.levels.Room;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.pixeldungeon.scenes.InterlevelScene;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.sprites.ItemSprite;
import com.watabou.pixeldungeon.ui.Icons;
import com.watabou.pixeldungeon.ui.ItemSlot;
import com.watabou.pixeldungeon.ui.Window;
import com.watabou.pixeldungeon.utils.GLog;
import com.watabou.pixeldungeon.windows.ResurrectHelper;
import com.watabou.pixeldungeon.windows.WndBag;
import com.watabou.pixeldungeon.windows.WndCryptoDonate;
import com.watabou.pixeldungeon.windows.WndDonate;
import com.watabou.pixeldungeon.windows.WndDontLikeAds;
import com.watabou.pixeldungeon.windows.WndError;
import com.watabou.pixeldungeon.windows.WndHatInfo;
import com.watabou.pixeldungeon.windows.WndHats;
import com.watabou.pixeldungeon.windows.WndKeys;
import com.watabou.pixeldungeon.windows.WndMessage;
import com.watabou.pixeldungeon.windows.WndModInfo;
import com.watabou.pixeldungeon.windows.WndModSelect;
import com.watabou.pixeldungeon.windows.WndOptions;
import com.watabou.pixeldungeon.windows.WndPremiumSettings;
import com.watabou.pixeldungeon.windows.WndQuest;
import com.watabou.pixeldungeon.windows.WndSaveSlotSelect;
import com.watabou.pixeldungeon.windows.WndStory;
import com.watabou.pixeldungeon.windows.WndTitledMessage;
import com.watabou.pixeldungeon.windows.elements.GenericInfo;
import com.watabou.utils.Bundle;
import com.watabou.pixeldungeon.utils.StateHash;
import com.watabou.utils.Point;
import com.watabou.utils.PointF;
import com.watabou.utils.Random;
import fi.iki.elonen.NanoHTTPD;
import java.io.ByteArrayInputStream;
import java.lang.reflect.Field;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;

public class DebugEndpoints {
    
    private static JSONObject createErrorResponse(String errorMessage) {
        Map<String, Object> response = new HashMap<>();
        response.put("error", errorMessage);
        return new JSONObject(response);
    }

    /**
     * caveman: the shared x=/y= query parse behind the coordinate-taking
     * handlers. NanoHTTPD has already decoded the query params (the old
     * hand-rolled parsers double-decoded them) - BaseWebServer.queryParam
     * is the canonical accessor. Missing or non-numeric coords yield -1,
     * like the old parsers did.
     */
    private static int[] parseXY(NanoHTTPD.IHTTPSession session) {
        int x = -1, y = -1;
        try {
            x = Integer.parseInt(BaseWebServer.queryParam(session, "x"));
        } catch (NumberFormatException ignored) {
        }
        try {
            y = Integer.parseInt(BaseWebServer.queryParam(session, "y"));
        } catch (NumberFormatException ignored) {
        }
        return new int[]{x, y};
    }

    /**
     * The shared 500-tail of the endpoint handlers: log + json error body.
     */
    private static NanoHTTPD.Response internalError(String handler, Exception e) {
        GLog.w("Error in " + handler + ": " + e.getMessage());
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
            String.format("{\"error\":\"Internal error: %s\"}", e.getMessage()));
    }

    public static NanoHTTPD.Response handleDebugChangeLevel(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            int level = -1;

            if (query != null && !query.isEmpty()) {
                String[] params = query.split("&");
                for (String param : params) {
                    if (param.startsWith("level=")) {
                        String levelStr = param.substring(6); // Remove "level=" prefix
                        try {
                            level = Integer.parseInt(URLDecoder.decode(levelStr, "UTF-8"));
                        } catch (Exception e) {
                            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                                "{\"error\":\"Invalid level parameter\"}");
                        }
                        break;
                    }
                }
            }

            if (level < 0) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing or invalid level parameter\"}");
            }

            // Check if game state is initialized
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Game state not initialized - start a game first\"}");
            }

            // caveman: level switch touches scene + actor state - game thread only.
            // pushUiTaskAndWait runs inline when the loop is down (headless test use).
            final String finalLevelId = String.valueOf(level);
            final String[] error = new String[1];

            GameLoop.pushUiTaskAndWait(() -> {
                try {
                    // Create a position object for the level
                    Position position = new Position();
                    position.levelId = finalLevelId;

                    // Use the createLevel method
                    Level newLevel = DungeonGenerator.createLevel(position);

                    // Collect any existing mobs to transfer to the new level
                    Collection<Mob> mobs = new ArrayList<>();
                    if (Dungeon.level != null) {
                        for (Mob mob : Dungeon.level.mobs) {
                            mobs.add(mob);
                        }
                    }

                    // Change the level - use a single integer position instead of array
                    int startPos = 1 + 1 * newLevel.getWidth(); // Convert x,y to cell position
                    Dungeon.switchLevel(newLevel, startPos, mobs); // Start at position 1,1
                } catch (Exception e) {
                    error[0] = e.getMessage();
                }
            });

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    String.format("{\"error\":\"Internal error: %s\"}", error[0]));
            }

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"message\":\"Changed to level %d\",\"level\":%d}", level, level));
        } catch (Exception e) {
            return internalError("handleDebugChangeLevel", e);
        }
    }

    public static NanoHTTPD.Response handleDebugCreateMob(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            String mobType = null;
            int x = -1, y = -1;

            if (query != null && !query.isEmpty()) {
                String[] params = query.split("&");
                for (String param : params) {
                    if (param.startsWith("type=")) {
                        mobType = URLDecoder.decode(param.substring(5), "UTF-8"); // Remove "type=" prefix
                    } else if (param.startsWith("x=")) {
                        try {
                            x = Integer.parseInt(URLDecoder.decode(param.substring(2), "UTF-8")); // Remove "x=" prefix
                        } catch (NumberFormatException e) {
                            // Ignore invalid coordinate
                        }
                    } else if (param.startsWith("y=")) {
                        try {
                            y = Integer.parseInt(URLDecoder.decode(param.substring(2), "UTF-8")); // Remove "y=" prefix
                        } catch (NumberFormatException e) {
                            // Ignore invalid coordinate
                        }
                    }
                }
            }

            if (mobType == null || mobType.isEmpty()) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing mob type parameter\"}");
            }

            boolean owned = false;
            if (query != null) {
                for (String param : query.split("&")) {
                    if (param.equals("owned=true")) {
                        owned = true;
                        break;
                    }
                }
            }

            // Check if game state is initialized
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Game state not initialized - start a game first\"}");
            }

            // Generate random coordinates if not specified
            if (x < 0 || y < 0) {
                // Find a random free cell - using the available method
                int cell = Dungeon.level.randomPassableCell();
                x = cell % Dungeon.level.getWidth();
                y = cell / Dungeon.level.getWidth();
            }

            final int finalX = x;
            final int finalY = y;
            final String finalMobType = mobType;
            final boolean finalOwned = owned;
            final int[] mobId = new int[1];
            final String[] error = new String[1];

            // caveman: run on game thread like other mutating endpoints.
            // spawnMob touches Actor.all (not thread-safe) and scene sprites.
            CountDownLatch latch = new CountDownLatch(1);
            GameLoop.pushUiTask(() -> {
                try {
                    Mob mob = MobFactory.mobByName(finalMobType);
                    mob.pos = finalX + finalY * Dungeon.level.getWidth();

                    if (finalOwned && Dungeon.hero() != null) {
                        mob.makePet(Dungeon.hero());
                    }

                    // use level.spawnMob - it does Actor.addDelayed + sprite + onSpawn.
                    // old way (occupyCell + mobs.add only) made ghost mob: findChar blind to it,
                    // no sprite, never took turns.
                    Dungeon.level.spawnMob(mob);
                    mobId[0] = mob.getId();
                } catch (Exception e) {
                    error[0] = "Error creating mob: " + e.getMessage();
                    GLog.n(error[0]);
                } finally {
                    latch.countDown();
                }
            });

            if (!latch.await(5, TimeUnit.SECONDS)) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"Timeout waiting for mob creation\"}");
            }
            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    String.format("{\"error\":\"%s\"}", error[0]));
            }

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"message\":\"Created mob '%s' at (%d,%d)\",\"mobType\":\"%s\",\"x\":%d,\"y\":%d,\"owned\":%b,\"id\":%d}",
                    mobType, x, y, mobType, x, y, owned, mobId[0]));
        } catch (Exception e) {
            return internalError("handleDebugCreateMob", e);
        }
    }

    public static NanoHTTPD.Response handleDebugCreateItem(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            String itemType = null;
            int x = -1, y = -1;

            if (query != null && !query.isEmpty()) {
                String[] params = query.split("&");
                for (String param : params) {
                    if (param.startsWith("type=")) {
                        itemType = URLDecoder.decode(param.substring(5), "UTF-8"); // Remove "type=" prefix
                    } else if (param.startsWith("x=")) {
                        try {
                            x = Integer.parseInt(URLDecoder.decode(param.substring(2), "UTF-8")); // Remove "x=" prefix
                        } catch (NumberFormatException e) {
                            // Ignore invalid coordinate
                        }
                    } else if (param.startsWith("y=")) {
                        try {
                            y = Integer.parseInt(URLDecoder.decode(param.substring(2), "UTF-8")); // Remove "y=" prefix
                        } catch (NumberFormatException e) {
                            // Ignore invalid coordinate
                        }
                    }
                }
            }

            if (itemType == null || itemType.isEmpty()) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing item type parameter\"}");
            }

            // Check if game state is initialized
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Game state not initialized - start a game first\"}");
            }

            // Generate random coordinates if not specified
            if (x < 0 || y < 0) {
                // Find a random free cell - using the available method
                int cell = Dungeon.level.randomPassableCell();
                x = cell % Dungeon.level.getWidth();
                y = cell / Dungeon.level.getWidth();
            }

            // caveman: item drop mutates level heaps - game thread only
            final String finalItemType = itemType;
            final int finalX = x;
            final int finalY = y;
            final String[] error = new String[1];

            GameLoop.pushUiTaskAndWait(() -> {
                try {
                    // Create the item using the factory
                    Item item = ItemFactory.itemByName(finalItemType);

                    // Drop the item at the specified location
                    Dungeon.level.drop(item, finalX + finalY * Dungeon.level.getWidth());
                } catch (Exception e) {
                    error[0] = e.getMessage();
                }
            });

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    String.format("{\"error\":\"Internal error: %s\"}", error[0]));
            }

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"message\":\"Created item '%s' at (%d,%d)\",\"itemType\":\"%s\",\"x\":%d,\"y\":%d}",
                    itemType, x, y, itemType, x, y));
        } catch (Exception e) {
            return internalError("handleDebugCreateItem", e);
        }
    }

    public static NanoHTTPD.Response handleDebugChangeMap(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            String mapType = null;

            if (query != null && !query.isEmpty()) {
                String[] params = query.split("&");
                for (String param : params) {
                    if (param.startsWith("type=")) {
                        mapType = URLDecoder.decode(param.substring(5), "UTF-8"); // Remove "type=" prefix
                    }
                }
            }

            if (mapType == null || mapType.isEmpty()) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing map type parameter\"}");
            }

            // Check if game state is initialized
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Game state not initialized - start a game first\"}");
            }

            // Get the current depth
            int depth = Dungeon.depth;

            // For map type changes, we'll use the DungeonGenerator approach
            // This is a simplified approach - we'll create a position based on the map type

            // Map the type to a known level ID
            String levelId;
            switch(mapType.toLowerCase()) {
                case "sewer":
                case "sewers":
                    levelId = "1"; // Sewer level
                    break;
                case "prison":
                    levelId = "4"; // Prison level
                    break;
                case "caves":
                case "cave":
                    levelId = "7"; // Caves level
                    break;
                case "city":
                    levelId = "10"; // City level
                    break;
                case "halls":
                    levelId = "13"; // Halls level
                    break;
                default:
                    levelId = "1"; // Default to sewer level
                    break;
            }

            // caveman: level switch touches scene + actor state - game thread only
            final String finalLevelId = levelId;
            final String finalMapType = mapType;
            final String[] error = new String[1];

            GameLoop.pushUiTaskAndWait(() -> {
                try {
                    Position position = new Position();
                    position.levelId = finalLevelId;

                    // Use the createLevel method
                    Level newLevel = DungeonGenerator.createLevel(position);

                    if (newLevel == null) {
                        error[0] = String.format("Unknown map type: %s", finalMapType);
                        return;
                    }

                    // Collect any existing mobs to transfer to the new level
                    Collection<Mob> mobs = new ArrayList<>();
                    if (Dungeon.level != null) {
                        for (Mob mob : Dungeon.level.mobs) {
                            mobs.add(mob);
                        }
                    }

                    // Switch to the new level - use a single integer position instead of array
                    int startPos = 1 + 1 * newLevel.getWidth(); // Convert x,y to cell position
                    Dungeon.switchLevel(newLevel, startPos, mobs);
                } catch (Exception e) {
                    error[0] = e.getMessage();
                }
            });

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    String.format("{\"error\":\"%s\"}", error[0]));
            }

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"message\":\"Changed map to type '%s'\",\"mapType\":\"%s\"}",
                    mapType, mapType));
        } catch (Exception e) {
            return internalError("handleDebugChangeMap", e);
        }
    }

    public static NanoHTTPD.Response handleDebugGiveItem(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            String itemType = null;
            int targetId = -1;

            if (query != null && !query.isEmpty()) {
                String[] params = query.split("&");
                for (String param : params) {
                    if (param.startsWith("type=")) {
                        itemType = URLDecoder.decode(param.substring(5), "UTF-8"); // Remove "type=" prefix
                    } else if (param.startsWith("id=")) {
                        targetId = Integer.parseInt(param.substring(3));
                    }
                }
            }

            if (itemType == null || itemType.isEmpty()) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing item type parameter\"}");
            }

            // Check if game state is initialized
            if (Dungeon.hero() == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Hero not initialized - start a game first\"}");
            }

            // caveman: inventory collection touches hero state - game thread only
            final String finalItemType = itemType;
            final int finalTargetId = targetId;
            final String[] error = new String[1];

            GameLoop.pushUiTaskAndWait(() -> {
                try {
                    // Create the item using the factory
                    Item item = ItemFactory.itemByName(finalItemType);

                    Char target = Dungeon.hero();
                    String targetName = "hero";
                    if (finalTargetId >= 0) {
                        Char byId = CharsList.getById(finalTargetId);
                        if (byId == null || !byId.valid()) {
                            error[0] = "no char with id: " + finalTargetId;
                            return;
                        }
                        target = byId;
                        targetName = target.getEntityKind() + "#" + finalTargetId;
                    }

                    // Give the item to the target's backpack
                    target.getBelongings().collect(item);
                    GLog.toFile("debug give_item: %s -> %s", finalItemType, targetName);
                } catch (Exception e) {
                    error[0] = e.getMessage();
                }
            });

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    String.format("{\"error\":\"Internal error: %s\"}", error[0]));
            }

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"message\":\"Gave item '%s' to hero\",\"itemType\":\"%s\"}",
                    itemType, itemType));
        } catch (Exception e) {
            return internalError("handleDebugGiveItem", e);
        }
    }

    public static NanoHTTPD.Response handleDebugSpawnAt(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            String entityType = null;
            String entityValue = null;
            int x = -1, y = -1;

            if (query != null && !query.isEmpty()) {
                String[] params = query.split("&");
                for (String param : params) {
                    if (param.startsWith("entity=")) {
                        entityType = URLDecoder.decode(param.substring(7), "UTF-8"); // Remove "entity=" prefix
                    } else if (param.startsWith("value=")) {
                        entityValue = URLDecoder.decode(param.substring(6), "UTF-8"); // Remove "value=" prefix
                    } else if (param.startsWith("x=")) {
                        try {
                            x = Integer.parseInt(URLDecoder.decode(param.substring(2), "UTF-8")); // Remove "x=" prefix
                        } catch (NumberFormatException e) {
                            // Ignore invalid coordinate
                        }
                    } else if (param.startsWith("y=")) {
                        try {
                            y = Integer.parseInt(URLDecoder.decode(param.substring(2), "UTF-8")); // Remove "y=" prefix
                        } catch (NumberFormatException e) {
                            // Ignore invalid coordinate
                        }
                    }
                }
            }

            if (entityType == null || entityType.isEmpty() || entityValue == null || entityValue.isEmpty()) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing entity type or value parameter\"}");
            }

            if (x < 0 || y < 0) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing or invalid coordinates\"}");
            }

            // Check if game state is initialized
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Game state not initialized - start a game first\"}");
            }

            final boolean spawnMob = "mob".equalsIgnoreCase(entityType);
            final boolean spawnItem = "item".equalsIgnoreCase(entityType);
            if (!spawnMob && !spawnItem) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    String.format("{\"error\":\"Unknown entity type: %s\"}", entityType));
            }

            // caveman: actors + heaps are game-thread state
            final String finalEntityValue = entityValue;
            final int finalCellPos = x + y * Dungeon.level.getWidth();
            final String[] error = new String[1];

            GameLoop.pushUiTaskAndWait(() -> {
                try {
                    if (spawnMob) {
                        // Spawn a mob: Level.spawnMob registers it in level.mobs,
                        // the actor queue and the cell map - a bare Actor.occupyCell
                        // leaves a mob that never acts (bd gz92)
                        Mob mob = MobFactory.mobByName(finalEntityValue);

                        mob.setPos(finalCellPos);
                        Dungeon.level.spawnMob(mob);
                    } else {
                        // Spawn an item
                        Item item = ItemFactory.itemByName(finalEntityValue);

                        // Drop the item at the specified location
                        Dungeon.level.drop(item, finalCellPos);
                    }
                } catch (Exception e) {
                    error[0] = e.getMessage();
                }
            });

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    String.format("{\"error\":\"Internal error: %s\"}", error[0]));
            }

            if (spawnMob) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                    String.format("{\"success\":true,\"message\":\"Spawned mob '%s' at (%d,%d)\",\"entityType\":\"%s\",\"entityValue\":\"%s\",\"x\":%d,\"y\":%d}",
                        entityValue, x, y, entityType, entityValue, x, y));
            }
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"message\":\"Spawned item '%s' at (%d,%d)\",\"entityType\":\"%s\",\"entityValue\":\"%s\",\"x\":%d,\"y\":%d}",
                    entityValue, x, y, entityType, entityValue, x, y));
        } catch (Exception e) {
            return internalError("handleDebugSpawnAt", e);
        }
    }

    public static NanoHTTPD.Response handleDebugContinueGame(NanoHTTPD.IHTTPSession session) {
        try {
            String heroClass = "WARRIOR";
            String query = session.getQueryParameterString();
            if (query != null && !query.isEmpty()) {
                for (String param : query.split("&")) {
                    if (param.startsWith("class=")) {
                        heroClass = java.net.URLDecoder.decode(param.substring(6), "UTF-8").toUpperCase();
                    }
                }
            }

            HeroClass selectedClass = null;
            for (HeroClass cls : HeroClass.values()) {
                if (cls.name().equals(heroClass)) {
                    selectedClass = cls;
                    break;
                }
            }

            if (selectedClass == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    String.format("{\"error\":\"Unknown hero class: %s\"}", heroClass));
            }

            if (Dungeon.hero() != null && Dungeon.level != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Game already in progress\"}");
            }

            java.io.File saveFile = new java.io.File(
                    com.nyrds.platform.storage.FileSystem.getUserDataPath(com.nyrds.pixeldungeon.ml.BuildConfig.SAVES_PATH),
                    SaveUtils.gameFile(selectedClass));
            if (!saveFile.exists()) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    String.format("{\"error\":\"No save found for %s\"}", heroClass));
            }

            Dungeon.heroClass = selectedClass;

            InterlevelScene.scheduleAndWait(InterlevelScene.Mode.CONTINUE, new Position(), "Continue game: " + heroClass);

            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"Continue failed - level not loaded\"}");
            }

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"message\":\"Continued game as %s\",\"heroClass\":\"%s\",\"depth\":%d}",
                    heroClass, heroClass, Dungeon.depth));
        } catch (Exception e) {
            return internalError("handleDebugContinueGame", e);
        }
    }

    public static NanoHTTPD.Response handleDebugStartGame(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            String heroClass = "WARRIOR"; // Default hero class (using enum name)
            int difficulty = 0; // Default difficulty
            long forcedSeed = 0; // optional deterministic seed (tests)

            if (query != null && !query.isEmpty()) {
                String[] params = query.split("&");
                for (String param : params) {
                    if (param.startsWith("class=")) {
                        heroClass = URLDecoder.decode(param.substring(6), "UTF-8").toUpperCase(); // Remove "class=" prefix and convert to uppercase
                    } else if (param.startsWith("difficulty=")) {
                        try {
                            difficulty = Integer.parseInt(URLDecoder.decode(param.substring(11), "UTF-8")); // Remove "difficulty=" prefix
                        } catch (NumberFormatException e) {
                            // Use default difficulty if parsing fails
                        }
                    } else if (param.startsWith("seed=")) {
                        try {
                            forcedSeed = Long.parseLong(URLDecoder.decode(param.substring(5), "UTF-8"));
                        } catch (NumberFormatException e) {
                            // invalid seed -> fall back to random
                        }
                    }
                }
            }

            // Get the hero class enum value
            HeroClass selectedClass = null;
            for (HeroClass cls : HeroClass.values()) {
                if (cls.name().equals(heroClass)) {
                    selectedClass = cls;
                    break;
                }
            }

            if (selectedClass == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    String.format("{\"error\":\"Unknown hero class: %s. Valid classes: WARRIOR, MAGE, ROGUE, HUNTRESS, ELF, NECROMANCER, GNOLL, PRIEST, DOCTOR\"}", heroClass));
            }

            // caveman: startNewGame swaps Dungeon statics and switches scenes - game thread only
            final String finalHeroClass = heroClass;
            final int finalDifficulty = difficulty;
            final long finalForcedSeed = forcedSeed;
            final String[] error = new String[1];

            GameLoop.pushUiTaskAndWait(() -> {
                try {
                    // debug default: skip the intro story scene (it waits for
                    // user input forever in headless tests); &intro=1 shows it
                    GamePreferences.intro(false);
                    if (finalForcedSeed != 0) {
                        // must precede startNewGame: level gen runs async in
                        // InterlevelScene and draws from the seeded stream
                        Dungeon.forceNextGameSeed(finalForcedSeed);
                    }
                    // Call the startNewGame method - using the correct method from GameControl
                    GameControl.startNewGame(finalHeroClass, finalDifficulty, false);
                } catch (Exception e) {
                    error[0] = e.getMessage();
                }
            });

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    String.format("{\"error\":\"Internal error: %s\"}", error[0]));
            }

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"message\":\"Started new game with %s\",\"heroClass\":\"%s\",\"difficulty\":%d}",
                    heroClass, heroClass, difficulty));
        } catch (Exception e) {
            return internalError("handleDebugStartGame", e);
        }
    }

    public static NanoHTTPD.Response handleDebugGetGameState(NanoHTTPD.IHTTPSession session) {
        try {
            // Check if game state is initialized
            if (Dungeon.hero() == null || Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Game state not initialized - start a game first\"}");
            }

            // caveman: use public accessors. raw fields HP/HT/lvl are Scrambler-encoded
            // (reflection here returned garbage like -2081372377) and Hero has no 'lvl'.
            int heroLvl = Dungeon.hero().lvl();
            int heroHp = Dungeon.hero().hp();
            int heroHt = Dungeon.hero().ht();

            // caveman: hero cell pos for playtest harnesses (Char.pos is a plain
            // field - scripts read it directly - unlike the Scrambler'd HP/HT)
            int levelW = Dungeon.level.getWidth();
            int heroPos = Dungeon.hero().pos;
            int heroCellX = (heroPos >= 0 && levelW > 0) ? heroPos % levelW : -1;
            int heroCellY = (heroPos >= 0 && levelW > 0) ? heroPos / levelW : -1;

            // caveman: primary exit cell (getExit(0) is an ARBITRARY building
            // door in the town - the town Compass script sets the real target
            // via setCompassTarget) + raw exit for the playtest harness
            int exitPos = Dungeon.level.hasExit(0) ? Dungeon.level.getExit(0) : -1;
            int exitX = (exitPos >= 0 && levelW > 0) ? exitPos % levelW : -1;
            int exitY = (exitPos >= 0 && levelW > 0) ? exitPos / levelW : -1;
            // exit index 0 is the way back up, the others lead down - a
            // playtest agent hinted only at exit 0 walks back to the entrance
            StringBuilder exits = new StringBuilder();
            for (java.util.Map.Entry<Integer, Integer> e :
                 new java.util.TreeMap<>(Dungeon.level.getExitMap()).entrySet()) {
                int cell = e.getValue();
                if (cell < 0 || levelW <= 0) {
                    continue;
                }
                if (exits.length() > 0) {
                    exits.append(",");
                }
                exits.append(String.format(Locale.ROOT, "{\"index\":%d,\"x\":%d,\"y\":%d}",
                    e.getKey(), cell % levelW, cell / levelW));
            }
            // a level without a compass set has none to report - not an error
            // (getCompassTarget throws; the UI paths all guard with hasCompassTarget)
            int compassPos = Dungeon.level.hasCompassTarget() ? Dungeon.level.getCompassTarget() : -1;
            int compassX = (compassPos >= 0 && levelW > 0) ? compassPos % levelW : -1;
            int compassY = (compassPos >= 0 && levelW > 0) ? compassPos / levelW : -1;

            // caveman: gold + active buff names for the playtest harness's
            // ground-truth state line (entityKind strings are simple ids)
            StringBuilder buffList = new StringBuilder();
            int bi = 0;
            for (com.watabou.pixeldungeon.actors.buffs.Buff b : Dungeon.hero().buffs()) {
                if (bi++ >= 6) {
                    break;
                }
                if (buffList.length() > 0) {
                    buffList.append(",");
                }
                buffList.append("\"").append(b.getEntityKind()).append("\"");
            }

            // caveman: equipped weapon kind - the town gate requires a weapon
            // (Compass.lua checks WEAPON or LEFT_HAND slots), and only warriors
            // spawn with one in the slot
            com.watabou.pixeldungeon.items.EquipableItem weapon =
                Dungeon.hero().getItemFromSlot("WEAPON");
            String weaponKind = (weapon != null && weapon.valid())
                ? weapon.getEntityKind() : "none";

            // caveman: actor time + now exposed so turn-economy tests can check spend per action
            String jsonString = String.format(Locale.ROOT, 
                "{\"hero\":{\"class\":\"%s\",\"level\":%d,\"hp\":%d,\"max_hp\":%d,\"actor_time\":%f,\"world_time\":%f,\"pos\":{\"x\":%d,\"y\":%d},\"gold\":%d,\"buffs\":[%s],\"weapon\":\"%s\"},\"level\":{\"depth\":%d,\"width\":%d,\"height\":%d,\"exit\":{\"x\":%d,\"y\":%d},\"exits\":[%s],\"compass\":{\"x\":%d,\"y\":%d}},\"depth\":%d}",
                Dungeon.hero().className(),
                heroLvl,
                heroHp,
                heroHt,
                Dungeon.hero().actorTime(),
                Actor.localTime(),
                heroCellX,
                heroCellY,
                Dungeon.hero().gold(),
                buffList,
                weaponKind,
                Dungeon.depth,
                Dungeon.level.getWidth(),
                Dungeon.level.getHeight(),
                exitX,
                exitY,
                exits.toString(),
                compassX,
                compassY,
                Dungeon.depth
            );

            // caveman: where the player is UI-wise - current scene, the open
            // window (if any) and the level id. The playtest harness keeps
            // per-level / per-scene self-hints keyed on these.
            GameLoop uiLoop = GameLoop.instance();
            Scene uiScene = uiLoop != null ? uiLoop.scene : null;
            Window uiWindow = uiScene != null ? uiScene.lastOfType(Window.class) : null;
            String where = String.format(Locale.ROOT,
                ",\"scene\":\"%s\",\"window\":\"%s\",\"level_id\":\"%s\"",
                uiScene != null ? uiScene.getClass().getSimpleName() : "",
                uiWindow != null ? uiWindow.getClass().getSimpleName() : "",
                Dungeon.level.levelId != null ? Dungeon.level.levelId : "");
            jsonString = jsonString.substring(0, jsonString.length() - 1) + where + "}";

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", jsonString);
        } catch (Exception e) {
            return internalError("handleDebugGetGameState", e);
        }
    }

    private static String param(Map<String, List<String>> params, String key, String def) {
        List<String> v = params.get(key);
        return v == null || v.isEmpty() || v.get(0).isEmpty() ? def : v.get(0);
    }

    // /debug/sample_stacks?thread=GLThread&ms=5000&interval=1&depth=4 - poor man's CPU
    // sampler for devices where simpleperf is refused (stock user builds; also
    // usable over the desktop web server). thread=* lists threads. The web
    // server thread samples the target thread's Java stack and returns the
    // top frames (self) and top frame-3 paths. Distorts a little, ranks right.
    public static NanoHTTPD.Response handleDebugSampleStacks(NanoHTTPD.IHTTPSession session) {
        try {
        Map<String, List<String>> params = session.getParameters();
        String needle = param(params, "thread", "GLThread");
        long ms = Long.parseLong(param(params, "ms", "5000"));
        long intervalMs = Math.max(1, Long.parseLong(param(params, "interval", "1")));
        int depth = Integer.parseInt(param(params, "depth", "4"));

        StringBuilder names = new StringBuilder();
        Thread target = null;
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            names.append(t.getId()).append(':').append(t.getName()).append(' ').append(t.getState()).append('\n');
            if (t.isAlive() && t.getName().contains(needle)) {
                target = t;
                break;
            }
        }
        if ("*".equals(needle)) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "text/plain", names.toString());
        }
        if (target == null) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.NOT_FOUND, "text/plain",
                "no alive thread with name containing '" + needle + "'");
        }

        Map<String, Integer> self = new HashMap<>();
        Map<String, Integer> paths = new HashMap<>();
        long deadline = System.currentTimeMillis() + ms;
        int samples = 0;
        int runnable = 0;
        while (System.currentTimeMillis() < deadline) {
            StackTraceElement[] st = target.getStackTrace();
            if (st.length > 0) {
                samples++;
                if (target.getState() == Thread.State.RUNNABLE) {
                    runnable++;
                }
                StackTraceElement top = st[0];
                self.merge(top.getClassName().replaceAll("^.*\\.", "") + "." + top.getMethodName()
                        + (top.getLineNumber() > 0 ? ":" + top.getLineNumber() : ""), 1, Integer::sum);
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < Math.min(depth, st.length); i++) {
                    StackTraceElement f = st[i];
                    sb.append(i == 0 ? "" : " <- ").append(f.getClassName().replaceAll("^.*\\.", ""))
                      .append('.').append(f.getMethodName());
                }
                paths.merge(sb.toString(), 1, Integer::sum);
            }
            try {
                Thread.sleep(intervalMs);
            } catch (InterruptedException e) {
                break;
            }
        }

        final int n = samples;
        StringBuilder out = new StringBuilder();
        out.append(String.format(Locale.ROOT, "thread=%s samples=%d runnable=%d (%.0f%%) over %dms\n--- self\n",
            target.getName(), samples, runnable, samples == 0 ? 0 : 100.0 * runnable / samples, ms));
        self.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(40)
            .forEach(e -> out.append(String.format(Locale.ROOT, "%6.1f%%  %s\n",
                100.0 * e.getValue() / Math.max(1, n), e.getKey())));
        out.append("--- top paths (depth ").append(depth).append(")\n");
        paths.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(40)
            .forEach(e -> out.append(String.format(Locale.ROOT, "%6.1f%%  %s\n",
                100.0 * e.getValue() / Math.max(1, n), e.getKey())));
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "text/plain", out.toString());
            } catch (Exception e) {
            return internalError("handleDebugSampleStacks", e);
        }
    }

    // probe for CI/test diagnostics: why is the game loop not initializing?
    public static NanoHTTPD.Response handleDebugDumpInitState(NanoHTTPD.IHTTPSession session) {
        GameLoop loop = GameLoop.instance();
        Scene sc = loop != null ? loop.scene : null;
        Window win = sc != null ? sc.lastOfType(Window.class) : null;
        String json = String.format(
            "{\"width\":%d,\"height\":%d,\"headless\":%b,\"framesSinceInit\":%d,\"scene\":\"%s\",\"window\":\"%s\",\"hero\":%b}",
            GameLoop.width,
            GameLoop.height,
            GameLoop.headless,
            loop != null ? loop.framesSinceInit : -1,
            sc != null ? sc.getClass().getSimpleName() : "none",
            win != null ? win.getClass().getSimpleName() : "",
            Dungeon.hero() != null
        );
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json);
    }

    public static NanoHTTPD.Response handleDebugGetHeroInfo(NanoHTTPD.IHTTPSession session) {
        try {
            // Check if game state is initialized
            if (Dungeon.hero() == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Hero not initialized - start a game first\"}");
            }

            Bundle heroBundle = new Bundle();
            Dungeon.hero().storeInBundle(heroBundle);
            
            String jsonString = heroBundle.serialize();
            
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", jsonString);
        } catch (Exception e) {
            return internalError("handleDebugGetHeroInfo", e);
        }
    }

    public static NanoHTTPD.Response handleDebugGetLevelInfo(NanoHTTPD.IHTTPSession session) {
        try {
            // Check if game state is initialized
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Level not initialized - start a game first\"}");
            }

            // Create a simple JSON response instead of using Bundle.toJson()
            String jsonString = String.format(
                "{\"depth\":%d,\"width\":%d,\"height\":%d,\"name\":\"%s\"}",
                Dungeon.depth,
                Dungeon.level.getWidth(),
                Dungeon.level.getHeight(),
                Dungeon.level.getClass().getSimpleName()
            );
            
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", jsonString);
        } catch (Exception e) {
            return internalError("handleDebugGetLevelInfo", e);
        }
    }

    public static NanoHTTPD.Response handleDebugGetMobs(NanoHTTPD.IHTTPSession session) {
        try {
            // Check if game state is initialized
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Level not initialized - start a game first\"}");
            }

            // Create JSON array of mobs
            StringBuilder mobsJson = new StringBuilder("[");
            boolean first = true;
            for (Mob mob : Dungeon.level.mobs) {
                if (!first) {
                    mobsJson.append(",");
                }
                
                Bundle mobBundle = new Bundle();
                mob.storeInBundle(mobBundle);
                String mobJson = mobBundle.serialize();
                // Remove trailing } and add id, pos, x, y, owned fields
                if (mobJson.endsWith("}")) {
                    mobJson = mobJson.substring(0, mobJson.length() - 1);
                    int width = Dungeon.level.getWidth();
                    int mobX = mob.pos % width;
                    int mobY = mob.pos / width;
                    boolean owned = mob.getOwnerId() == (Dungeon.hero() != null ? Dungeon.hero().getId() : -1);
                    mobJson += String.format(",\"id\":%d,\"pos\":%d,\"x\":%d,\"y\":%d,\"owned\":%b,\"type\":\"%s\"}",
                        mob.getId(), mob.pos, mobX, mobY, owned, mob.getEntityKind());
                }
                mobsJson.append(mobJson);
                first = false;
            }
            mobsJson.append("]");
            
            String jsonString = String.format("{\"count\":%d,\"mobs\":%s}", Dungeon.level.mobs.size(), mobsJson.toString());
            
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", jsonString);
        } catch (Exception e) {
            return internalError("handleDebugGetMobs", e);
        }
    }

    public static NanoHTTPD.Response handleDebugGetItems(NanoHTTPD.IHTTPSession session) {
        try {
            // Check if game state is initialized
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Level not initialized - start a game first\"}");
            }

            // Access the heaps field using reflection
            Field heapsField = Level.class.getDeclaredField("heaps");
            heapsField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Integer, Heap> heaps = (Map<Integer, Heap>) heapsField.get(Dungeon.level);

            // Create JSON array of items
            StringBuilder itemsJson = new StringBuilder("[");
            boolean first = true;
            for (Heap heap : heaps.values()) {
                if (!first) {
                    itemsJson.append(",");
                }
                
                // Get the first item in the heap to represent the heap
                Item item = heap.peek();
                if (item != null) {
                    Bundle itemBundle = new Bundle();
                    item.storeInBundle(itemBundle);
                    String itemJson = itemBundle.serialize();
                    // bundles lack identity - inject the kind for debugging
                    itemJson = itemJson.replaceFirst("\\{", String.format("{\"kind\":\"%s\",", item.getEntityKind()));
                    itemsJson.append(itemJson);
                }
                first = false;
            }
            itemsJson.append("]");
            
            String jsonString = String.format("{\"count\":%d,\"items\":%s}", heaps.size(), itemsJson.toString());
            
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", jsonString);
        } catch (Exception e) {
            return internalError("handleDebugGetItems", e);
        }
    }

    public static NanoHTTPD.Response handleDebugGetInventory(NanoHTTPD.IHTTPSession session) {
        try {
            // Check if game state is initialized
            if (Dungeon.hero() == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Hero not initialized - start a game first\"}");
            }

            // Access belongings using reflection
            Field belongingsField = Char.class.getDeclaredField("belongings");
            belongingsField.setAccessible(true);
            Belongings belongings = (Belongings) belongingsField.get(Dungeon.hero());

            // Create JSON response for inventory
            StringBuilder inventoryJson = new StringBuilder("{");
            
            // Add weapon if exists
            if (belongings.weapon != null) {
                Bundle weaponBundle = new Bundle();
                belongings.weapon.storeInBundle(weaponBundle);
                inventoryJson.append(String.format(
                    "\"weapon\":%s,",
                    weaponBundle.serialize()
                ));
            }
            
            // Add armor if exists
            if (belongings.armor != null) {
                Bundle armorBundle = new Bundle();
                belongings.armor.storeInBundle(armorBundle);
                inventoryJson.append(String.format(
                    "\"armor\":%s,",
                    armorBundle.serialize()
                ));
            }
            
            // Add backpack items
            StringBuilder backpackJson = new StringBuilder("[");
            boolean first = true;
            for (Item item : belongings.backpack.items) {
                if (!first) {
                    backpackJson.append(",");
                }
                Bundle itemBundle = new Bundle();
                item.storeInBundle(itemBundle);
                backpackJson.append(itemBundle.serialize());
                first = false;
            }
            backpackJson.append("]");
            
            inventoryJson.append(String.format("\"backpack\":%s}", backpackJson.toString()));
            
            String jsonString = inventoryJson.toString();
            
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", jsonString);
        } catch (Exception e) {
            return internalError("handleDebugGetInventory", e);
        }
    }

    public static NanoHTTPD.Response handleDebugSetHeroStat(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            String stat = null;
            int value = -1;

            if (query != null && !query.isEmpty()) {
                String[] params = query.split("&");
                for (String param : params) {
                    if (param.startsWith("stat=")) {
                        stat = URLDecoder.decode(param.substring(5), "UTF-8"); // Remove "stat=" prefix
                    } else if (param.startsWith("value=")) {
                        try {
                            value = Integer.parseInt(URLDecoder.decode(param.substring(6), "UTF-8")); // Remove "value=" prefix
                        } catch (NumberFormatException e) {
                            // Ignore invalid value
                        }
                    }
                }
            }

            if (stat == null || stat.isEmpty() || value < 0) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing stat or value parameter\"}");
            }

            // Check if game state is initialized
            if (Dungeon.hero() == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Hero not initialized - start a game first\"}");
            }

            // Set the specified stat
            switch (stat.toLowerCase()) {
                case "hp": {
                    // caveman: hp writes fire UI observers - game thread only
                    final Hero hero = Dungeon.hero();
                    final int finalValue = value;
                    GameLoop.pushUiTaskAndWait(() -> hero.hp(Math.min(finalValue, hero.ht())));
                    return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                        String.format("{\"success\":true,\"message\":\"Set HP to %d\",\"stat\":\"%s\",\"value\":%d}",
                            value, stat, value));
                }
                case "max_hp":
                case "ht":
                    // Note: HT is a private field, so we can't set it directly
                    return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                        String.format("{\"error\":\"Setting max HP directly is not supported through this endpoint.\"}"));
                case "str":
                    // Note: STR is a private field, so we can't set it directly
                    return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                        String.format("{\"error\":\"Setting strength directly is not supported through this endpoint.\"}"));
                case "lvl":
                    // Level cannot be set directly, but we can adjust exp to reach desired level
                    // This is approximate since exact exp values per level aren't exposed
                    return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                        String.format("{\"error\":\"Setting level directly is not supported. Use exp instead.\"}"));
                default:
                    return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                        String.format("{\"error\":\"Unknown stat: %s. Valid stats: hp, max_hp, str, exp\"}", stat));
            }

            //return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
            //    String.format("{\"success\":true,\"message\":\"Set %s to %d\",\"stat\":\"%s\",\"value\":%d}",
            //        stat, value, stat, value));
        } catch (Exception e) {
            return internalError("handleDebugSetHeroStat", e);
        }
    }

    public static NanoHTTPD.Response handleDebugKillMob(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            int x = -1, y = -1;
            int mobId = -1;

            if (query != null && !query.isEmpty()) {
                String[] params = query.split("&");
                for (String param : params) {
                    if (param.startsWith("x=")) {
                        try {
                            x = Integer.parseInt(URLDecoder.decode(param.substring(2), "UTF-8"));
                        } catch (NumberFormatException e) {
                            // Ignore invalid coordinate
                        }
                    } else if (param.startsWith("y=")) {
                        try {
                            y = Integer.parseInt(URLDecoder.decode(param.substring(2), "UTF-8"));
                        } catch (NumberFormatException e) {
                            // Ignore invalid coordinate
                        }
                    } else if (param.startsWith("id=")) {
                        try {
                            mobId = Integer.parseInt(URLDecoder.decode(param.substring(3), "UTF-8"));
                        } catch (NumberFormatException e) {
                            // Ignore invalid id
                        }
                    }
                }
            }

            // Check if game state is initialized
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Level not initialized - start a game first\"}");
            }

            // caveman: mob lookup + die() fire death effects and sprites - game thread only
            final int finalMobId = mobId;
            final int finalX = x;
            final int finalY = y;
            final int[] killedId = new int[1];
            final boolean[] found = new boolean[1];
            final String[] error = new String[1];

            GameLoop.pushUiTaskAndWait(() -> {
                try {
                    Mob targetMob = null;

                    if (finalMobId > 0) {
                        // Find mob by ID
                        for (Mob mob : Dungeon.level.mobs) {
                            if (mob.getId() == finalMobId) {
                                targetMob = mob;
                                break;
                            }
                        }
                    } else if (finalX >= 0 && finalY >= 0) {
                        // Find mob at the specified coordinates
                        int cellPos = finalX + finalY * Dungeon.level.getWidth();
                        for (Mob mob : Dungeon.level.mobs) {
                            if (mob.pos == cellPos) {
                                targetMob = mob;
                                break;
                            }
                        }
                    }

                    if (targetMob == null) {
                        return;
                    }

                    found[0] = true;
                    // Kill the mob
                    targetMob.die(targetMob);
                    killedId[0] = targetMob.getId();
                } catch (Exception e) {
                    error[0] = e.getMessage();
                }
            });

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    String.format("{\"error\":\"Internal error: %s\"}", error[0]));
            }

            if (!found[0]) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    String.format("{\"error\":\"No mob found (id=%d or coords=(%d,%d))\"}", mobId, x, y));
            }

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"message\":\"Killed mob with id=%d\",\"id\":%d}",
                    killedId[0], killedId[0]));
        } catch (Exception e) {
            return internalError("handleDebugKillMob", e);
        }
    }

    public static NanoHTTPD.Response handleDebugRemoveItem(NanoHTTPD.IHTTPSession session) {
        try {
            int[] xy = parseXY(session);
            int x = xy[0], y = xy[1];

            if (x < 0 || y < 0) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing or invalid coordinates\"}");
            }

            // Check if game state is initialized
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Level not initialized - start a game first\"}");
            }

            // caveman: heap destroy mutates level state - game thread only
            final int finalX = x;
            final int finalY = y;
            final boolean[] found = new boolean[1];
            final String[] error = new String[1];

            GameLoop.pushUiTaskAndWait(() -> {
                try {
                    // Remove item at the specified coordinates
                    int cellPos = finalX + finalY * Dungeon.level.getWidth();

                    // Access the heaps field using reflection
                    Field heapsField = Level.class.getDeclaredField("heaps");
                    heapsField.setAccessible(true);
                    @SuppressWarnings("unchecked")
                    Map<Integer, Heap> heaps = (Map<Integer, Heap>) heapsField.get(Dungeon.level);

                    // Remove the heap at this location if it exists
                    if (heaps.containsKey(cellPos)) {
                        Heap heap = heaps.get(cellPos);
                        heap.destroy(); // Use destroy() method instead of clear()
                        found[0] = true;
                    }
                } catch (Exception e) {
                    error[0] = e.getMessage();
                }
            });

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    String.format("{\"error\":\"Internal error: %s\"}", error[0]));
            }

            if (!found[0]) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    String.format("{\"error\":\"No item found at coordinates (%d,%d)\"}", x, y));
            }

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"message\":\"Removed item at (%d,%d)\",\"x\":%d,\"y\":%d}",
                    x, y, x, y));
        } catch (Exception e) {
            return internalError("handleDebugRemoveItem", e);
        }
    }

    public static NanoHTTPD.Response handleDebugResetLevel(NanoHTTPD.IHTTPSession session) {
        try {
            // Check if game state is initialized
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Level not initialized - start a game first\"}");
            }

            // Get current depth to recreate the same level
            int currentDepth = Dungeon.depth;

            // caveman: level switch touches scene + actor state - game thread only
            final int finalDepth = currentDepth;
            final String[] error = new String[1];

            GameLoop.pushUiTaskAndWait(() -> {
                try {
                    // Create a new level of the same type
                    Position position = new Position();
                    position.levelId = String.valueOf(finalDepth);
                    Level newLevel = DungeonGenerator.createLevel(position);

                    // Collect existing mobs to transfer to the new level
                    Collection<Mob> mobs = new ArrayList<>();
                    for (Mob mob : Dungeon.level.mobs) {
                        mobs.add(mob);
                    }

                    // Switch to the new level
                    int startPos = Dungeon.hero().pos; // Keep hero at the same position
                    Dungeon.switchLevel(newLevel, startPos, mobs);
                } catch (Exception e) {
                    error[0] = e.getMessage();
                }
            });

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    String.format("{\"error\":\"Internal error: %s\"}", error[0]));
            }

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"message\":\"Reset level %d\",\"level\":%d}", currentDepth, currentDepth));
        } catch (Exception e) {
            return internalError("handleDebugResetLevel", e);
        }
    }

    public static NanoHTTPD.Response handleDebugGetDungeonSeed(NanoHTTPD.IHTTPSession session) {
        try {
            // Check if game state is initialized
            if (!Dungeon.hero().valid()) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Dungeon not initialized - start a game first\"}");
            }

            // state = exact stream position (must be identical before a save and
            // after the load of that save); outOfScopeDraws counts game-stream
            // draws taken outside a deterministic scope - anything but 0 in a
            // fresh run is a determinism leak
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"seed\":%d,\"state\":%d,\"outOfScopeDraws\":%d}",
                    Dungeon.getRngSeed(), Dungeon.getRngState(), Random.getOutOfScopeDraws()));
        } catch (Exception e) {
            return internalError("handleDebugGetDungeonSeed", e);
        }
    }

    // test endpoint: /debug/state_hash[&verbose=1] - canonical SHA-256 of the whole
    // simulation state (see StateHash). Two lockstep clients at the same order-log
    // position must agree on it; verbose=1 also returns the hashed text so twin
    // mismatches can be diffed line by line. Game thread like the other
    // state-reading endpoints.
    public static NanoHTTPD.Response handleDebugStateHash(NanoHTTPD.IHTTPSession session) {
        Map<String, List<String>> params = session.getParameters();
        boolean verbose = params.containsKey("verbose") && "1".equals(params.get("verbose").get(0));

        final String[] payload = new String[1];
        CountDownLatch latch = new CountDownLatch(1);

        GameLoop.pushUiTask(() -> {
            try {
                if (!Dungeon.hero().valid()) {
                    payload[0] = null;
                    return;
                }
                StringBuilder json = new StringBuilder();
                json.append("{\"hash\":\"").append(StateHash.hash()).append('"');
                json.append(",\"depth\":").append(Dungeon.depth);
                json.append(",\"levelId\":\"").append(Dungeon.level != null ? Dungeon.level.levelId : "").append('"');
                json.append(",\"rng\":").append(Dungeon.getRngState());
                json.append(",\"outOfScopeDraws\":").append(Random.getOutOfScopeDraws());
                if (verbose) {
                    json.append(",\"text\":").append(JSONObject.quote(StateHash.text()));
                }
                json.append('}');
                payload[0] = json.toString();
            } catch (Exception e) {
                // NPEs carry a null message - always embed the stack
                java.io.StringWriter sw = new java.io.StringWriter();
                e.printStackTrace(new java.io.PrintWriter(sw));
                // quote() is static and throws nothing - JSONObject.put would
                // be a checked JSONException on the android flavor
                payload[0] = "{\"error\":" + JSONObject.quote(sw.toString()) + "}";
            } finally {
                latch.countDown();
            }
        });

        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"Timeout waiting for game thread\"}");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                "{\"error\":\"Interrupted\"}");
        }

        if (payload[0] == null) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                "{\"error\":\"Dungeon not initialized - start a game first\"}");
        }
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", payload[0]);
    }

    public static NanoHTTPD.Response handleDebugSetDungeonSeed(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            long seed = -1;

            if (query != null && !query.isEmpty()) {
                String[] params = query.split("&");
                for (String param : params) {
                    if (param.startsWith("seed=")) {
                        try {
                            seed = Long.parseLong(URLDecoder.decode(param.substring(5), "UTF-8")); // Remove "seed=" prefix
                        } catch (NumberFormatException e) {
                            // Ignore invalid seed
                        }
                    }
                }
            }

            if (seed == -1) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing or invalid seed parameter\"}");
            }

            // seed the live deterministic stream - the whole point of the seed
            // system; the value persists in the next save via rngSeedHi/Lo
            final long finalSeed = seed;
            GameLoop.pushUiTaskAndWait(() -> Dungeon.setRngSeed(finalSeed));

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"seed\":%d}", seed));
        } catch (Exception e) {
            return internalError("handleDebugSetDungeonSeed", e);
        }
    }

    public static NanoHTTPD.Response handleDebugGetTileInfo(NanoHTTPD.IHTTPSession session) {
        try {
            int[] xy = parseXY(session);
            int x = xy[0], y = xy[1];

            if (x < 0 || y < 0) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing or invalid coordinates\"}");
            }

            // Check if game state is initialized
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Level not initialized - start a game first\"}");
            }

            // Validate coordinates are within level bounds
            if (x >= Dungeon.level.getWidth() || y >= Dungeon.level.getHeight()) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    String.format("{\"error\":\"Coordinates (%d,%d) are outside level bounds (width: %d, height: %d)\"}", 
                        x, y, Dungeon.level.getWidth(), Dungeon.level.getHeight()));
            }

            int cellPos = x + y * Dungeon.level.getWidth();
            
            // Create JSON response for tile info
            StringBuilder tileJson = new StringBuilder("{");
            tileJson.append(String.format(
                "\"x\":%d,\"y\":%d,\"cell_pos\":%d,\"terrain\":%d,\"passable\":%b,\"visible\":%b,\"visited\":%b,\"mapped\":%b",
                x, y, cellPos, Dungeon.level.map[cellPos], Dungeon.level.passable[cellPos], 
                Dungeon.level.visited != null && cellPos < Dungeon.level.visited.length && Dungeon.level.visited[cellPos],
                Dungeon.level.visited != null && cellPos < Dungeon.level.visited.length && Dungeon.level.visited[cellPos],
                Dungeon.level.mapped != null && cellPos < Dungeon.level.mapped.length && Dungeon.level.mapped[cellPos]
            ));
            
            // Access the heaps field using reflection
            Field heapsField = Level.class.getDeclaredField("heaps");
            heapsField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Integer, Heap> heaps = (Map<Integer, Heap>) heapsField.get(Dungeon.level);

            // Check for heaps (items) at this location
            if (heaps.containsKey(cellPos)) {
                Heap heap = heaps.get(cellPos);
                Item item = heap.peek();
                if (item != null) {
                    Bundle itemBundle = new Bundle();
                    item.storeInBundle(itemBundle);
                    
                    tileJson.append(String.format(
                        ",\"items\":[%s]",
                        itemBundle.serialize()
                    ));
                } else {
                    tileJson.append(",\"items\":[]");
                }
            } else {
                tileJson.append(",\"items\":[]");
            }

            // Check for chars (hero or mobs) at this location
            Char charAtPos = Actor.findChar(cellPos);
            if (charAtPos != null) {
                Bundle charBundle = new Bundle();
                charAtPos.storeInBundle(charBundle);
                
                tileJson.append(String.format(
                    ",\"character\":%s",
                    charBundle.serialize()
                ));
            } else {
                tileJson.append(",\"character\":null");
            }
            
            tileJson.append("}");
            
            String jsonString = tileJson.toString();

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", jsonString);
        } catch (Exception e) {
            return internalError("handleDebugGetTileInfo", e);
        }
    }

    public static NanoHTTPD.Response handleDebugHandleCell(NanoHTTPD.IHTTPSession session) {
        try {
            int[] xy = parseXY(session);
            int x = xy[0], y = xy[1];

            if (x < 0 || y < 0) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing or invalid coordinates\"}");
            }

            // Check if game state is initialized
            if (Dungeon.hero() == null || Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Game state not initialized - start a game first\"}");
            }

            // Validate coordinates are within level bounds
            if (x >= Dungeon.level.getWidth() || y >= Dungeon.level.getHeight() || x < 0 || y < 0) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    String.format("{\"error\":\"Coordinates (%d,%d) are outside level bounds (width: %d, height: %d)\"}",
                        x, y, Dungeon.level.getWidth(), Dungeon.level.getHeight()));
            }

            // Calculate target cell position
            final int finalCellPos = x + y * Dungeon.level.getWidth();
            final int finalX = x;
            final int finalY = y;
            
            // Use CountDownLatch to wait for action to complete on game thread
            CountDownLatch latch = new CountDownLatch(1);
            
            // Schedule the action to run on the main game thread
            GameLoop.pushUiTask(() -> {
                try {
                    // Simulate clicking on the cell (this mimics the behavior of clicking in the game)
                    // This will trigger the appropriate action based on what's at that cell
                    // Use the hero's move method to move to the cell if it's passable
                    if (Dungeon.level.passable[finalCellPos]) {
                        Dungeon.hero().move(finalCellPos - Dungeon.hero().pos);
                    } else {
                        // If not passable, check if there's a character to attack
                        Char ch = Actor.findChar(finalCellPos);
                        if (ch != null && ch instanceof Mob) {
                            Dungeon.hero().attack(ch);
                        }
                    }
                    
                    // The game will handle turn processing automatically
                } catch (Exception e) {
                    GLog.n("Error handling cell: " + e.getMessage());
                } finally {
                    latch.countDown();
                }
            });

            // Wait for the action to complete (up to 5 seconds)
            boolean completed = latch.await(5, TimeUnit.SECONDS);
            if (!completed) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"Timeout waiting for cell handling to complete\"}");
            }

            // Use reflection to access the private heaps field
            Field heapsField = Level.class.getDeclaredField("heaps");
            heapsField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Integer, Heap> heaps = (Map<Integer, Heap>) heapsField.get(Dungeon.level);

            // Return information about what happened at the cell
            StringBuilder response = new StringBuilder("{");
            response.append(String.format("\"success\":true,\"message\":\"Handled cell (%d,%d)\",\"x\":%d,\"y\":%d,", x, y, x, y));

            // Check if there's a character at the cell (mob or hero)
            Char cellCh = Actor.findChar(finalCellPos);
            if (cellCh != null) {
                response.append(String.format("\"character\":\"%s\",", cellCh.getClass().getSimpleName()));
            }

            // Check if there's an item heap at the cell
            if (heaps.containsKey(finalCellPos)) {
                Heap heap = heaps.get(finalCellPos);
                response.append(String.format("\"item\":\"%s\",", heap.peek().getClass().getSimpleName()));
            }

            // Include terrain information
            response.append(String.format("\"terrain\":%d,\"passable\":%b}", 
                Dungeon.level.map[finalCellPos], Dungeon.level.passable[finalCellPos]));

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", response.toString());
        } catch (Exception e) {
            return internalError("handleDebugHandleCell", e);
        }
    }

    public static NanoHTTPD.Response handleDebugCastSpell(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            String spellName = null;

            if (query != null && !query.isEmpty()) {
                String[] params = query.split("&");
                for (String param : params) {
                    if (param.startsWith("type=")) {
                        spellName = URLDecoder.decode(param.substring(5), "UTF-8"); // Remove "type=" prefix
                        break;
                    }
                }
            }

            if (spellName == null || spellName.isEmpty()) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("Missing spell type parameter").toString());
            }

            final String finalSpellName = spellName; // Make it final for lambda access

            // Use CountDownLatch to wait for spell casting to complete
            CountDownLatch latch = new CountDownLatch(1);
            final String[] error = new String[1];
            
            // Schedule the spell casting on the main game thread
            GameLoop.pushUiTask(() -> {
                try {
                    // Check if the game state is initialized in the main thread
                    if (Dungeon.hero() == null || Dungeon.level == null) {
                        error[0] = "Game state not initialized - start a game first";
                        GLog.n(error[0]);
                    } else {
                        Spell spell = SpellFactory.getSpellByName(finalSpellName);
                        if (spell != null) {
                            // For targeted spells, we'll use the castOnRandomTarget method which selects an appropriate target
                            // This bypasses the UI targeting and directly casts on a random valid target
                            spell.castOnRandomTarget(Dungeon.hero());
                            GLog.i("Casting spell '" + finalSpellName + "'");
                        } else {
                            error[0] = "Spell not found: " + finalSpellName;
                            GLog.n(error[0]);
                        }
                    }
                } catch (Exception e) {
                    error[0] = "Error casting spell: " + e.getMessage();
                    GLog.n(error[0]);
                } finally {
                    latch.countDown();
                }
            });

            // Wait for the spell casting to complete (up to 5 seconds)
            boolean completed = latch.await(5, TimeUnit.SECONDS);
            if (!completed) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"Timeout waiting for spell casting to complete\"}");
            }

            Map<String, Object> response = new HashMap<>();
            if (error[0] != null) {
                response.put("success", false);
                response.put("message", error[0]);
            } else {
                response.put("success", true);
                response.put("message", "Cast spell '" + spellName + "'");
            }
            response.put("spellType", spellName);
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", 
                new JSONObject(response).toString());
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Error casting spell: " + e.getMessage()).toString());
        }
    }

    public static NanoHTTPD.Response handleDebugCastSpellOnMob(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            String spellName = null;
            String mobType = null;
            boolean ownedOnly = false;

            if (query != null && !query.isEmpty()) {
                for (String param : query.split("&")) {
                    if (param.startsWith("spell=")) {
                        spellName = URLDecoder.decode(param.substring(6), "UTF-8");
                    } else if (param.startsWith("mobType=")) {
                        mobType = URLDecoder.decode(param.substring(8), "UTF-8");
                    } else if (param.equals("owned=true")) {
                        ownedOnly = true;
                    }
                }
            }

            if (spellName == null || spellName.isEmpty()) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("Missing spell parameter").toString());
            }
            if (mobType == null || mobType.isEmpty()) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("Missing mobType parameter").toString());
            }

            final String finalSpellName = spellName;
            final String finalMobType = mobType;
            final boolean finalOwnedOnly = ownedOnly;

            CountDownLatch latch = new CountDownLatch(1);
            final String[] error = new String[1];
            final boolean[] success = new boolean[1];

            GameLoop.pushUiTask(() -> {
                try {
                    if (Dungeon.hero() == null || Dungeon.level == null) {
                        error[0] = "Game state not initialized";
                    } else {
                        Spell spell = SpellFactory.getSpellByName(finalSpellName);
                        if (spell == null) {
                            error[0] = "Spell not found: " + finalSpellName;
                        } else {
                            Mob targetMob = null;
                            for (Mob mob : Dungeon.level.mobs) {
                                String entityKind = mob.getEntityKind();
                                String mobClassName = mob.getClass().getSimpleName();
                                boolean typeMatches = entityKind.equalsIgnoreCase(finalMobType)
                                    || mobClassName.equalsIgnoreCase(finalMobType)
                                    || entityKind.toLowerCase().contains(finalMobType.toLowerCase())
                                    || finalMobType.toLowerCase().contains(entityKind.toLowerCase());
                                if (typeMatches) {
                                    if (!finalOwnedOnly || mob.getOwnerId() == Dungeon.hero().getId()) {
                                        targetMob = mob;
                                        break;
                                    }
                                }
                            }
                            if (targetMob != null) {
                                spell.castOnTarget(Dungeon.hero(), targetMob);
                                success[0] = true;
                                GLog.i("Casting spell '" + finalSpellName + "' on " + finalMobType);
                            } else {
                                error[0] = "No matching mob found (type=" + finalMobType + ", owned=" + finalOwnedOnly + ")";
                            }
                        }
                    }
                } catch (Exception e) {
                    error[0] = "Error: " + e.getMessage();
                } finally {
                    latch.countDown();
                }
            });

            boolean completed = latch.await(5, TimeUnit.SECONDS);
            if (!completed) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"Timeout waiting for spell casting\"}");
            }

            Map<String, Object> response = new HashMap<>();
            if (error[0] != null) {
                response.put("success", false);
                response.put("message", error[0]);
            } else {
                response.put("success", success[0]);
                response.put("message", "Cast spell '" + spellName + "' on " + mobType);
            }
            response.put("spellType", spellName);
            response.put("mobType", mobType);
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                new JSONObject(response).toString());
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Error casting spell on mob: " + e.getMessage()).toString());
        }
    }

    public static NanoHTTPD.Response handleDebugCastSpellOnTarget(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            String spellName = null;
            String targetXStr = null;
            String targetYStr = null;

            if (query != null && !query.isEmpty()) {
                String[] params = query.split("&");
                for (String param : params) {
                    if (param.startsWith("type=")) {
                        spellName = URLDecoder.decode(param.substring(5), "UTF-8"); // Remove "type=" prefix
                    } else if (param.startsWith("x=")) {
                        targetXStr = URLDecoder.decode(param.substring(2), "UTF-8"); // Remove "x=" prefix
                    } else if (param.startsWith("y=")) {
                        targetYStr = URLDecoder.decode(param.substring(2), "UTF-8"); // Remove "y=" prefix
                    }
                }
            }

            if (spellName == null || spellName.isEmpty()) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("Missing spell type parameter").toString());
            }

            if (targetXStr == null || targetYStr == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("Missing x or y coordinate parameters").toString());
            }

            int targetX = Integer.parseInt(targetXStr);
            int targetY = Integer.parseInt(targetYStr);

            final String finalSpellName = spellName;
            final int finalTargetX = targetX;
            final int finalTargetY = targetY;
            
            // Use CountDownLatch to wait for spell casting to complete
            CountDownLatch latch = new CountDownLatch(1);
            final String[] error = new String[1];
            
            // Schedule the spell casting on the main game thread
            GameLoop.pushUiTask(() -> {
                try {
                    // Check if the game state is initialized in the main thread
                    if (Dungeon.hero() == null || Dungeon.level == null) {
                        error[0] = "Game state not initialized - start a game first";
                        GLog.n(error[0]);
                    } else {
                        // Validate coordinates in the main thread
                        if (finalTargetX < 0 || finalTargetX >= Dungeon.level.getWidth() || 
                            finalTargetY < 0 || finalTargetY >= Dungeon.level.getHeight()) {
                            error[0] = "Invalid coordinates: (" + finalTargetX + "," + finalTargetY + ")";
                            GLog.n(error[0]);
                        } else {
                            Spell spell = SpellFactory.getSpellByName(finalSpellName);
                            if (spell != null) {
                                int targetCell = finalTargetX + finalTargetY * Dungeon.level.getWidth();
                                Char target = null;
                                for (Mob mob : Dungeon.level.mobs) {
                                    if (mob.pos == targetCell) {
                                        target = mob;
                                        break;
                                    }
                                }
                                if (target == null && Dungeon.hero().pos == targetCell) {
                                    target = Dungeon.hero();
                                }
                                if (target != null) {
                                    spell.castOnTarget(Dungeon.hero(), target);
                                    GLog.i("Casting spell '" + finalSpellName + "' on target at (" + finalTargetX + "," + finalTargetY + ")");
                                } else {
                                    error[0] = "No character found at (" + finalTargetX + "," + finalTargetY + ")";
                                    GLog.n(error[0]);
                                }
                            } else {
                                error[0] = "Spell not found: " + finalSpellName;
                                GLog.n(error[0]);
                            }
                        }
                    }
                } catch (NumberFormatException e) {
                    error[0] = "Invalid coordinate format: " + e.getMessage();
                    GLog.n(error[0]);
                } catch (Exception e) {
                    error[0] = "Error casting spell on target: " + e.getMessage();
                    GLog.n(error[0]);
                } finally {
                    latch.countDown();
                }
            });

            // Wait for the spell casting to complete (up to 5 seconds)
            boolean completed = latch.await(5, TimeUnit.SECONDS);
            if (!completed) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"Timeout waiting for spell casting to complete\"}");
            }

            Map<String, Object> response = new HashMap<>();
            if (error[0] != null) {
                response.put("success", false);
                response.put("message", error[0]);
            } else {
                response.put("success", true);
                response.put("message", "Cast spell '" + spellName + "' on target (" + targetX + "," + targetY + ")");
            }
            response.put("spellType", spellName);
            response.put("x", targetX);
            response.put("y", targetY);
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", 
                new JSONObject(response).toString());
        } catch (NumberFormatException e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                createErrorResponse("Invalid coordinate format: " + e.getMessage()).toString());
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Error casting spell on target: " + e.getMessage()).toString());
        }
    }

    public static NanoHTTPD.Response handleDebugGetAvailableSpells(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            String affinity = null;

            if (query != null && !query.isEmpty()) {
                String[] params = query.split("&");
                for (String param : params) {
                    if (param.startsWith("affinity=")) {
                        affinity = URLDecoder.decode(param.substring(9), "UTF-8"); // Remove "affinity=" prefix
                        break;
                    }
                }
            }

            List<String> spells;
            if (affinity != null && !affinity.isEmpty()) {
                // Get spells for a specific affinity
                spells = SpellFactory.getSpellsByAffinity(affinity);
            } else {
                // Get all available spells
                spells = SpellFactory.getAllSpells();
            }

            Map<String, Object> response = new HashMap<>();
            response.put("count", spells.size());
            response.put("spells", spells);
            response.put("affinity", affinity != null ? affinity : "all");
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                new JSONObject(response).toString());
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Error getting available spells: " + e.getMessage()).toString());
        }
    }

    public static NanoHTTPD.Response handleDebugGetRecentLogs(NanoHTTPD.IHTTPSession session) {
        try {
            // Get recent log messages since the last call
            String[] recentLogs = GLog.getRecentMessagesSinceLastCall();

            Map<String, Object> response = new HashMap<>();
            response.put("count", recentLogs.length);
            response.put("logs", recentLogs);
            response.put("message", "Retrieved " + recentLogs.length + " recent log messages");

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                new JSONObject(response).toString());
        } catch (Exception e) {
            GLog.w("Error in handleDebugGetRecentLogs: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Error getting recent logs: " + e.getMessage()).toString());
        }
    }

    public static NanoHTTPD.Response handleDebugGetMobPositions(NanoHTTPD.IHTTPSession session) {
        try {
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Level not initialized - start a game first\"}");
            }

            StringBuilder mobsJson = new StringBuilder("[");
            boolean first = true;

            for (Mob mob : Dungeon.level.mobs) {
                if (!first) {
                    mobsJson.append(",");
                }

                int pos = mob.getPos();
                int x = pos % Dungeon.level.getWidth();
                int y = pos / Dungeon.level.getWidth();

                mobsJson.append(String.format(
                    "{\"id\":%d,\"type\":\"%s\",\"x\":%d,\"y\":%d,\"pos\":%d,\"hp\":%d,\"ht\":%d,\"state\":\"%s\"}",
                    mob.getId(),
                    mob.getEntityKind(),
                    x, y, pos,
                    mob.hp(),
                    mob.ht(),
                    mob.getState().getClass().getSimpleName()
                ));
                first = false;
            }
            mobsJson.append("]");

            String jsonString = String.format("{\"count\":%d,\"mobs\":%s}", Dungeon.level.mobs.size(), mobsJson.toString());

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", jsonString);
        } catch (Exception e) {
            GLog.w("Error in handleDebugGetMobPositions: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    public static NanoHTTPD.Response handleDebugGetHeroPosition(NanoHTTPD.IHTTPSession session) {
        try {
            if (Dungeon.hero() == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Hero not initialized - start a game first\"}");
            }

            int pos = Dungeon.hero().getPos();
            int x = pos % Dungeon.level.getWidth();
            int y = pos / Dungeon.level.getWidth();

            String jsonString = String.format(
                "{\"x\":%d,\"y\":%d,\"pos\":%d,\"class\":\"%s\"}",
                x, y, pos, Dungeon.hero().getHeroClass().name()
            );

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", jsonString);
        } catch (Exception e) {
            GLog.w("Error in handleDebugGetHeroPosition: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    public static NanoHTTPD.Response handleDebugMoveHero(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            int x = -1, y = -1;
            int cell = -1;

            if (query != null && !query.isEmpty()) {
                String[] params = query.split("&");
                for (String param : params) {
                    if (param.startsWith("x=")) {
                        x = Integer.parseInt(URLDecoder.decode(param.substring(2), "UTF-8"));
                    } else if (param.startsWith("y=")) {
                        y = Integer.parseInt(URLDecoder.decode(param.substring(2), "UTF-8"));
                    } else if (param.startsWith("cell=")) {
                        cell = Integer.parseInt(URLDecoder.decode(param.substring(5), "UTF-8"));
                    }
                }
            }

            if (Dungeon.hero() == null || Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Game not initialized - start a game first\"}");
            }

            // If x,y provided, convert to cell
            if (x >= 0 && y >= 0) {
                cell = x + y * Dungeon.level.getWidth();
            }

            if (cell < 0) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing coordinates. Provide x&y or cell parameter\"}");
            }

            if (!Dungeon.level.cellValid(cell)) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    String.format("{\"error\":\"Invalid cell: %d\"}", cell));
            }

            final int targetCell = cell;
            
            // Use CountDownLatch to wait for move to complete
            CountDownLatch latch = new CountDownLatch(1);
            final String[] error = new String[1];
            
            GameLoop.pushUiTask(() -> {
                try {
                    Dungeon.hero().nextAction(new Move(targetCell));
                    GLog.i("Moving hero to cell %d", targetCell);
                } catch (Exception e) {
                    error[0] = "Error moving hero: " + e.getMessage();
                    GLog.n(error[0]);
                } finally {
                    latch.countDown();
                }
            });

            // Wait for the move to complete (up to 5 seconds)
            boolean completed = latch.await(5, TimeUnit.SECONDS);
            if (!completed) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"Timeout waiting for hero move to complete\"}");
            }

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    createErrorResponse(error[0]).toString());
            }

            int respX = cell % Dungeon.level.getWidth();
            int respY = cell / Dungeon.level.getWidth();

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"message\":\"Moved to cell %d\",\"x\":%d,\"y\":%d,\"cell\":%d}",
                    cell, respX, respY, cell));
        } catch (Exception e) {
            GLog.w("Error in handleDebugMoveHero: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    public static NanoHTTPD.Response handleDebugHeroAttack(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            int x = -1, y = -1;
            int cell = -1;

            if (query != null && !query.isEmpty()) {
                String[] params = query.split("&");
                for (String param : params) {
                    if (param.startsWith("x=")) {
                        x = Integer.parseInt(URLDecoder.decode(param.substring(2), "UTF-8"));
                    } else if (param.startsWith("y=")) {
                        y = Integer.parseInt(URLDecoder.decode(param.substring(2), "UTF-8"));
                    } else if (param.startsWith("cell=")) {
                        cell = Integer.parseInt(URLDecoder.decode(param.substring(5), "UTF-8"));
                    }
                }
            }

            if (Dungeon.hero() == null || Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Game not initialized - start a game first\"}");
            }

            // If x,y provided, convert to cell
            if (x >= 0 && y >= 0) {
                cell = x + y * Dungeon.level.getWidth();
            }

            if (cell < 0) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing coordinates. Provide x&y or cell parameter\"}");
            }

            // Find mob at the target cell
            Char target = Actor.findChar(cell);
            if (target == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    String.format("{\"error\":\"No character found at cell %d\"}", cell));
            }

            if (!(target instanceof Mob)) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    String.format("{\"error\":\"Target at cell %d is not a mob\"}", cell));
            }

            final Mob targetMob = (Mob) target;
            final int targetCell = cell;
            
            // Use CountDownLatch to wait for attack to complete
            CountDownLatch latch = new CountDownLatch(1);
            final String[] error = new String[1];
            
            GameLoop.pushUiTask(() -> {
                try {
                    Dungeon.hero().nextAction(new Attack(targetMob));
                    GLog.i("Hero attacking %s at cell %d", targetMob.getEntityKind(), targetCell);
                } catch (Exception e) {
                    error[0] = "Error attacking: " + e.getMessage();
                    GLog.n(error[0]);
                } finally {
                    latch.countDown();
                }
            });

            // Wait for the attack to complete (up to 5 seconds)
            boolean completed = latch.await(5, TimeUnit.SECONDS);
            if (!completed) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"Timeout waiting for attack to complete\"}");
            }

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    createErrorResponse(error[0]).toString());
            }

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"message\":\"Attacked %s\",\"target\":\"%s\",\"cell\":%d}",
                    targetMob.getEntityKind(), targetMob.getEntityKind(), cell));
        } catch (Exception e) {
            GLog.w("Error in handleDebugHeroAttack: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    public static NanoHTTPD.Response handleDebugWaitTicks(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            int ticks = 10;

            if (query != null && !query.isEmpty()) {
                String[] params = query.split("&");
                for (String param : params) {
                    if (param.startsWith("ticks=")) {
                        try {
                            ticks = Integer.parseInt(URLDecoder.decode(param.substring(6), "UTF-8"));
                        } catch (Exception e) {
                            // Use default value
                        }
                        break;
                    }
                }
            }

            if (Dungeon.hero() == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("No hero in game").toString());
            }

            final int finalTicks = ticks;
            
            // Use CountDownLatch to wait for tick waiting to complete
            CountDownLatch latch = new CountDownLatch(1);
            final String[] error = new String[1];
            
            // Schedule tick waiting
            GameLoop.pushUiTask(() -> {
                try {
                    for (int i = 0; i < finalTicks; i++) {
                        // Process one game tick
                        Dungeon.hero().spendAndNext(1f);
                    }
                    GLog.i("Waited %d ticks", finalTicks);
                } catch (Exception e) {
                    error[0] = "Error waiting ticks: " + e.getMessage();
                    GLog.n(error[0]);
                } finally {
                    latch.countDown();
                }
            });

            // Wait for tick waiting to complete (up to 5 seconds)
            boolean completed = latch.await(5, TimeUnit.SECONDS);
            if (!completed) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"Timeout waiting for ticks to complete\"}");
            }

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    createErrorResponse(error[0]).toString());
            }

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"message\":\"Waited %d ticks\",\"ticks\":%d}", ticks, ticks));
        } catch (Exception e) {
            GLog.w("Error in handleDebugWaitTicks: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    // perf sampling: read framesSinceInit twice N seconds apart on the
    // client side - the delta is the render/loop rate of whatever platform
    // this is (GameLoop framesSinceInit increments once per loop pass)
    public static NanoHTTPD.Response handleDebugGetPerf(NanoHTTPD.IHTTPSession session) {
        try {
            GameLoop loop = GameLoop.instance();
            JSONObject json = new JSONObject();
            json.put("frames", loop != null ? loop.framesSinceInit : -1);
            json.put("depth", Dungeon.depth);
            json.put("mobs", Dungeon.level != null ? Dungeon.level.mobs.size() : 0);
            json.put("nowMs", System.currentTimeMillis());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json.toString());
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    public static NanoHTTPD.Response handleDebugGoToLevel(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            String levelId = null;
            int entranceCell = -1;

            if (query != null && !query.isEmpty()) {
                String[] params = query.split("&");
                for (String param : params) {
                    if (param.startsWith("id=")) {
                        levelId = URLDecoder.decode(param.substring(3), "UTF-8");
                    } else if (param.startsWith("entrance=")) {
                        entranceCell = Integer.parseInt(URLDecoder.decode(param.substring(9), "UTF-8"));
                    }
                }
            }

            if (levelId == null || levelId.isEmpty()) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing 'id' parameter\"}");
            }

            if (Dungeon.hero() == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Game not initialized - start a game first\"}");
            }

            // Check if level exists
            if (!DungeonGenerator.isLevelExist(levelId)) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    String.format("{\"error\":\"Level '%s' does not exist\"}", levelId));
            }

            // Create position, do NOT create the level here - DungeonGenerator.createLevel
            // calls Actor.clearActors() and would wipe the live game's actor registry
            // before the transition collects follower pets. The level is created by
            // the transition itself; an explicit entrance cell is applied after arrival.
            Position position = new Position();
            position.levelId = levelId;
            position.cellId = entranceCell;

            // Schedule InterlevelScene transition on GL thread and wait for level load
            InterlevelScene.scheduleAndWait(InterlevelScene.Mode.RETURN, position, "Switching to level: " + levelId);

            String levelKind = DungeonGenerator.getLevelKind(levelId);
            int depth = DungeonGenerator.getLevelDepth(levelId);

            int arrivedEntrance = entranceCell;
            if (arrivedEntrance < 0 && Dungeon.level != null) {
                arrivedEntrance = Dungeon.level.entrance;
            }

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"levelId\":\"%s\",\"kind\":\"%s\",\"depth\":%d,\"entrance\":%d}",
                    levelId, levelKind, depth, arrivedEntrance));
        } catch (Exception e) {
            GLog.w("Error in handleDebugGoToLevel: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    public static NanoHTTPD.Response handleDebugListLevels(NanoHTTPD.IHTTPSession session) {
        try {
            List<String> levelIds = DungeonGenerator.getLevelsList();

            StringBuilder json = new StringBuilder("{\"count\":").append(levelIds.size()).append(",\"levels\":[");

            boolean first = true;
            for (String levelId : levelIds) {
                if (!first) {
                    json.append(",");
                }
                String kind = DungeonGenerator.getLevelKind(levelId);
                int depth = DungeonGenerator.getLevelDepth(levelId);

                json.append(String.format("{\"id\":\"%s\",\"kind\":\"%s\",\"depth\":%d}",
                    levelId, kind, depth));
                first = false;
            }

            json.append("]}");

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json.toString());
        } catch (Exception e) {
            GLog.w("Error in handleDebugListLevels: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    public static NanoHTTPD.Response handleDebugGetExits(NanoHTTPD.IHTTPSession session) {
        try {
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Level not initialized - start a game first\"}");
            }

            String currentLevelId = DungeonGenerator.getCurrentLevelId();
            JSONArray exits = DungeonGenerator.getLevelExits(currentLevelId);

            StringBuilder json = new StringBuilder("{\"levelId\":\"").append(currentLevelId).append("\",\"exits\":[");

            for (int i = 0; i < exits.length(); i++) {
                if (i > 0) {
                    json.append(",");
                }
                String exitId = exits.getString(i);
                String kind = DungeonGenerator.getLevelKind(exitId);
                int depth = DungeonGenerator.getLevelDepth(exitId);
                json.append(String.format("{\"id\":\"%s\",\"kind\":\"%s\",\"depth\":%d}",
                    exitId, kind, depth));
            }

            json.append("]}");

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json.toString());
        } catch (Exception e) {
            GLog.w("Error in handleDebugGetExits: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    public static NanoHTTPD.Response handleDebugGetEntrances(NanoHTTPD.IHTTPSession session) {
        try {
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Level not initialized - start a game first\"}");
            }

            String currentLevelId = DungeonGenerator.getCurrentLevelId();
            JSONArray entrances = DungeonGenerator.getLevelEntrances(currentLevelId);

            StringBuilder json = new StringBuilder("{\"levelId\":\"").append(currentLevelId).append("\",\"entrances\":[");

            for (int i = 0; i < entrances.length(); i++) {
                if (i > 0) {
                    json.append(",");
                }
                String entranceId = entrances.getString(i);
                String kind = DungeonGenerator.getLevelKind(entranceId);
                int depth = DungeonGenerator.getLevelDepth(entranceId);
                json.append(String.format("{\"id\":\"%s\",\"kind\":\"%s\",\"depth\":%d}",
                    entranceId, kind, depth));
            }

            json.append("]}");

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json.toString());
        } catch (Exception e) {
            GLog.w("Error in handleDebugGetEntrances: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    public static NanoHTTPD.Response handleDebugDescendTo(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            String targetLevelId = null;

            if (query != null && !query.isEmpty()) {
                String[] params = query.split("&");
                for (String param : params) {
                    if (param.startsWith("id=")) {
                        targetLevelId = URLDecoder.decode(param.substring(3), "UTF-8");
                    }
                }
            }

            if (targetLevelId == null || targetLevelId.isEmpty()) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing 'id' parameter\"}");
            }

            if (Dungeon.hero() == null || Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Game not initialized - start a game first\"}");
            }

            // Verify the target is a valid exit from current level
            String currentLevelId = DungeonGenerator.getCurrentLevelId();
            JSONArray exits = DungeonGenerator.getLevelExits(currentLevelId);
            boolean validExit = false;
            for (int i = 0; i < exits.length(); i++) {
                if (exits.getString(i).equals(targetLevelId)) {
                    validExit = true;
                    break;
                }
            }
            if (!validExit) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    String.format("{\"error\":\"'%s' is not a valid exit from current level '%s'\",\"availableExits\":%s}",
                        targetLevelId, currentLevelId, exits.toString()));
            }

            // Schedule InterlevelScene transition on GL thread and wait for level load.
            // The position is the DESCEND destination itself - descend() would otherwise step
            // down from whatever tile the hero stands on and land somewhere else
            final Position position = new Position();
            position.levelId = targetLevelId;
            InterlevelScene.scheduleAndWait(InterlevelScene.Mode.DESCEND, position, "Descending to: " + targetLevelId);

            // report where the hero actually is, not the request
            String arrivedLevelId = DungeonGenerator.getCurrentLevelId();
            String levelKind = DungeonGenerator.getLevelKind(arrivedLevelId);
            int depth = DungeonGenerator.getLevelDepth(arrivedLevelId);

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"from\":\"%s\",\"to\":\"%s\",\"kind\":\"%s\",\"depth\":%d}",
                    currentLevelId, arrivedLevelId, levelKind, depth));
        } catch (Exception e) {
            GLog.w("Error in handleDebugDescendTo: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    // caveman: full load path (loadGame from bundle + level restore) - exercises
    // the pendingFollowers roster restore, like a crash+reload
    public static NanoHTTPD.Response handleDebugReloadGame(NanoHTTPD.IHTTPSession session) {
        try {
            if (Dungeon.hero() == null || Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Game not initialized - start a game first\"}");
            }

            String currentLevelId = DungeonGenerator.getCurrentLevelId();
            InterlevelScene.scheduleAndWait(InterlevelScene.Mode.CONTINUE, null, "Debug: reloading game");

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"reloadedFrom\":\"%s\",\"nowAt\":\"%s\"}",
                    currentLevelId, DungeonGenerator.getCurrentLevelId()));
        } catch (Exception e) {
            GLog.w("Error in handleDebugReloadGame: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    public static NanoHTTPD.Response handleDebugAscend(NanoHTTPD.IHTTPSession session) {
        try {
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Game not initialized - start a game first\"}");
            }

            String currentLevelId = DungeonGenerator.getCurrentLevelId();
            JSONArray entrances = DungeonGenerator.getLevelEntrances(currentLevelId);

            if (entrances.length() == 0) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    String.format("{\"error\":\"No entrance from current level '%s'\"}", currentLevelId));
            }

            if (entrances.length() > 1) {
                // Multiple entrances - return options
                StringBuilder options = new StringBuilder("[");
                for (int i = 0; i < entrances.length(); i++) {
                    if (i > 0) options.append(",");
                    String id = entrances.getString(i);
                    options.append(String.format("{\"id\":\"%s\",\"kind\":\"%s\",\"depth\":%d}",
                        id, DungeonGenerator.getLevelKind(id), DungeonGenerator.getLevelDepth(id)));
                }
                options.append("]");
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    String.format("{\"error\":\"Multiple entrances available\",\"entrances\":%s}", options.toString()));
            }

            String targetLevelId = entrances.getString(0);

            // Schedule InterlevelScene transition on GL thread and wait for level load
            final Position position = new Position();
            position.levelId = targetLevelId;
            InterlevelScene.scheduleAndWait(InterlevelScene.Mode.ASCEND, position, "Ascending to: " + targetLevelId);

            String levelKind = DungeonGenerator.getLevelKind(targetLevelId);
            int depth = DungeonGenerator.getLevelDepth(targetLevelId);

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"from\":\"%s\",\"to\":\"%s\",\"kind\":\"%s\",\"depth\":%d}",
                    currentLevelId, targetLevelId, levelKind, depth));
        } catch (Exception e) {
            GLog.w("Error in handleDebugAscend: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    // Alchemy System Debug Endpoints - the model lives in
    // scripts/lib/alchemy.lua; these handlers only parse the query and
    // marshal the lua answers (same response shapes as before the fold)

    private static NanoHTTPD.Response alchemyJson(String json, NanoHTTPD.Response.Status errorStatus) {
        if (json == null) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"lua error\"}");
        }
        NanoHTTPD.Response.Status status = NanoHTTPD.Response.Status.OK;
        if (json.contains("\"error\"")) {
            status = errorStatus;
        }
        return NanoHTTPD.newFixedLengthResponse(status, "application/json", json);
    }

    private static java.util.List<String> ingredientParams(NanoHTTPD.IHTTPSession session) {
        java.util.List<String> names = new ArrayList<>();
        String query = session.getQueryParameterString();
        if (query != null && !query.isEmpty()) {
            for (String param : query.split("&")) {
                if (param.startsWith("ingredient=")) {
                    try {
                        names.add(URLDecoder.decode(param.substring(11), "UTF-8"));
                    } catch (Exception e) {
                        return null;
                    }
                }
            }
        }
        return names;
    }

    private static String namesJson(java.util.List<String> names) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append("\"").append(names.get(i)).append("\"");
        }
        return sb.append("]").toString();
    }

    public static NanoHTTPD.Response handleAlchemyListRecipes(NanoHTTPD.IHTTPSession session) {
        String json = AlchemyBridge.callJson("apiListRecipes");
        return alchemyJson(json, NanoHTTPD.Response.Status.BAD_REQUEST);
    }

    public static NanoHTTPD.Response handleAlchemyGetRecipe(NanoHTTPD.IHTTPSession session) {
        java.util.List<String> names = ingredientParams(session);
        if (names == null || names.isEmpty()) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing ingredient parameters. Use ingredient=NAME for each ingredient.\"}");
        }
        return alchemyJson(AlchemyBridge.callJson("apiGetRecipe", namesJson(names)),
                NanoHTTPD.Response.Status.NOT_FOUND);
    }

    public static NanoHTTPD.Response handleAlchemyCraft(NanoHTTPD.IHTTPSession session) {
        java.util.List<String> names = ingredientParams(session);
        if (names == null || names.isEmpty()) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing ingredient parameters. Use ingredient=NAME for each ingredient.\"}");
        }
        if (Dungeon.hero() == null) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Hero not initialized - start a game first\"}");
        }
        int times = 1;
        String query = session.getQueryParameterString();
        if (query != null) {
            for (String param : query.split("&")) {
                if (param.startsWith("times=")) {
                    try {
                        times = Integer.parseInt(URLDecoder.decode(param.substring(6), "UTF-8"));
                    } catch (Exception e) {
                        // Use default value
                    }
                }
            }
        }
        // inventory + heaps are game-thread state; pushUiTaskAndWait runs the
        // task inline when the loop is down (headless/test use)
        final int finalTimes = times;
        final String[] json = new String[1];
        GameLoop.pushUiTaskAndWait(() -> json[0] =
                AlchemyBridge.callJson("apiCraft", Dungeon.hero(), namesJson(names), finalTimes));
        return alchemyJson(json[0], NanoHTTPD.Response.Status.BAD_REQUEST);
    }

    public static NanoHTTPD.Response handleAlchemyGetInventory(NanoHTTPD.IHTTPSession session) {
        if (Dungeon.hero() == null) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Hero not initialized - start a game first\"}");
        }
        return alchemyJson(AlchemyBridge.callJson("apiGetInventory", Dungeon.hero()),
                NanoHTTPD.Response.Status.BAD_REQUEST);
    }

    public static NanoHTTPD.Response handleAlchemyGiveItem(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            String itemType = null;
            int count = 1;
            int level = 0;

            if (query != null && !query.isEmpty()) {
                String[] params = query.split("&");
                for (String param : params) {
                    if (param.startsWith("type=")) {
                        itemType = URLDecoder.decode(param.substring(5), "UTF-8");
                    } else if (param.startsWith("count=")) {
                        try {
                            count = Integer.parseInt(URLDecoder.decode(param.substring(6), "UTF-8"));
                        } catch (NumberFormatException e) {
                            // Use default value
                        }
                    } else if (param.startsWith("level=")) {
                        try {
                            level = Integer.parseInt(URLDecoder.decode(param.substring(6), "UTF-8"));
                        } catch (NumberFormatException e) {
                            // Use default value
                        }
                    }
                }
            }

            if (itemType == null || itemType.isEmpty()) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing item type parameter\"}");
            }

            if (Dungeon.hero() == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Hero not initialized - start a game first\"}");
            }

            // caveman: inventory collection touches hero state - game thread only;
            // pushUiTaskAndWait runs inline when the loop is down (headless/test use)
            final String finalItemType = itemType;
            final int finalCount = count;
            final int finalLevel = level;
            final String[] error = new String[1];

            GameLoop.pushUiTaskAndWait(() -> {
                try {
                    for (int i = 0; i < finalCount; i++) {
                        Item item = ItemFactory.itemByName(finalItemType);
                        if (item != null) {
                            if (finalLevel > 0) {
                                item.upgrade(finalLevel);
                            }
                            Dungeon.hero().getBelongings().collect(item);
                        }
                    }
                    GLog.i("Gave %dx %s +%d to hero", finalCount, finalItemType, finalLevel);
                } catch (Exception e) {
                    error[0] = e.getMessage();
                }
            });

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    String.format("{\"error\":\"Internal error: %s\"}", error[0]));
            }

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"message\":\"Gave %dx %s +%d to hero\",\"type\":\"%s\",\"count\":%d,\"level\":%d}",
                    count, itemType, level, itemType, count, level));
        } catch (Exception e) {
            GLog.w("Error in handleAlchemyGiveItem: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    // test endpoint: /debug/item_info?type=<ItemFactory name> - inspect factory-fresh item (price drives FOR_SALE gating)
    public static NanoHTTPD.Response handleDebugItemInfo(NanoHTTPD.IHTTPSession session) {
        try {
            String itemType = null;
            String query = session.getQueryParameterString();
            if (query != null && !query.isEmpty()) {
                for (String param : query.split("&")) {
                    if (param.startsWith("type=")) {
                        itemType = URLDecoder.decode(param.substring(5), "UTF-8");
                    }
                }
            }

            if (itemType == null || itemType.isEmpty()) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing item type parameter\"}");
            }

            final String finalItemType = itemType;
            final String[] error = new String[1];
            final String[] json = new String[1];

            GameLoop.pushUiTaskAndWait(() -> {
                try {
                    Item item = ItemFactory.itemByName(finalItemType);
                    if (item == null || !item.valid()) {
                        error[0] = "unknown item: " + finalItemType;
                        return;
                    }
                    json[0] = String.format(
                        "{\"kind\":\"%s\",\"price\":%d,\"quantity\":%d,\"stackable\":%b,\"upgradable\":%b}",
                        item.getEntityKind(), item.price(), item.quantity(), item.stackable, item.isUpgradable());
                } catch (Exception e) {
                    error[0] = e.getMessage();
                }
            });

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.NOT_FOUND, "application/json",
                    String.format("{\"error\":\"%s\"}", error[0]));
            }

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json[0]);
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse(e.getMessage()).toString());
        }
    }

    // test endpoint: /debug/use_item?item=<entity kind>&action=<AC_x> - execute a hero item action
    public static NanoHTTPD.Response handleDebugUseItem(NanoHTTPD.IHTTPSession session) {
        try {
            String itemKind = null;
            String action = null;
            Integer cx = null, cy = null;
            String query = session.getQueryParameterString();
            if (query != null && !query.isEmpty()) {
                for (String param : query.split("&")) {
                    if (param.startsWith("item=")) {
                        itemKind = URLDecoder.decode(param.substring(5), "UTF-8");
                    } else if (param.startsWith("action=")) {
                        action = URLDecoder.decode(param.substring(7), "UTF-8");
                    } else if (param.startsWith("x=")) {
                        cx = Integer.parseInt(param.substring(2));
                    } else if (param.startsWith("y=")) {
                        cy = Integer.parseInt(param.substring(2));
                    }
                }
            }

            if (itemKind == null || action == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing item or action parameter\"}");
            }

            if (Dungeon.hero() == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Hero not initialized - start a game first\"}");
            }

            final String finalItemKind = itemKind;
            final String finalAction = action;
            final boolean doCast = cx != null && cy != null;
            final int castCellX = doCast ? cx : -1;
            final int castCellY = doCast ? cy : -1;
            final String[] error = new String[1];

            GameLoop.pushUiTaskAndWait(() -> {
                try {
                    Item item = Dungeon.hero().getBelongings().getItem(finalItemKind);
                    if (item == null) {
                        error[0] = "no item of kind: " + finalItemKind;
                        return;
                    }
                    if (doCast) {
                        // caveman: with a cell - real throw path (Ballistica + onThrow), no targeting UI
                        if (Dungeon.level == null) {
                            error[0] = "no level";
                            return;
                        }
                        item.cast(Dungeon.hero(), Dungeon.level.cell(castCellX, castCellY));
                    } else {
                        item.execute(Dungeon.hero(), finalAction);
                    }
                } catch (Exception e) {
                    error[0] = e.getMessage();
                }
            });

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    String.format("{\"error\":\"%s\"}", error[0]));
            }

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"item\":\"%s\",\"action\":\"%s\"}", itemKind, action));
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse(e.getMessage()).toString());
        }
    }

    public static NanoHTTPD.Response handleDebugScreenshot(NanoHTTPD.IHTTPSession session) {
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.NOT_IMPLEMENTED, "application/json",
            "{\"error\":\"Screenshot not supported on this platform\"}");
    }

    // /debug/party?class=WARRIOR[&x=&y=] - add a hero to the party; without
    // params lists it. switch=N (1-based index) hands control to hero N.
    // /debug/party_hero?class=WARRIOR - hero_status-shaped dump of that party member
    public static NanoHTTPD.Response handleDebugParty(NanoHTTPD.IHTTPSession session) {
        try {
            String className = null;
            int switchTo = 0;
            String query = session.getQueryParameterString();
            if (query != null) {
                for (String param : query.split("&")) {
                    if (param.startsWith("class=")) {
                        className = URLDecoder.decode(param.substring(6), "UTF-8");
                    }
                    if (param.startsWith("switch=")) {
                        switchTo = Integer.parseInt(param.substring(7));
                    }
                }
            }

            final String cls = className;
            final int target = switchTo;
            final boolean[] added = new boolean[1];
            final boolean[] switched = new boolean[1];

            GameLoop.pushUiTaskAndWait(() -> {
                if (cls != null) {
                    Hero companion = new Hero(GameLoop.getDifficulty());
                    HeroClass.valueOf(cls).initHero(companion);
                    // MP step 3 (bd 5mmz): companion collision tie-break offset
                    companion.initTurnOffset();
                    added[0] = Dungeon.addHero(companion, Level.INVALID_CELL);
                }
                if (target > 0 && target <= Dungeon.heroes().size()) {
                    switched[0] = Dungeon.switchToHero(Dungeon.heroes().get(target - 1));
                }
            });

            StringBuilder sb = new StringBuilder("{\"added\":").append(added[0])
                .append(",\"switched\":").append(switched[0]).append(",\"heroes\":[");
            boolean first = true;
            for (Hero partyHero : Dungeon.heroes()) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                sb.append(String.format(Locale.ROOT,
                    "{\"id\":%d,\"class\":\"%s\",\"active\":%b,\"alive\":%b,\"pos\":%d,\"hp\":%d,\"time\":%.2f}",
                    partyHero.getId(), partyHero.getHeroClass().name(), Dungeon.isActiveHero(partyHero),
                    partyHero.isAlive(), partyHero.getPos(), partyHero.hp(), partyHero.actorTime()));
            }
            sb.append("]}");
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", sb.toString());
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse(e.getMessage()).toString());
        }
    }

    // caveman: /debug/char_flags?id= (id may be "hero") - undead/naturalUndead/demon/hasBodyParts probe
    public static NanoHTTPD.Response handleDebugCharFlags(NanoHTTPD.IHTTPSession session) {
        try {
            String id = "hero";
            String query = session.getQueryParameterString();
            if (query != null) {
                for (String param : query.split("&")) {
                    if (param.startsWith("id=")) {
                        id = URLDecoder.decode(param.substring(3), "UTF-8");
                    }
                }
            }

            final Char[] target = new Char[1];
            final String[] error = new String[1];
            final String finalId = id;

            GameLoop.pushUiTaskAndWait(() -> {
                if (finalId.equals("hero")) {
                    target[0] = Dungeon.hero();
                    return;
                }
                try {
                    Char ch = CharsList.getById(Integer.parseInt(finalId));
                    if (ch == null || !ch.valid()) {
                        error[0] = "no char with id: " + finalId;
                        return;
                    }
                    target[0] = ch;
                } catch (NumberFormatException e) {
                    error[0] = "bad id: " + finalId;
                }
            });

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    String.format("{\"error\":\"%s\"}", error[0]));
            }
            if (target[0] == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"game not initialized\"}");
            }

            Char ch = target[0];
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"id\":%d,\"kind\":\"%s\",\"undead\":%b,\"naturalUndead\":%b,\"demon\":%b,\"hasBodyParts\":%b}",
                    ch.getId(), ch.getEntityKind(), ch.undead, ch.naturalUndead, ch.demon, ch.hasBodyParts()));
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse(e.getMessage()).toString());
        }
    }

    // caveman: /debug/char_desc?id= (id may be "hero") - what the mob tooltip says,
    // exercises the Char.getDescription script hook
    public static NanoHTTPD.Response handleDebugCharDesc(NanoHTTPD.IHTTPSession session) {
        try {
            String id = "hero";
            String query = session.getQueryParameterString();
            if (query != null) {
                for (String param : query.split("&")) {
                    if (param.startsWith("id=")) {
                        id = URLDecoder.decode(param.substring(3), "UTF-8");
                    }
                }
            }

            final Char[] target = new Char[1];
            final String[] error = new String[1];
            final String finalId = id;

            GameLoop.pushUiTaskAndWait(() -> {
                if (finalId.equals("hero")) {
                    target[0] = Dungeon.hero();
                    return;
                }
                try {
                    Char ch = CharsList.getById(Integer.parseInt(finalId));
                    if (ch == null || !ch.valid()) {
                        error[0] = "no char with id: " + finalId;
                        return;
                    }
                    target[0] = ch;
                } catch (NumberFormatException e) {
                    error[0] = "bad id: " + finalId;
                }
            });

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    String.format("{\"error\":\"%s\"}", error[0]));
            }
            if (target[0] == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"game not initialized\"}");
            }

            Char ch = target[0];
            String desc = ch.getDescription().replace("\"", "'");
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"id\":%d,\"kind\":\"%s\",\"desc\":\"%s\"}",
                    ch.getId(), ch.getEntityKind(), desc));
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse(e.getMessage()).toString());
        }
    }

    // caveman: /debug/journal - current journal records (feature + depth)
    public static NanoHTTPD.Response handleDebugJournal(NanoHTTPD.IHTTPSession session) {
        try {
            final List<String> records = new ArrayList<>();

            GameLoop.pushUiTaskAndWait(() -> {
                for (Journal.Record rec : Journal.records) {
                    records.add(String.format("%s|%d", rec.getFeature(), rec.depth));
                }
            });

            StringBuilder json = new StringBuilder("{\"success\":true,\"records\":[");
            for (int i = 0; i < records.size(); ++i) {
                if (i > 0) {
                    json.append(',');
                }
                String rec = records.get(i).replace("\"", "'");
                json.append('"').append(rec).append('"');
            }
            json.append("]}");
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json.toString());
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse(e.getMessage()).toString());
        }
    }

    // caveman: /debug/set_undead?id=&undead=&natural= - state fixture for undead-cure testing
    public static NanoHTTPD.Response handleDebugSetUndead(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            int id = -1;
            boolean undead = true;
            boolean natural = false;
            if (query != null) {
                for (String param : query.split("&")) {
                    if (param.startsWith("id=")) {
                        id = Integer.parseInt(param.substring(3));
                    } else if (param.startsWith("undead=")) {
                        undead = Boolean.parseBoolean(param.substring(7));
                    } else if (param.startsWith("natural=")) {
                        natural = Boolean.parseBoolean(param.substring(8));
                    }
                }
            }
            if (id < 0) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing id parameter\"}");
            }

            final int finalId = id;
            final boolean finalUndead = undead;
            final boolean finalNatural = natural;
            final String[] error = new String[1];

            GameLoop.pushUiTaskAndWait(() -> {
                Char ch = CharsList.getById(finalId);
                if (ch == null || !ch.valid()) {
                    error[0] = "no char with id: " + finalId;
                    return;
                }
                ch.setUndead(finalUndead);
                ch.naturalUndead = finalNatural;
            });

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    String.format("{\"error\":\"%s\"}", error[0]));
            }
            return handleDebugCharFlags(session);
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse(e.getMessage()).toString());
        }
    }

    // caveman: /debug/cell_info?x=&y= - what stands/lies/triggers on a cell
    public static NanoHTTPD.Response handleDebugCellInfo(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            int x = -1, y = -1;
            if (query != null) {
                for (String param : query.split("&")) {
                    if (param.startsWith("x=")) {
                        x = Integer.parseInt(param.substring(2));
                    } else if (param.startsWith("y=")) {
                        y = Integer.parseInt(param.substring(2));
                    }
                }
            }
            if (x < 0 || y < 0) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing x or y parameter\"}");
            }

            final int fx = x, fy = y;
            final String[] json = new String[1];
            final String[] error = new String[1];

            GameLoop.pushUiTaskAndWait(() -> {
                try {
                    Level level = Dungeon.level;
                    if (level == null) {
                        error[0] = "no level";
                        return;
                    }
                    int cell = level.cell(fx, fy);
                    StringBuilder sb = new StringBuilder("{");
                    sb.append(String.format("\"cell\":%d", cell));

                    Char ch = Actor.findChar(cell);
                    if (ch != null && ch.valid()) {
                        sb.append(String.format(",\"char\":{\"id\":%d,\"kind\":\"%s\",\"owned\":%b}",
                                ch.getId(), ch.getEntityKind(), ch.isPet()));
                    }

                    com.watabou.pixeldungeon.items.Heap heap = level.getHeap(cell);
                    if (heap != null) {
                        sb.append(String.format(",\"heap\":{\"type\":\"%s\",\"size\":%d,\"top\":\"%s\"}",
                                heap.type, heap.items.size(),
                                heap.peek() != null ? heap.peek().getEntityKind() : "?"));
                    }

                    com.nyrds.pixeldungeon.levels.objects.LevelObject lo = level.getTopLevelObject(cell);
                    if (lo != null) {
                        sb.append(String.format(",\"object\":{\"kind\":\"%s\",\"affectItems\":%b,\"interactive\":%b}",
                                lo.getEntityKind(), lo.affectItems(), lo.interactive()));
                    }
                    sb.append("}");
                    json[0] = sb.toString();
                } catch (Exception e) {
                    error[0] = e.getMessage();
                }
            });

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    String.format("{\"error\":\"%s\"}", error[0]));
            }
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json[0]);
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse(e.getMessage()).toString());
        }
    }

    // caveman: /debug/spawn_trap?x=&y=[&kind=ToxicTrap][&secret=false] - real LevelObject trap
    public static NanoHTTPD.Response handleDebugSpawnTrap(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            int x = -1, y = -1;
            String kind = LevelObjectsFactory.TOXIC_TRAP;
            boolean secret = false;
            if (query != null) {
                for (String param : query.split("&")) {
                    if (param.startsWith("x=")) {
                        x = Integer.parseInt(param.substring(2));
                    } else if (param.startsWith("y=")) {
                        y = Integer.parseInt(param.substring(2));
                    } else if (param.startsWith("kind=")) {
                        kind = URLDecoder.decode(param.substring(5), "UTF-8");
                    } else if (param.startsWith("secret=")) {
                        secret = Boolean.parseBoolean(param.substring(7));
                    }
                }
            }
            if (x < 0 || y < 0) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing x or y parameter\"}");
            }

            final int fx = x, fy = y;
            final String finalKind = kind;
            final boolean finalSecret = secret;
            final String[] error = new String[1];

            GameLoop.pushUiTaskAndWait(() -> {
                try {
                    Level level = Dungeon.level;
                    if (level == null) {
                        error[0] = "no level";
                        return;
                    }
                    int cell = level.cell(fx, fy);
                    level.putLevelObject(Trap.makeSimpleTrap(cell, finalKind, finalSecret));
                } catch (Exception e) {
                    error[0] = e.getMessage();
                }
            });

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    String.format("{\"error\":\"%s\"}", error[0]));
            }
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"x\":%d,\"y\":%d,\"kind\":\"%s\"}", x, y, kind));
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse(e.getMessage()).toString());
        }
    }

    public static NanoHTTPD.Response handleDebugToggleUI(NanoHTTPD.IHTTPSession session) {
        try {
            final boolean[] uiHidden = new boolean[1];
            // hideUI is only read when a GameScene is built: flip the flag and
            // re-apply it to the LIVE scene's HUD (no-op outside a game scene)
            GameLoop.pushUiTaskAndWait(() -> {
                GameScene.hideUI = !GameScene.hideUI;
                uiHidden[0] = GameScene.hideUI;
                Scene scene = GameLoop.scene();
                if (scene instanceof GameScene) {
                    ((GameScene) scene).applyHideUI();
                }
            });
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"uiHidden\":%b,\"message\":\"UI is now %s\"}",
                    uiHidden[0], uiHidden[0] ? "hidden" : "visible"));
        } catch (Exception e) {
            GLog.w("Error in handleDebugToggleUI: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    // caveman: UI test aid - shows a real window on the game thread and reports its
    // geometry against the WndHelper budget, so window layout can be verified
    // without tapping the actual UI. wnd=petbag|petoptions|petselect|herobag|optionstest
    // java-vs-lua sample pairs close the previous sample itself: no debug endpoint
    // dismisses a java window otherwise
    private static Window lastSampleWindow;

    // /debug/ui_tree: generic audit of every window currently in the scene -
    // per-element rects, text contents and over/underflow violations against
    // the window frame and the screen (UiAudit). Works for java windows and
    // ScriptedWindows alike, independent of sceneMode.
    public static NanoHTTPD.Response handleDebugUiTree(NanoHTTPD.IHTTPSession session) {
        final JSONObject[] holder = new JSONObject[1];
        GameLoop.pushUiTaskAndWait(() -> holder[0] = UiAudit.dumpSceneWindows());
        if (holder[0] == null) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                "{\"error\":\"ui task not executed within timeout\"}");
        }
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", holder[0].toString());
    }

    // /debug/text_metrics?start=1[&chars=1] starts the text-metrics special
    // mode for the current locale (TextMetricsDump: every string key's real
    // rendered width + line counts, optional per-codepoint widths); a poll
    // without start=1 reports the job and, once finished, its result
    public static NanoHTTPD.Response handleDebugTextMetrics(NanoHTTPD.IHTTPSession session) {
        boolean chars = "1".equals(BaseWebServer.queryParam(session, "chars"));
        JSONObject resp = "1".equals(BaseWebServer.queryParam(session, "start"))
                ? TextMetricsDump.start(chars) : TextMetricsDump.status();
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", resp.toString());
    }

    // the /debug/open_window registry: every sweepable window name, one entry
    // per case in the switch below. SINGLE SOURCE OF TRUTH for the harnesses -
    // /debug/window_list serves it, so ui_audit.py never hardcodes the list
    // and a new case here is swept automatically. Keep in sync with the switch.
    public static final String[] OPEN_WINDOW_REGISTRY = {
        // --- scripted lua windows (migration r1..r7 + s2..s6) ---
        "chooseway_lua", "chooseway_lua_lich", "tileskind_lua", "balance_lua",
        "stepontrap_lua", "chasmjump_lua", "resurrect_lua", "resurrect_lua_necro",
        "portal_lua", "portal_lua_return", "trade_buy_lua", "trade_sell_lua",
        "tabs_lua", "scroll_lua",
        "infoitem_lua", "infoitem_up_lua", "infoitem_heap_lua", "infocell_lua",
        "badge_lua", "classwnd_lua", "classwnd_mastery_lua",
        "charwnd_lua", "charwnd_mob_lua", "catalogus_lua",
        "petbag", "petoptions", "petselect", "wndpetitem_lua", "wndpetquantity_lua",
        "herobag", "wnditem_lua", "wndjournal_lua", "wndbuffinfo_lua",
        "wndherospells_lua", "wndspellinfo_lua", "wndlibrarycatalogue_lua",
        "wnditemalchemy_lua", "wndalchemy_lua", "wndrecipechecker_lua",
        "wndselectlanguage_lua", "wndingamemenu_lua", "wndsettingsingame_lua",
        "wndinuigsettings_lua", "wnduigsettings_lua", "wndgameplaysettings_lua",
        "wndgameplaycustomization_lua", "wnddifficultyoptions_lua",
        "wndshopoptions_lua", "wndsaveslotselect_lua", "wndrankingloading_lua",
        "settings",
        // --- remaining java windows (stays-java set) ---
        "optionstest", "msgtest", "msgplain", "infotest",
        "error_wnd", "story_wnd", "keys_wnd", "quest_wnd", "library_wnd",
        "hats_wnd", "hatinfo_wnd", "premiumsettings_wnd", "donate_wnd",
        "cryptodonate_wnd", "dontlikeads_wnd", "modselect_wnd", "modinfo_wnd",
        "installingmod_wnd",
    };

    // /debug/resume_game - un-pause the platform loop. The desktop window
    // pauses on focus loss (a harness-driven window resize steals focus) and
    // a paused loop renders no frames, so /debug/screenshot would hand back a
    // stale framebuffer forever. resume() touches GL (SystemText invalidate),
    // so it runs on the render thread through the ui task queue - the queue
    // drains while paused (GameLoop.drainUiTasksOnly), which is exactly the
    // state this endpoint exists to leave.
    public static NanoHTTPD.Response handleDebugResumeGame(NanoHTTPD.IHTTPSession session) {
        if (Game.instance() == null) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.SERVICE_UNAVAILABLE, "application/json",
                "{\"error\":\"no game instance\"}");
        }
        boolean wasPaused = Game.isPaused();
        boolean done = GameLoop.pushUiTaskAndWait(() -> {
            if (Game.isPaused()) {
                Game.instance().resume();
            }
        });
        if (!done) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.SERVICE_UNAVAILABLE, "application/json",
                "{\"error\":\"game loop not draining uiTasks - resume not applied\"}");
        }
        // string-built: android org.json declares put() with a checked JSONException
        String resp = "{\"success\":true,\"wasPaused\":" + wasPaused + "}";

        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", resp);
    }

    // /debug/window_list - the open_window registry as JSON. The sweep
    // harnesses derive their window set from this; a registry/switch drift
    // shows up as an unknown-wnd error instead of a silently unswept window.
    public static NanoHTTPD.Response handleDebugWindowList(NanoHTTPD.IHTTPSession session) {
        JSONArray arr = new JSONArray();
        for (String wnd : OPEN_WINDOW_REGISTRY) {
            arr.put(wnd);
        }
        // string-built: android org.json declares put() with a checked JSONException
        String resp = "{\"success\":true,\"windows\":" + arr.toString() + "}";
        
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", resp);
    }

    // /debug/window_tap?x=&y=[&screen=1] - a synthetic tap through the REAL
    // input path (Touchscreen.event), like a finger on the display. x/y are
    // window-local UI units - the same numbers /debug/ui_tree reports - so a
    // test can tap any dumped element (button label, tab, grid cell) without
    // a vision model. screen=1 takes raw framebuffer pixels instead. The tap
    // is converted through the top window's own camera (windows may live on
    // a resized camera), and the response names the deepest element hit.
    public static NanoHTTPD.Response handleDebugWindowTap(NanoHTTPD.IHTTPSession session) {
        float x = Float.NaN, y = Float.NaN;
        boolean screenUnits = false;
        try {
            String query = session.getQueryParameterString();
            if (query != null) {
                for (String param : query.split("&")) {
                    if (param.startsWith("x=")) {
                        x = Float.parseFloat(URLDecoder.decode(param.substring(2), "UTF-8"));
                    } else if (param.startsWith("y=")) {
                        y = Float.parseFloat(URLDecoder.decode(param.substring(2), "UTF-8"));
                    } else if (param.equals("screen=1")) {
                        screenUnits = true;
                    }
                }
            }
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                createErrorResponse("Bad x/y: " + e.getMessage()).toString());
        }
        if (Float.isNaN(x) || Float.isNaN(y)) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                "{\"error\":\"Missing x/y (window-local UI units; add screen=1 for framebuffer px)\"}");
        }

        final float fx = x, fy = y;
        final boolean screenPx = screenUnits;
        final JSONObject[] holder = new JSONObject[1];
        GameLoop.pushUiTaskAndWait(() -> {
            try {
                Window top = UiAudit.topWindow();
                Camera cam = top != null ? top.camera() : PixelScene.uiCamera;
                if (cam == null) {
                    holder[0] = createErrorResponse("no scene to tap");
                    return;
                }
                Point sp = screenPx ? new Point(Math.round(fx), Math.round(fy)) : cam.cameraToScreen(fx, fy);

                JSONObject resp = new JSONObject();
                resp.put("success", true);
                JSONObject tapped = new JSONObject();
                tapped.put("x", sp.x);
                tapped.put("y", sp.y);
                resp.put("screenPoint", tapped);
                if (top != null) {
                    // what the tap will land on, in the dump's window-local
                    // units - computed BEFORE the dispatch: the tap usually
                    // closes the window and hides its content
                    PointF local = cam.screenToCamera(sp.x, sp.y);
                    JSONObject hit = UiAudit.elementAt(top, local.x, local.y);
                    if (hit != null) {
                        resp.put("hit", hit);
                    }
                }

                Touchscreen.Touch touch = new Touchscreen.Touch(sp.x, sp.y);
                Touchscreen.event.dispatch(touch);
                Touchscreen.event.dispatch(touch.up());

                holder[0] = resp;
            } catch (Exception e) {
                holder[0] = createErrorResponse("window_tap failed: " + e.getMessage());
            }
        });
        if (holder[0] == null) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                "{\"error\":\"ui task not executed within timeout\"}");
        }
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", holder[0].toString());
    }

    public static NanoHTTPD.Response handleDebugOpenWindow(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            String wnd = null;
            if (query != null) {
                for (String param : query.split("&")) {
                    if (param.startsWith("wnd=")) {
                        wnd = URLDecoder.decode(param.substring(4), "UTF-8");
                        break;
                    }
                }
            }

            if (wnd == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Missing wnd parameter (petbag|petoptions|petselect|herobag|optionstest)\"}");
            }

            if (Dungeon.hero() == null || Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"Game state not initialized - start a game first\"}");
            }

            final String wndParam = wnd;
            final String[] result = new String[3];
            final JSONObject[] auditHolder = new JSONObject[1];
            final ScriptedWindow[] scriptedSample = new ScriptedWindow[1];
            // elements=1: include the full element-rect map in the audit
            // (default off - the sweep harness carries this response 3300x)
            final boolean withRects = query != null && query.contains("elements=1");

            GameLoop.pushUiTaskAndWait(() -> {
                // one sample at a time: hide whatever the previous open_window
                // call (or the game) left on the scene - the WHOLE stack, a
                // popup opened over a bag hid alone and the bag stayed under
                // every later sample (its title read as part of the pet bag)
                for (int i = 0; i < 10; i++) {
                    Window prev = UiAudit.topWindow();
                    if (prev == null) {
                        break;
                    }
                    prev.hide();
                }
                Hero hero = Dungeon.hero();
                switch (wndParam) {
                    case "petbag":
                    case "petoptions":
                    case "petselect": {
                        List<Mob> pets = PetInventoryManager.getHeroPets(hero);
                        if (pets.isEmpty()) {
                            result[0] = "ERROR: hero has no pets";
                            return;
                        }
                        Mob pet = pets.get(0);
                        // the pet family is lua (windows r2 s2): wndPetBag /
                        // wndPetInventoryOptions / wndPetSelect
                        Window w;
                        if (wndParam.equals("petbag")) {
                            w = ScriptedWindow.show("wndPetBag", hero, pet);
                        } else if (wndParam.equals("petoptions")) {
                            w = ScriptedWindow.show("wndPetInventoryOptions", hero, pet);
                        } else {
                            w = ScriptedWindow.show("wndPetSelect", hero);
                        }
                        if (w == null) {
                            result[0] = "ERROR: lua window failed to open";
                            return;
                        }
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "herobag": {
                        WndBag.select(hero, hero.getBelongings().backpack, null, WndBag.Mode.ALL, null, null);
                        Window w = ScriptedWindow.lastShown();
                        result[0] = w != null ? w.getClass().getSimpleName() : "wndBag(failed)";
                        result[1] = w != null ? String.valueOf(w.getWidth()) : "?";
                        result[2] = w != null ? String.valueOf(w.getHeight()) : "?";
                        break;
                    }
                    case "optionstest": {
                        // exercises the WndOptions overflow/scroll path
                        Window w = new WndOptions("WndOptions scroll test",
                            "A deliberately long message so the panel grows past the screen height on small displays.",
                            "Option One", "Option Two", "Option Three", "Option Four",
                            "Option Five", "Option Six", "Option Seven", "Option Eight") {
                            @Override
                            public void onSelect(int index) {
                            }
                        };
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = "WndOptions(sample)";
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "msgtest": {
                        // quest-popup shape: WndTitledMessage with long text
                        Window w = new WndTitledMessage(Icons.get(Icons.WARRIOR),
                            "Old beardy questgiver",
                            "Greetings, adventurer! I have a favour to ask of someone with your particular set of skills. " +
                            "Deep beneath the sewers lies a talisman of great importance, lost there by an ancestor of mine. " +
                            "The rats have carried it off into the darkness, and I am far too old to go crawling after it myself. " +
                            "Bring it back to me and I shall reward you handsomely - or at least tell you where the next " +
                            "dozen pages of tedious lore are hidden. Beware the goo, it bites. And should you descend further, know that the prison levels above the caves are haunted by things worse than rats: gaunt guards in rusted armour who do not sleep, and a warden whose name is spoken only in whispers. Pack antidoes, for the air itself festers down there, and whatever you do, do not drink from the red fountains however thirsty you become.");
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "msgplain": {
                        Window w = new WndMessage("Something important happened here and the message drags on: " +
                            "you have found a scroll that explains, at great length, the history of the dungeon, " +
                            "the lineage of its kings, the dietary habits of its gnolls, and several paragraphs of " +
                            "foreshadowing that will surely matter later. This line exists to make the window tall.");
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "infotest": {
                        // WndInfoItem/WndInfoCell shape: GenericInfo with long desc
                        Window w = new Window() {
                        };
                        GenericInfo.makeInfo(w, new ItemSprite(ItemFactory.itemByName("Sword")),
                            "Sword", 0xFFFFFF, "A rather ordinary sword of the kind that litters every dungeon floor. " +
                            "This particular specimen has seen better decades, yet it still holds an edge - barely - " +
                            "and its balance is adequate for slashing through rats, skeletons and the occasional " +
                            "unlucky mud contractor. Long description on purpose to test the scroll zone.");
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = "GenericInfoWindow";
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // choose-way lua dialog, both shapes (two ways / single LICH way)
                    case "chooseway_lua":
                    case "chooseway_lua_lich": {
                        boolean lich = wndParam.endsWith("_lich");
                        Item tome = ItemFactory.itemByName(lich ? "BlackSkullOfMastery" : "TomeOfMastery");
                        HeroSubClass way1 = Char.getSubClassByName(lich ? "LICH" : "GLADIATOR");
                        HeroSubClass way2 = lich ? null : Char.getSubClassByName("BERSERKER");
                        LuaValue way = LuaEngine.require("scripts/lib/chooseWay").get("show");
                        Window w = (Window) way.invoke(new LuaValue[]{CoerceJavaToLua.coerce(hero),
                            CoerceJavaToLua.coerce(tome), CoerceJavaToLua.coerce(way1),
                            way2 == null ? LuaValue.NIL : CoerceJavaToLua.coerce(way2)}).arg1().checkuserdata();
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // tiles-kind and weightstone-balance lua dialogs (sample items)
                    case "tileskind_lua":
                    case "balance_lua": {
                        boolean tiles = wndParam.startsWith("tileskind");
                        Window w = tiles
                                ? ScriptedWindow.showMethod("tilesKind", "make")
                                : ScriptedWindow.show("weightBalance",
                                        ItemFactory.itemByName("Sword"),
                                        ItemFactory.itemByName("Weightstone"));
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // step-on-trap and chasm-jump questions: lua dialogs
                    // (scripts/windows/{stepOnTrap,chasmJump}.lua, migration r3;
                    // the java WndOptions subclasses are gone)
                    case "stepontrap_lua":
                    case "chasmjump_lua": {
                        boolean trap = wndParam.startsWith("stepontrap");
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        Window w = ScriptedWindow.show(trap ? "stepOnTrap" : "chasmJump", hero);
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // alchemy cluster: lua windows (migration r2 s1; the java
                    // WndItemAlchemy/WndAlchemy/WndRecipeChecker are gone).
                    // Sample ingredients first so the per-item list is not empty
                    case "wnditemalchemy_lua":
                    case "wndalchemy_lua":
                    case "wndrecipechecker_lua": {
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        Item carcass = ItemFactory.itemByName("Carcass of Rat");
                        carcass.quantity(10);
                        hero.getBelongings().collect(carcass);
                        Item essence = ItemFactory.itemByName("VileEssence");
                        essence.quantity(10);
                        hero.getBelongings().collect(essence);
                        Window w;
                        if (wndParam.equals("wnditemalchemy_lua")) {
                            w = ScriptedWindow.show("wndItemAlchemy", carcass, hero, 1);
                        } else if (wndParam.equals("wndalchemy_lua")) {
                            w = ScriptedWindow.show("wndAlchemy", hero, 0);
                        } else {
                            w = ScriptedWindow.show("wndRecipeChecker", hero);
                        }
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // resurrect question: lua dialog (scripts/windows/resurrect.lua,
                    // migration r4; the java WndResurrect is gone). ResurrectHelper.show
                    // is the real death-flow trigger; resolve the dialog with buttons -
                    // a dismissed sample would take the abort path on the next save.
                    // reset() first keeps repeat calls clean. "cause" = the hero itself
                    // (any NamedEntityKind does for a layout/flow check).
                    case "resurrect_lua":
                    case "resurrect_lua_necro": {
                        boolean ankh = !wndParam.endsWith("_necro");
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        ResurrectHelper.reset();
                        Item ankhItem = ankh ? ItemFactory.itemByName("Ankh") : null;
                        Window w = ResurrectHelper.show(ankhItem, hero);
                        lastSampleWindow = w;
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // buy/sell dialog: lua (scripts/windows/tradeItem.lua, r4; the java
                    // WndTradeItem is gone) via the real TradeHelper.show trigger. The
                    // shopkeeper is an unspawned rat - only its backpack is used. Buy
                    // stock = 5 torches; the sell sample collects a fresh sword on the hero.
                    case "trade_buy_lua":
                    case "trade_sell_lua": {
                        boolean buying = wndParam.startsWith("trade_buy");
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        Mob shopkeeper = MobFactory.mobByName("Rat");
                        if (buying) {
                            Item stock = ItemFactory.itemByName("Torch");
                            stock.quantity(5);
                            shopkeeper.collect(stock);
                            TradeHelper.show(stock, shopkeeper, true);
                        } else {
                            Item goods = ItemFactory.itemByName("Sword");
                            hero.collect(goods);
                            TradeHelper.show(goods, shopkeeper, false);
                        }
                        Window w = ScriptedWindow.lastShown();
                        if (w == null) {
                            result[0] = "ERROR: trade window did not open";
                            return;
                        }
                        lastSampleWindow = w;
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // portal travel question: lua (scripts/objects/portal_gate.lua, r4;
                    // the java WndPortal/WndPortalReturn are gone). Layout check only -
                    // the real useUp+travel flow fires from a real portal interaction.
                    case "portal_lua":
                    case "portal_lua_return": {
                        boolean sender = !wndParam.endsWith("_return");
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        Window w = (Window) LuaEngine.require("scripts/objects/portal_gate")
                                .get("showTravelWindow")
                                .invoke(new LuaValue[]{CoerceJavaToLua.coerce(hero), CoerceJavaToLua.coerce(hero),
                                        sender ? LuaValue.TRUE : LuaValue.FALSE, CoerceJavaToLua.coerce(new Position("1", 1, 1))})
                                .arg1().checkuserdata();
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // r6a spec demos: tabs + scroll synthetic windows
                    // (scripts/windows/specDemo.lua - fixtures, not game flows)
                    case "tabs_lua":
                    case "scroll_lua": {
                        boolean tabs = wndParam.startsWith("tabs");
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        Window w = ScriptedWindow.showMethod("specDemo", tabs ? "showTabs" : "showScroll");
                        lastSampleWindow = w;
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // r6b: the item/heap info popup (scripts/windows/infoItem.lua;
                    // the java WndInfoItem is gone). Plain item, upgraded item
                    // (UPGRADED label tint) and a chest heap shape.
                    case "infoitem_lua":
                    case "infoitem_up_lua":
                    case "infoitem_heap_lua": {
                        boolean heap = wndParam.contains("_heap");
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        Item sample = ItemFactory.itemByName("Sword");
                        if (wndParam.endsWith("_up_lua")) {
                            sample.upgrade(2);
                            sample.identify();
                        }
                        if (heap) {
                            Heap sampleHeap = new Heap();
                            sampleHeap.type = Heap.Type.CHEST;
                            ScriptedWindow.showMethod("infoItem", "showHeap", sampleHeap);
                        } else {
                            ScriptedWindow.show("infoItem", sample);
                        }
                        Window w = ScriptedWindow.lastShown();
                        if (w == null) {
                            result[0] = "ERROR: info window did not open";
                            return;
                        }
                        lastSampleWindow = w;
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // r6c: the cell-examine popup (scripts/windows/infoCell.lua;
                    // the java WndInfoCell is gone): the hero's own cell - title +
                    // desc deterministic for layout checks.
                    case "infocell_lua": {
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        int cell = Dungeon.hero().getPos();
                        ScriptedWindow.show("infoCell", cell);
                        Window w = ScriptedWindow.lastShown();
                        if (w == null) {
                            result[0] = "ERROR: info cell window did not open";
                            return;
                        }
                        lastSampleWindow = w;
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // r6d: the badge popup (scripts/windows/badge.lua; the java
                    // WndBadge is gone): THIS_IS_SPARTA - deterministic desc + icon.
                    case "badge_lua": {
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        ScriptedWindow.show("badge", Badges.Badge.THIS_IS_SPARTA);
                        Window w = ScriptedWindow.lastShown();
                        if (w == null) {
                            result[0] = "ERROR: badge window did not open";
                            return;
                        }
                        lastSampleWindow = w;
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // r7b: the class popup (scripts/windows/classWnd.lua; the java
                    // WndClass is gone): perks tab; _mastery forces the mastery tab.
                    case "classwnd_lua":
                    case "classwnd_mastery_lua": {
                        boolean mastery = wndParam.contains("_mastery");
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        ScriptedWindow.showMethod("classWnd", "showEx", HeroClass.WARRIOR, mastery);
                        Window w = ScriptedWindow.lastShown();
                        if (w == null) {
                            result[0] = "ERROR: class window did not open";
                            return;
                        }
                        lastSampleWindow = w;
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // r7c: the char window (scripts/windows/charWnd.lua; the java
                    // WndChar is gone): the hero (Stats/Buffs/Info order) and a rat
                    // (Info first, mob action buttons).
                    case "charwnd_lua":
                    case "charwnd_mob_lua": {
                        boolean mob = wndParam.contains("_mob");
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        Char chr = mob ? MobFactory.mobByName("Rat") : Dungeon.hero();
                        ScriptedWindow.show("charWnd", chr, Dungeon.hero());
                        Window w = ScriptedWindow.lastShown();
                        if (w == null) {
                            result[0] = "ERROR: char window did not open";
                            return;
                        }
                        lastSampleWindow = w;
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // r7d: the catalog (scripts/windows/catalogus.lua; the java
                    // WndCatalogus is gone): potions page, scroll zone sized by
                    // the explicit window height.
                    case "catalogus_lua": {
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        ScriptedWindow.show("catalogus");
                        Window w = ScriptedWindow.lastShown();
                        if (w == null) {
                            result[0] = "ERROR: catalog window did not open";
                            return;
                        }
                        lastSampleWindow = w;
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "settings": {
                        // the settings windows are lua now (windows r2 s6)
                        Window w = ScriptedWindow.show("wndSettings");
                        if (w == null) {
                            result[0] = "ERROR: settings window did not open";
                            return;
                        }
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // ---- ui_audit registry (Mike 2026-12-12, bd muc9): every
                    // remaining openable window gets a one-call opener with its
                    // minimal fixture, so the ui_audit harness sweeps ALL Wnd*
                    // over langs x orientations through /debug/open_window
                    // alone. Layout audit only - no fixture here clicks a
                    // payment/ads/network button; the IAB/reward-video windows
                    // that need live services (WndMovieTheatre, WndPlayGames)
                    // and the permission/file-picker flow (WndModsDisclaimer,
                    // WndLocalModInstall) stay unreachable on purpose ----

                    // layer-3 lua windows (r2 s2..s4) without a case yet
                    case "wnditem_lua": {
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        Item goods = ItemFactory.itemByName("Sword");
                        Window w = ScriptedWindow.show("wndItem", goods, hero, true);
                        lastSampleWindow = w;
                        if (w == null) {
                            result[0] = "ERROR: wndItem did not open";
                            return;
                        }
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "wndjournal_lua": {
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        Window w = ScriptedWindow.show("wndJournal");
                        lastSampleWindow = w;
                        if (w == null) {
                            result[0] = "ERROR: wndJournal did not open";
                            return;
                        }
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // buff info: any CharModifier renders - the hero's class is
                    // a deterministic fixture (Hunger et al are lua data now)
                    case "wndbuffinfo_lua": {
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        CharUtils.showBuffInfo(HeroClass.MAGE);
                        Window w = ScriptedWindow.lastShown();
                        lastSampleWindow = w;
                        if (w == null) {
                            result[0] = "ERROR: wndBuffInfo did not open";
                            return;
                        }
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "wndherospells_lua": {
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        Window w = ScriptedWindow.show("wndHeroSpells", hero, null);
                        lastSampleWindow = w;
                        if (w == null) {
                            result[0] = "ERROR: wndHeroSpells did not open";
                            return;
                        }
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "wndspellinfo_lua": {
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        Spell spell = SpellFactory.getSpellByName("Heal");
                        Window w = ScriptedWindow.show("wndSpellInfo", spell, hero);
                        lastSampleWindow = w;
                        if (w == null) {
                            result[0] = "ERROR: wndSpellInfo did not open";
                            return;
                        }
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "wndlibrarycatalogue_lua": {
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        Window w = ScriptedWindow.show("wndLibraryCatalogue", Library.ITEM, "Items");
                        lastSampleWindow = w;
                        if (w == null) {
                            result[0] = "ERROR: wndLibraryCatalogue did not open";
                            return;
                        }
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // pet item/quantity: same pet fixture as petbag
                    case "wndpetitem_lua":
                    case "wndpetquantity_lua": {
                        List<Mob> pets = PetInventoryManager.getHeroPets(hero);
                        if (pets.isEmpty()) {
                            result[0] = "ERROR: hero has no pets";
                            return;
                        }
                        Mob pet = pets.get(0);
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        Item carry = ItemFactory.itemByName("Torch");
                        Window w = wndParam.equals("wndpetitem_lua")
                                ? ScriptedWindow.show("wndPetItem", hero, pet, carry)
                                : ScriptedWindow.show("wndPetQuantity", carry, hero, pet);
                        lastSampleWindow = w;
                        if (w == null) {
                            result[0] = "ERROR: pet item window did not open";
                            return;
                        }
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // language picker with the exact fixture the real settings
                    // window passes (wndSettings.lua langNames/lang pairs)
                    case "wndselectlanguage_lua": {
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        Window w = ScriptedWindow.showMethod("wndSelectLanguage", "show", "Language", new String[]{
                                "English", "Русский", "Français", "Polski", "Español", "한국말",
                                "Português brasileiro", "Italiano", "Deutsch", "简体中文", "繁體中文",
                                "Türkçe", "Украї́нська", "Bahasa Melayu", "Magyar Nyelv",
                                "Bahasa Indonesia", "Ελληνικά", "日本語"});
                        lastSampleWindow = w;
                        if (w == null) {
                            result[0] = "ERROR: wndSelectLanguage did not open";
                            return;
                        }
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // non-game set (r2 s5/s6, built-in-only): menus + settings family
                    case "wndingamemenu_lua":
                    case "wndsettingsingame_lua":
                    case "wndinuigsettings_lua":
                    case "wnduigsettings_lua":
                    case "wndgameplaysettings_lua": {
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        String name;
                        switch (wndParam) {
                            case "wndingamemenu_lua":
                                name = "wndInGameMenu";
                                break;
                            case "wndsettingsingame_lua":
                                name = "wndSettingsInGame";
                                break;
                            case "wndinuigsettings_lua":
                                name = "wndInGameUiSettings";
                                break;
                            case "wnduigsettings_lua":
                                name = "wndUiSettings";
                                break;
                            default:
                                name = "wndGameplaySettings";
                        }
                        Window w = ScriptedWindow.show(name);
                        lastSampleWindow = w;
                        if (w == null) {
                            result[0] = "ERROR: " + name + " did not open";
                            return;
                        }
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // challenge/facilitation customisation: the real caller shape
                    // is (true, "CHALLENGES", button); hideTarget=null is fine to
                    // open - it is only hidden together with the window
                    case "wndgameplaycustomization_lua": {
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        Window w = ScriptedWindow.show("wndGameplayCustomization", true, "CHALLENGES", null);
                        lastSampleWindow = w;
                        if (w == null) {
                            result[0] = "ERROR: wndGameplayCustomization did not open";
                            return;
                        }
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // difficulty options: startScene is only used by the select
                    // callback (startNewGame) - null is fine for a layout audit
                    case "wnddifficultyoptions_lua": {
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        Window w = ScriptedWindow.show("wndDifficultyOptions", (Object) null);
                        lastSampleWindow = w;
                        if (w == null) {
                            result[0] = "ERROR: wndDifficultyOptions did not open";
                            return;
                        }
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "wndshopoptions_lua": {
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        Mob shopkeeper = MobFactory.mobByName("Rat");
                        Window w = ScriptedWindow.show("wndShopOptions", shopkeeper, hero);
                        lastSampleWindow = w;
                        if (w == null) {
                            result[0] = "ERROR: wndShopOptions did not open";
                            return;
                        }
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "wndsaveslotselect_lua": {
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        // the java shell opens the lua window; no slot is
                        // selected here so no save/load happens
                        WndSaveSlotSelect.show(false, "UI audit");
                        Window w = ScriptedWindow.lastShown();
                        lastSampleWindow = w;
                        if (w == null) {
                            result[0] = "ERROR: wndSaveSlotSelect did not open";
                            return;
                        }
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "wndrankingloading_lua": {
                        if (lastSampleWindow != null) {
                            lastSampleWindow.hide();
                        }
                        Window w = ScriptedWindow.show("wndRankingLoading");
                        lastSampleWindow = w;
                        if (w == null) {
                            result[0] = "ERROR: wndRankingLoading did not open";
                            return;
                        }
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }

                    // remaining java windows (stays-java set)
                    case "error_wnd": {
                        Window w = new WndError("UI audit sample: a deliberately long error message "
                                + "so the multiline wrap path is exercised against the window frame.");
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "story_wnd": {
                        Window w = new WndStory("UI audit sample story text. The story window scrolls "
                                + "a long narrative against the screen height, so a long paragraph is "
                                + "exactly what the layout audit should see. It keeps going to make sure "
                                + "several wrapped lines and the scroll path are on screen at once.");
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "keys_wnd": {
                        Window w = new WndKeys();
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "hats_wnd": {
                        Window w = new WndHats();
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // hat info shows the buy flow but the fixture never clicks it
                    case "hatinfo_wnd": {
                        Window w = new WndHatInfo("PlagueDoctorMask", "");
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "premiumsettings_wnd": {
                        Window w = new WndPremiumSettings();
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // donate windows: opening is local (crypto QR text), the IAP
                    // call only fires from a real button click
                    case "donate_wnd": {
                        Window w = new WndDonate();
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "cryptodonate_wnd": {
                        Window w = new WndCryptoDonate();
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "dontlikeads_wnd": {
                        Window w = new WndDontLikeAds();
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "quest_wnd": {
                        Mob questgiver = MobFactory.mobByName("Rat");
                        Window w = new WndQuest(questgiver,
                                "UI audit sample quest text with a deliberately long line to wrap.");
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "installingmod_wnd": {
                        Window w = new WndInstallingMod();
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "modselect_wnd": {
                        Window w = new WndModSelect();
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    // the active mod from the local prefs is a real installed ModDesc
                    case "modinfo_wnd": {
                        ModDesc desc = Mods.getModDesc(ModdingMode.activeMod(), GamePreferences.uiLanguage());
                        if (desc == null) {
                            result[0] = "ERROR: no installed mod to describe";
                            return;
                        }
                        Window w = new WndModInfo(desc);
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    case "library_wnd": {
                        Window w = new WndLibrary();
                        lastSampleWindow = w;
                        GameScene.show(w);
                        result[0] = w.getClass().getSimpleName();
                        result[1] = String.valueOf(w.getWidth());
                        result[2] = String.valueOf(w.getHeight());
                        break;
                    }
                    default:
                        result[0] = "ERROR: unknown wnd " + wndParam;
                }

                // generic audit of the sample (element rects, texts and
                // over/underflow violations vs the window frame / the screen),
                // computed in the SAME ui task as the open: the top window is
                // the sample when its scene.add already drained, otherwise the
                // case's own window reference (java windows add via
                // GameScene.show, which defers a tick)
                Window sample = UiAudit.topWindow();
                if (sample == null) {
                    sample = lastSampleWindow;
                }
                if (sample != null) {
                    auditHolder[0] = UiAudit.dumpWindow(sample, withRects);
                    if (sample instanceof ScriptedWindow) {
                        scriptedSample[0] = (ScriptedWindow) sample;
                    }
                }
            });

            if (result[0] != null && result[0].startsWith("ERROR")) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"" + result[0] + "\"}");
            }

            JSONObject resp = new JSONObject();
            resp.put("success", true);
            resp.put("window", result[0]);
            resp.put("size", result[1] + "x" + result[2]);
            resp.put("budget", WndHelper.getFullscreenWidth() + "x" + WndHelper.getAlmostFullscreenHeight());
            if (auditHolder[0] != null && auditHolder[0].length() > 0) {
                resp.put("audit", auditHolder[0]);
                Camera ui = PixelScene.uiCamera;
                if (ui != null) {
                    resp.put("screen", Math.round(ui.width) + "x" + Math.round(ui.height));
                }
                // window vs screen (UI canvas): the all-langs autotest fails on
                // false - a clean window can still be cut by the display, in
                // either orientation. Inner window rect only: the translucent
                // chrome shadow spilling a couple of px past the canvas is
                // cosmetic, cut CONTENT is the bug this exists for
                resp.put("fits", auditHolder[0].optBoolean("fits", false));
            }
            // legacy ScriptedWindow fields: only when THIS sample is a
            // ScriptedWindow (a java sample must not leak a stale scripted
            // window's dump)
            if (scriptedSample[0] != null) {
                resp.put("layout", scriptedSample[0].layoutDump());
                resp.put("scriptedId", scriptedSample[0].getScriptedId());
                // empty = clean layout; non-empty = the all-langs autotest fails
                resp.put("overflow", scriptedSample[0].overflowDump());
            }
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", resp.toString());
        } catch (Exception e) {
            GLog.w("Error in handleDebugOpenWindow: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    // caveman: /debug/window_click?index=N - press button N (1-based) of the last
    // shown ScriptedWindow exactly like a touch would (hide + lua callback)
    public static NanoHTTPD.Response handleDebugWindowClick(NanoHTTPD.IHTTPSession session) {
        try {
            int index = 1;
            String query = session.getQueryParameterString();
            if (query != null) {
                for (String param : query.split("&")) {
                    if (param.startsWith("index=")) {
                        index = Integer.parseInt(param.substring(6));
                    }
                }
            }

            final int button = index;
            final String[] result = new String[2];

            GameLoop.pushUiTaskAndWait(() -> {
                ScriptedWindow wnd = ScriptedWindow.lastShown();
                if (wnd == null) {
                    result[0] = "ERROR: no live ScriptedWindow";
                    return;
                }
                int before = wnd.getMembersCount();
                wnd.debugClick(button);
                result[0] = "clicked " + button + " of " + before;
            });

            if (result[0] != null && result[0].startsWith("ERROR")) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"" + result[0] + "\"}");
            }

            JSONObject resp = new JSONObject();
            resp.put("success", true);
            resp.put("result", result[0]);
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", resp.toString());
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    // caveman: /debug/set_lang?lang=xx - switch the UI language exactly like
    // the settings dialog does (GamePreferences.uiLanguage = pref + string
    // reload + scene reset). The all-languages window audit drives this;
    // GamePreferences is not in the lua interface map, so lua_eval can't.
    // No (or empty) lang = read-only: return the current language.
    // lang is validated BEFORE uiLanguage touches the pref: a bad code dies
    // in StringsManager.useLocale (ModError) and would take the main thread
    // (and the persisted locale) down with it.
    public static NanoHTTPD.Response handleDebugSetLanguage(NanoHTTPD.IHTTPSession session) {
        try {
            String lang = "";
            String query = session.getQueryParameterString();
            if (query != null) {
                for (String param : query.split("&")) {
                    if (param.startsWith("lang=")) {
                        lang = URLDecoder.decode(param.substring(5), "UTF-8");
                    }
                }
            }
            if (!lang.isEmpty() && !lang.matches("[a-z]{2,3}(_[A-Za-z]{2})?")) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"bad lang code: " + lang + "\"}");
            }
            // uiLanguage writes the pref BEFORE StringsManager.useLocale
            // resolves the file - a missing strings_<lang>.json would poison
            // the persisted locale for the next boot, so pre-check it
            // (only where the game reads strings_<lang>.json at all: android
            // resolves them from resources, and there the file never exists)
            boolean jsonStrings = ModdingMode.isResourceExists(
                    "strings_" + GamePreferences.uiLanguage() + ".json");
            if (!lang.isEmpty() && jsonStrings && !ModdingMode.isResourceExists("strings_" + lang + ".json")) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"no strings_" + lang + ".json\"}");
            }
            String[] error = new String[1];
            if (!lang.isEmpty()) {
                final String target = lang;
                GameLoop.pushUiTaskAndWait(() -> {
                    try {
                        GamePreferences.uiLanguage(target);
                    } catch (Exception e) {
                        error[0] = e.getMessage();
                    }
                });
            }
            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"switch failed: " + error[0] + "\"}");
            }
            JSONObject resp = new JSONObject();
            resp.put("success", true);
            resp.put("lang", GamePreferences.uiLanguage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", resp.toString());
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    // caveman: /debug/ui_slots - dump the live WndBag item grid (item kind + icon
    // frame rect per slot) so icon corruption ("?" slots) is observable without
    // reading pixels; reflection because ItemButton.icon/item are not public
    public static NanoHTTPD.Response handleDebugUiSlots(NanoHTTPD.IHTTPSession session) {
        try {
            final JSONObject resp = new JSONObject();
            GameLoop.pushUiTaskAndWait(() -> {
                try {
                    Gizmo root = GameLoop.instance().scene;
                    if (root == null) {
                        root = ScriptedWindow.lastShown();
                    }
                    if (root == null) {
                        resp.put("error", "no scene and no live scripted window");
                        return;
                    }
                    JSONArray slots = new JSONArray();
                    collectUiSlots(root, slots);
                    resp.put("window", root.getClass().getSimpleName());
                    resp.put("parented", root.getParent() != null);
                    resp.put("slots", slots);
                } catch (Exception e) {
                    try {
                        resp.put("error", e.toString());
                    } catch (Exception ignored) {
                    }
                }
            });
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", resp.toString());
        } catch (Exception e) {
            GLog.w("Error in handleDebugUiSlots: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    private static void collectUiSlots(Gizmo g, JSONArray out) throws Exception {
        if (g instanceof ItemSlot) {
            JSONObject o = new JSONObject();
            Field fItem = findDeclaredField(g.getClass(), "item");
            if (fItem != null) {
                fItem.setAccessible(true);
                Object it = fItem.get(g);
                o.put("item", it == null ? "null" :
                    (((Item) it).getEntityKind() + (((Item) it).valid() ? "" : "#invalid")));
            } else {
                o.put("item", "?");
            }
            Field fIcon = findDeclaredField(ItemSlot.class, "icon");
            if (fIcon != null) {
                fIcon.setAccessible(true);
                Object icon = fIcon.get(g);
                if (icon instanceof ItemSprite) {
                    o.put("iconVisible", ((ItemSprite) icon).getVisible());
                    Field fFrame = findDeclaredField(ItemSprite.class, "frame");
                    if (fFrame == null) {
                        fFrame = findDeclaredField(icon.getClass(), "frame");
                    }
                    if (fFrame != null) {
                        fFrame.setAccessible(true);
                        RectF r = (RectF) fFrame.get(icon);
                        if (r != null) {
                            o.put("frame", String.format(java.util.Locale.ROOT, "(%.3f,%.3f %.3f,%.3f)",
                                r.left, r.top, r.right, r.bottom));
                        }
                    }
                }
            }
            out.put(o);
        } else if (g instanceof ItemSprite) {
            // world heap sprites: report linked heap pos/type + current frame
            Field fHeap = findDeclaredField(ItemSprite.class, "heap");
            if (fHeap != null) {
                fHeap.setAccessible(true);
                Object heap = fHeap.get(g);
                if (heap instanceof Heap) {
                    JSONObject o = new JSONObject();
                    o.put("heapPos", ((Heap) heap).pos);
                    o.put("heapType", ((Heap) heap).type.toString());
                    o.put("iconVisible", g.getVisible());
                    Field fFrame = findDeclaredField(ItemSprite.class, "frame");
                    if (fFrame == null) {
                        fFrame = findDeclaredField(g.getClass(), "frame");
                    }
                    if (fFrame != null) {
                        fFrame.setAccessible(true);
                        RectF r = (RectF) fFrame.get(g);
                        if (r != null) {
                            o.put("frame", String.format(java.util.Locale.ROOT, "(%.3f,%.3f %.3f,%.3f)",
                                r.left, r.top, r.right, r.bottom));
                        }
                    }
                    out.put(o);
                }
            }
        }
        if (g instanceof Group) {
            Group grp = (Group) g;
            for (int i = 0; i < grp.getLength(); i++) {
                collectUiSlots(grp.getMember(i), out);
            }
        }
    }

    private static Field findDeclaredField(Class<?> cls, String name) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }


    public static NanoHTTPD.Response handleDebugRevealMap(NanoHTTPD.IHTTPSession session) {
        try {
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"No level loaded\"}");
            }

            // caveman: fog + visibility arrays are game-thread state
            final String[] error = new String[1];

            GameLoop.pushUiTaskAndWait(() -> {
                try {
                    if (Dungeon.visible == null) {
                        Dungeon.visible = new boolean[Dungeon.level.getLength()];
                    }

                    // Reveal entire map
                    Arrays.fill(Dungeon.visible, true);
                    if (Dungeon.level.visited != null) {
                        Arrays.fill(Dungeon.level.visited, true);
                    }
                    if (Dungeon.level.mapped != null) {
                        Arrays.fill(Dungeon.level.mapped, true);
                    }

                    // Update fog of war
                    GameScene.updateFog();
                } catch (Exception e) {
                    error[0] = e.getMessage();
                }
            });

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    String.format("{\"error\":\"Internal error: %s\"}", error[0]));
            }

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                "{\"success\":true,\"message\":\"Map revealed\"}");
        } catch (Exception e) {
            GLog.w("Error in handleDebugRevealMap: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    public static NanoHTTPD.Response handleDebugGetWarehouseRooms(NanoHTTPD.IHTTPSession session) {
        try {
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    "{\"error\":\"No level loaded\"}");
            }
            List<Map<String, Integer>> warehouseRooms = new ArrayList<>();

            // Check all rooms for warehouse type
            if (Dungeon.level instanceof RegularLevel) {
                RegularLevel regularLevel =
                    (RegularLevel) Dungeon.level;

                Set<Room> levelRooms = regularLevel.getRooms();
                for (Room room : levelRooms) {
                    if (room.type == Room.Type.WAREHOUSE) {
                        Map<String, Integer> roomInfo = new HashMap<>();
                        roomInfo.put("left", room.left);
                        roomInfo.put("right", room.right);
                        roomInfo.put("top", room.top);
                        roomInfo.put("bottom", room.bottom);
                        roomInfo.put("centerX", (room.left + room.right) / 2);
                        roomInfo.put("centerY", (room.top + room.bottom) / 2);

                        // Find entrance position
                        if (room.entrance() != null) {
                            roomInfo.put("entranceX", room.entrance().x);
                            roomInfo.put("entranceY", room.entrance().y);
                        }

                        warehouseRooms.add(roomInfo);
                    }
                }
            }

            Map<String, Object> response = new HashMap<>();
            response.put("success", true);
            response.put("warehouseRooms", warehouseRooms);
            response.put("count", warehouseRooms.size());

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                new JSONObject(response).toString());
        } catch (Exception e) {
            GLog.w("Error in handleDebugGetWarehouseRooms: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    // ---- LLM control surface ----
    // caveman: one call per loop tick for an agent. observe = full frame,
    // hero_status = cheap poll, get_map = planning grid.

    // caveman: alive/pos/action poll - lets a driver WAIT instead of sleep()
    public static NanoHTTPD.Response handleDebugHeroStatus(NanoHTTPD.IHTTPSession session) {
        try {
            if (Dungeon.hero() == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("Hero not initialized - start a game first").toString());
            }

            var hero = Dungeon.hero();
            int pos = hero.getPos();
            int x = -1, y = -1;
            if (Dungeon.level != null) {
                int width = Dungeon.level.getWidth();
                x = pos % width;
                y = pos / width;
            }

            // caveman: no curAction == idle. that is the thing a driver polls for.
            var action = hero.getCurAction();
            String actionName = (action == null) ? "idle" : action.getClass().getSimpleName();

            String levelId = (Dungeon.level != null) ? DungeonGenerator.getCurrentLevelId() : "";

            String jsonString = String.format(Locale.ROOT, 
                "{\"alive\":%b,\"hp\":%d,\"ht\":%d,\"pos\":%d,\"x\":%d,\"y\":%d,\"action\":\"%s\",\"levelId\":\"%s\",\"depth\":%d,\"speed\":%f,\"str\":%d}",
                hero.isAlive(),
                hero.hp(),
                hero.ht(),
                pos, x, y,
                actionName,
                levelId,
                Dungeon.depth,
                hero.speed(),
                hero.effectiveSTR()
            );

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", jsonString);
        } catch (Exception e) {
            GLog.w("Error in handleDebugHeroStatus: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    // caveman: atomic frame. agent reads this ONE response and decides.
    // visible mobs + items + stairs + hero vitals, all from the same tick.
    public static NanoHTTPD.Response handleDebugObserve(NanoHTTPD.IHTTPSession session) {
        try {
            if (Dungeon.hero() == null || Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("Game state not initialized - start a game first").toString());
            }

            var hero = Dungeon.hero();
            Level level = Dungeon.level;
            int width = level.getWidth();
            int height = level.getHeight();
            int heroPos = hero.getPos();

            JSONObject root = new JSONObject();
            root.put("levelId", DungeonGenerator.getCurrentLevelId());
            root.put("depth", Dungeon.depth);
            root.put("width", width);
            root.put("height", height);

            // hero vitals + current action
            JSONObject heroJson = new JSONObject();
            heroJson.put("class", hero.className());
            heroJson.put("level", hero.lvl());
            heroJson.put("hp", hero.hp());
            heroJson.put("max_hp", hero.ht());
            heroJson.put("str", hero.effectiveSTR());
            heroJson.put("gold", hero.gold());
            var hunger = hero.hunger();
            heroJson.put("hunger", hunger.level());
            heroJson.put("starving", hero.isStarving());
            heroJson.put("x", heroPos % width);
            heroJson.put("y", heroPos / width);
            var action = hero.getCurAction();
            heroJson.put("action", (action == null) ? "idle" : action.getClass().getSimpleName());
            JSONArray buffsJson = new JSONArray();
            for (var buff : hero.buffs()) {
                JSONObject buffJson = new JSONObject();
                buffJson.put("name", buff.getEntityKind());
                buffJson.put("level", buff.level());
                buffsJson.put(buffJson);
            }
            heroJson.put("buffs", buffsJson);
            root.put("hero", heroJson);

            // visible mobs
            JSONArray mobsJson = new JSONArray();
            for (Mob mob : level.mobs) {
                int mobPos = mob.getPos();
                if (!Dungeon.visible[mobPos]) {
                    continue;
                }
                JSONObject mobJson = new JSONObject();
                mobJson.put("id", mob.getId());
                mobJson.put("type", mob.getEntityKind());
                mobJson.put("x", mobPos % width);
                mobJson.put("y", mobPos / width);
                mobJson.put("hp", mob.hp());
                mobJson.put("ht", mob.ht());
                mobJson.put("state", mob.getState().getClass().getSimpleName());
                mobJson.put("dist", level.distance(heroPos, mobPos));
                mobJson.put("owned", mob.getOwnerId() == hero.getId());
                mobJson.put("remote", isRemote(mob));
                mobsJson.put(mobJson);
            }
            root.put("mobs", mobsJson);

            // visible item heaps
            JSONArray itemsJson = new JSONArray();
            Field heapsField = Level.class.getDeclaredField("heaps");
            heapsField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Integer, Heap> heaps = (Map<Integer, Heap>) heapsField.get(level);
            for (Map.Entry<Integer, Heap> entry : heaps.entrySet()) {
                int heapPos = entry.getKey();
                if (!Dungeon.visible[heapPos]) {
                    continue;
                }
                Item item = entry.getValue().peek();
                if (item == null) {
                    continue;
                }
                JSONObject itemJson = new JSONObject();
                itemJson.put("x", heapPos % width);
                itemJson.put("y", heapPos / width);
                itemJson.put("type", item.getEntityKind());
                itemJson.put("quantity", item.quantity());
                itemsJson.put(itemJson);
            }
            root.put("items", itemsJson);

            // stairs: entrance field + exit scan (exitMap has no public reader)
            JSONArray exitsJson = new JSONArray();
            for (int cell = 0; cell < level.getLength(); cell++) {
                if (level.isExit(cell)) {
                    JSONObject exitJson = new JSONObject();
                    exitJson.put("x", cell % width);
                    exitJson.put("y", cell / width);
                    exitsJson.put(exitJson);
                }
            }
            root.put("exits", exitsJson);

            int entrance = level.entrance;
            if (entrance >= 0) {
                JSONObject entranceJson = new JSONObject();
                entranceJson.put("x", entrance % width);
                entranceJson.put("y", entrance / width);
                root.put("entrance", entranceJson);
            }

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", root.toString());
        } catch (Exception e) {
            GLog.w("Error in handleDebugObserve: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    // caveman: tap on a cell - the exact path a human screen tap takes
    // (Hero.handle -> CharUtils.actionForCell). empty passable cell ->
    // pathfinding walk; mob -> attack; heap -> pickup/open; stairs -> descend;
    // locked door -> unlock; object -> interact. agent does not re-derive
    // any of that. poll hero_status until action==idle to know when done.
    public static NanoHTTPD.Response handleDebugMoveTo(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            int x = -1, y = -1;
            int cell = -1;
            int charId = -1;

            if (query != null && !query.isEmpty()) {
                for (String param : query.split("&")) {
                    if (param.startsWith("x=")) {
                        x = Integer.parseInt(URLDecoder.decode(param.substring(2), "UTF-8"));
                    } else if (param.startsWith("y=")) {
                        y = Integer.parseInt(URLDecoder.decode(param.substring(2), "UTF-8"));
                    } else if (param.startsWith("cell=")) {
                        cell = Integer.parseInt(URLDecoder.decode(param.substring(5), "UTF-8"));
                    } else if (param.startsWith("char=")) {
                        charId = Integer.parseInt(URLDecoder.decode(param.substring(5), "UTF-8"));
                    }
                }
            }

            if (Dungeon.hero() == null || Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("Game not initialized - start a game first").toString());
            }

            final Char actor;
            if (charId < 0) {
                actor = Dungeon.hero();
            } else {
                Mob puppet = findMobById(charId);
                if (puppet == null) {
                    return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.NOT_FOUND, "application/json",
                        createErrorResponse("No mob with id " + charId).toString());
                }
                if (!isRemote(puppet)) {
                    return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                        createErrorResponse("Char " + charId + " is not remote-controlled (use /debug/remote/possess)").toString());
                }
                actor = puppet;
            }

            final boolean heroPath = (actor == Dungeon.hero());
            if (heroPath ? !actor.isReady() : actor.getCurAction() != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.CONFLICT, "application/json",
                    createErrorResponse("Char is busy, poll char_status/hero_status until action==idle").toString());
            }

            if (x >= 0 && y >= 0) {
                cell = x + y * Dungeon.level.getWidth();
            }

            if (cell < 0 || !Dungeon.level.cellValid(cell)) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("Missing or invalid coordinates. Provide x&y or cell").toString());
            }

            final int targetCell = cell;

            CountDownLatch latch = new CountDownLatch(1);
            final String[] error = new String[1];
            final String[] preview = new String[1];

            GameLoop.pushUiTask(() -> {
                try {
                    // preview the resolution for the response, then tap for real.
                    // hero.handle does the same resolution internally.
                    Dungeon.level.updateFieldOfView(actor);
                    var action = CharUtils.actionForCell(actor, targetCell, Dungeon.level);
                    preview[0] = action.toString();

                    if (!action.valid()) {
                        error[0] = "No action possible at cell " + targetCell;
                        return;
                    }

                    if (!heroPath) {
                        // caveman: puppet whitelist - Descend/Ascend would transition
                        // the HERO's interlevel state, PickUp/OpenChest are
                        // hero-belongings paths. Move/Attack/Interact family only.
                        Class<?> actionClass = action.getClass();
                        boolean supported =
                            actionClass == Move.class
                            || actionClass == Attack.class
                            || actionClass == Interact.class
                            || actionClass == InteractObject.class
                            || actionClass == Unlock.class;
                        if (!supported) {
                            error[0] = "Action not supported for remote char: " + action.getClass().getSimpleName();
                            return;
                        }
                    }

                    if (heroPath) {
                        Dungeon.hero().handle(targetCell);
                    } else {
                        actor.nextAction(action);
                    }

                    // caveman: command-pump - let the world run while the char acts.
                    // turn-based clock parks at the hero, so the hero waits one
                    // tick per loop (same primitive as /debug/wait_ticks). bounded.
                    int guard = 0;
                    while (guard++ < 20 && actor.isAlive() && actor.getCurAction() != null) {
                        Hero hero = Dungeon.hero();
                        if (hero != null && hero.isAlive() && hero.getCurAction() == null && !Dungeon.realtime()) {
                            hero.spendAndNext(Actor.TICK);
                        }
                        Actor.processTurnBased(0f);
                    }
                } catch (Exception e) {
                    error[0] = "Error in move_to: " + e.getMessage();
                    GLog.n(error[0]);
                } finally {
                    latch.countDown();
                }
            });

            if (!latch.await(15, TimeUnit.SECONDS)) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    createErrorResponse("Timeout waiting for move_to").toString());
            }

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse(error[0]).toString());
            }

            int respX = targetCell % Dungeon.level.getWidth();
            int respY = targetCell / Dungeon.level.getWidth();

            Map<String, Object> response = new HashMap<>();
            response.put("success", true);
            response.put("cell", targetCell);
            response.put("x", respX);
            response.put("y", respY);
            response.put("resolved", preview[0]);
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                new JSONObject(response).toString());
        } catch (Exception e) {
            GLog.w("Error in handleDebugMoveTo: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    // caveman: whole level as grid. terrain ints per row (same codes
    // get_tile_info reports), masks as 0/1 strings, stairs marked.
    // mask=1 -> unexplored AND not visible cells come back as terrain -1.
    public static NanoHTTPD.Response handleDebugGetMap(NanoHTTPD.IHTTPSession session) {
        try {
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("Level not initialized - start a game first").toString());
            }

            boolean masked = false;
            String query = session.getQueryParameterString();
            if (query != null && query.contains("mask=1")) {
                masked = true;
            }

            Level level = Dungeon.level;
            int width = level.getWidth();
            int height = level.getHeight();

            JSONArray terrainRows = new JSONArray();
            JSONArray passableRows = new JSONArray();
            JSONArray visibleRows = new JSONArray();
            JSONArray mappedRows = new JSONArray();

            for (int row = 0; row < height; row++) {
                JSONArray terrainRow = new JSONArray();
                StringBuilder passableRow = new StringBuilder(width);
                StringBuilder visibleRow = new StringBuilder(width);
                StringBuilder mappedRow = new StringBuilder(width);

                for (int col = 0; col < width; col++) {
                    int cell = row * width + col;
                    boolean known = !masked || Dungeon.visible[cell] || level.mapped[cell];
                    terrainRow.put(known ? level.map[cell] : -1);
                    passableRow.append(level.passable[cell] ? '1' : '0');
                    visibleRow.append(Dungeon.visible[cell] ? '1' : '0');
                    mappedRow.append(level.mapped[cell] ? '1' : '0');
                }

                terrainRows.put(terrainRow);
                passableRows.put(passableRow.toString());
                visibleRows.put(visibleRow.toString());
                mappedRows.put(mappedRow.toString());
            }

            JSONObject root = new JSONObject();
            root.put("levelId", DungeonGenerator.getCurrentLevelId());
            root.put("depth", Dungeon.depth);
            root.put("width", width);
            root.put("height", height);
            root.put("terrain", terrainRows);
            root.put("passable", passableRows);
            root.put("visible", visibleRows);
            root.put("mapped", mappedRows);

            // stair cells for pathing targets
            JSONArray exitsJson = new JSONArray();
            for (int cell = 0; cell < level.getLength(); cell++) {
                if (level.isExit(cell)) {
                    JSONObject exitJson = new JSONObject();
                    exitJson.put("x", cell % width);
                    exitJson.put("y", cell / width);
                    exitsJson.put(exitJson);
                }
            }
            root.put("exits", exitsJson);

            int entrance = level.entrance;
            if (entrance >= 0) {
                JSONObject entranceJson = new JSONObject();
                entranceJson.put("x", entrance % width);
                entranceJson.put("y", entrance / width);
                root.put("entrance", entranceJson);
            }

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", root.toString());
        } catch (Exception e) {
            GLog.w("Error in handleDebugGetMap: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    // ---- remote-controlled chars (see docs/superpowers/specs/2026-08-30-remote-controlled-chars-design.md) ----

    private static boolean isRemote(Mob mob) {
        return mob.isRemoteControlled();
    }

    // test endpoint: /debug/order_pet?id=<pet>&cell=<cell> - drives the real order
    // flow for a hero-owned pet (Interact enters order mode, handleCell issues it),
    // returns the resulting AI state, enemy validity and move target
    public static NanoHTTPD.Response handleDebugMakePet(NanoHTTPD.IHTTPSession session) {
        int id = -1;
        String query = session.getQueryParameterString();
        if (query != null) {
            for (String param : query.split("&")) {
                if (param.startsWith("id=")) {
                    id = Integer.parseInt(param.substring(3));
                }
            }
        }

        Mob pet = findMobById(id);
        if (pet == null || Dungeon.level == null || Dungeon.hero() == null) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                createErrorResponse("need id, game running").toString());
        }

        final Mob finalPet = pet;
        GameLoop.pushUiTaskAndWait(() -> Mob.makePet(finalPet, Dungeon.hero().getId()));

        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
            String.format("{\"success\":true,\"pet\":\"%s\",\"id\":%d}", finalPet.getEntityKind(), id));
    }

    public static NanoHTTPD.Response handleDebugForceAttack(NanoHTTPD.IHTTPSession session) {
        int attackerId = -2, targetId = -2;
        String query = session.getQueryParameterString();
        if (query != null) {
            for (String param : query.split("&")) {
                if (param.startsWith("attacker=")) {
                    attackerId = Integer.parseInt(param.substring(9));
                } else if (param.startsWith("target=")) {
                    targetId = Integer.parseInt(param.substring(7));
                }
            }
        }

        if (Dungeon.level == null) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                createErrorResponse("game running required").toString());
        }

        final Char attacker = findCharByIdOrHero(attackerId);
        final Char target = findCharByIdOrHero(targetId);
        if (attacker == null || target == null || !attacker.isAlive() || !target.isAlive()) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                createErrorResponse("need attacker & target (target -1 = hero)").toString());
        }

        GameLoop.pushUiTaskAndWait(() -> attacker.attack(target));

        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
            String.format("{\"success\":true,\"attacker\":\"%s\",\"target\":\"%s\"}",
                attacker.getEntityKind(), target.getEntityKind()));
    }

    // probe for mob leveling (Larva imago burst etc): dumps enough exp for
    // one or more level-ups through the real Char.earnExp flow
    public static NanoHTTPD.Response handleDebugLevelUp(NanoHTTPD.IHTTPSession session) {
        int id = -2;
        String query = session.getQueryParameterString();
        if (query != null) {
            for (String param : query.split("&")) {
                if (param.startsWith("id=")) {
                    id = Integer.parseInt(param.substring(3));
                }
            }
        }

        final Char chr = findCharByIdOrHero(id);
        if (chr == null || !chr.isAlive()) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                createErrorResponse("need id (-1 = hero)").toString());
        }

        GameLoop.pushUiTaskAndWait(() -> chr.earnExp(1000));

        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
            String.format("{\"success\":true,\"target\":\"%s\",\"lvl\":%d}",
                chr.getEntityKind(), chr.lvl()));
    }

    public static NanoHTTPD.Response handleDebugAffectBuff(NanoHTTPD.IHTTPSession session) {        int id = -2;
        float dur = 10f;
        String kind = null;
        String query = session.getQueryParameterString();
        if (query != null) {
            for (String param : query.split("&")) {
                if (param.startsWith("id=")) {
                    id = Integer.parseInt(param.substring(3));
                } else if (param.startsWith("buff=")) {
                    kind = param.substring(5);
                } else if (param.startsWith("dur=")) {
                    dur = Float.parseFloat(param.substring(4));
                }
            }
        }

        final Char chr = findCharByIdOrHero(id);
        if (chr == null || kind == null || !chr.isAlive()) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                createErrorResponse("need id (-1 = hero) & buff kind").toString());
        }

        final String buffKind = kind;
        final float duration = dur;
        GameLoop.pushUiTaskAndWait(() -> Buff.affect(chr, buffKind, duration));

        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
            String.format(Locale.ROOT, "{\"success\":true,\"target\":\"%s\",\"buff\":\"%s\",\"dur\":%f}",
                chr.getEntityKind(), buffKind, duration));
    }

    public static NanoHTTPD.Response handleDebugOrderPet(NanoHTTPD.IHTTPSession session) {
        try {
            int id = -1, cell = -1;
            String query = session.getQueryParameterString();
            if (query != null) {
                for (String param : query.split("&")) {
                    if (param.startsWith("id=")) {
                        id = Integer.parseInt(param.substring(3));
                    } else if (param.startsWith("cell=")) {
                        cell = Integer.parseInt(param.substring(5));
                    }
                }
            }

            Mob pet = findMobById(id);
            if (pet == null || cell < 0 || Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("need id & cell, game running").toString());
            }

            final Mob finalPet = pet;
            final int finalCell = cell;
            GameLoop.pushUiTaskAndWait(() -> {
                // the real production flow: tap on owned pet enters order mode, tap on target cell issues it
                new Interact(finalPet).act(Dungeon.hero());
                GameScene.handleCell(finalCell);
            });

            String state = finalPet.getState() != null ? finalPet.getState().getTag() : "none";
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"state\":\"%s\",\"enemySet\":%b,\"target\":%d}",
                    state, finalPet.getEnemy().valid(), finalPet.getTarget()));
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse(e.getMessage()).toString());
        }
    }

    // test endpoint: /debug/interact?id=<mobId> - drives the real tap-a-mob
    // Interact action (hero must be adjacent, else the action only starts
    // walking) - the way to drive NPC quest dialogs over HTTP
    public static NanoHTTPD.Response handleDebugInteract(NanoHTTPD.IHTTPSession session) {
        try {
            int id = -1;
            String query = session.getQueryParameterString();
            if (query != null) {
                for (String param : query.split("&")) {
                    if (param.startsWith("id=")) {
                        id = Integer.parseInt(param.substring(3));
                    }
                }
            }

            Mob target = findMobById(id);
            if (target == null || Dungeon.hero() == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("need id, game running").toString());
            }

            final Mob finalTarget = target;
            GameLoop.pushUiTaskAndWait(() -> {
                // the real production flow: tap on a mob = Interact CharAction
                new Interact(finalTarget).act(Dungeon.hero());
            });

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"interacted\":\"%s\",\"id\":%d}", finalTarget.getEntityKind(), id));
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse(e.getMessage()).toString());
        }
    }

    // permanent debug endpoint: /debug/lua_eval?code=<urlencoded lua chunk> -
    // runs a lua chunk in the engine globals on the game thread, returns the
    // chunk's first result as a string. Drives window handlers and hooks that
    // have no HTTP surface.
    public static NanoHTTPD.Response handleDebugLuaEval(NanoHTTPD.IHTTPSession session) {
        try {
            String code = null;
            var codeParam = session.getParameters().get("code");
            if (codeParam != null && !codeParam.isEmpty()) {
                code = codeParam.get(0);
            }
            if (code == null || code.isEmpty()) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("need code=<lua>").toString());
            }

            final String lua = code;
            final String[] result = {null};
            final String[] error = {null};

            final boolean ran = GameLoop.pushUiTaskAndWait(() -> {
                try {
                    // scripted actions draw from the seeded game stream (see run_lua)
                    Random.enterDeterministicScope();
                    try {
                        result[0] = com.nyrds.lua.LuaEngine.eval(lua).tojstring();
                    } finally {
                        Random.exitDeterministicScope();
                    }
                } catch (Throwable t) {
                    // Throwable on purpose: luaj OrphanedThread/StackOverflowError are
                    // Errors, and an Exception-only catch left them as silent nil results
                    error[0] = t.getClass().getSimpleName() + ": " + t.getMessage();
                }
            });

            if (!ran) {
                // task never drained: render thread dead or a frame wedged (it holds
                // stepLock while draining uiTasks) - report that instead of a
                // misleading success:nil
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.SERVICE_UNAVAILABLE,
                    "application/json",
                    "{\"success\":false,\"error\":\"ui task not executed within 5s - game loop not draining uiTasks (dead render thread or wedged frame?)\"}");
            }

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    createErrorResponse(error[0]).toString());
            }

            // caveman: JSONObject, not hand-rolled - lua errors carry raw
            // newlines (tracebacks) that break naive string escaping
            Map<String, Object> ok = new HashMap<>();
            ok.put("success", true);
            ok.put("result", result[0] == null ? "nil" : result[0]);
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                new JSONObject(ok).toString());
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse(e.getMessage()).toString());
        }
    }

    // test endpoint: /debug/test_damage?id=<mob>&dmg=<n>&src=buff|srcid=<mobId> -
    // damages a mob with a non-Char source (Burning buff, like a DoT tick) or with
    // another mob as the source, returns the resulting AI state - used to check
    // whether AI states (pet orders) survive damage
    public static NanoHTTPD.Response handleDebugTestDamage(NanoHTTPD.IHTTPSession session) {
        try {
            int id = -1, dmg = 1, srcId = -1;
            boolean buffSrc = false;
            String query = session.getQueryParameterString();
            if (query != null) {
                for (String param : query.split("&")) {
                    if (param.startsWith("id=")) {
                        id = Integer.parseInt(param.substring(3));
                    } else if (param.startsWith("dmg=")) {
                        dmg = Integer.parseInt(param.substring(4));
                    } else if (param.startsWith("srcid=")) {
                        srcId = Integer.parseInt(param.substring(6));
                    } else if (param.startsWith("src=buff")) {
                        buffSrc = true;
                    }
                }
            }

            Mob victim = findMobById(id);
            if (victim == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("need id").toString());
            }

            final Mob finalVictim = victim;
            final int finalDmg = dmg;
            final int finalSrcId = srcId;
            final boolean finalBuffSrc = buffSrc;
            GameLoop.pushUiTaskAndWait(() -> {
                if (finalBuffSrc) {
                    finalVictim.damage(finalDmg, new Buff("Burning"));
                } else {
                    Mob attacker = findMobById(finalSrcId);
                    if (attacker != null) {
                        finalVictim.damage(finalDmg, attacker);
                    }
                }
            });

            String state = finalVictim.getState() != null ? finalVictim.getState().getTag() : "none";
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format("{\"success\":true,\"state\":\"%s\",\"enemySet\":%b,\"target\":%d}",
                    state, finalVictim.getEnemy().valid(), finalVictim.getTarget()));
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse(e.getMessage()).toString());
        }
    }

    // sprite editor support: live spritesDesc listing + texture cache reload

    public static NanoHTTPD.Response handleApiSpritesList(NanoHTTPD.IHTTPSession session) {
        try {
            List<String> resources = ModdingMode.listResources("spritesDesc",
                    (dir, name) -> name.endsWith(".json"));

            List<String> sprites = new ArrayList<>();
            for (String resource : resources) {
                if (resource.contains("/")) {
                    continue; // flat listing, same as the fs browser
                }
                sprites.add(resource.substring(0, resource.length() - ".json".length()));
            }
            java.util.Collections.sort(sprites);

            JSONObject response = new JSONObject();
            response.put("sprites", new JSONArray(sprites));
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                    response.toString());
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"" + e.getMessage() + "\"}");
        }
    }

    public static NanoHTTPD.Response handleDebugReloadTextures(NanoHTTPD.IHTTPSession session) {
        final String[] error = new String[1];
        GameLoop.pushUiTaskAndWait(() -> {
            try {
                // cleared cache re-binds sheets from (possibly edited) mod files
                // on the next draw - live sprite iteration without a restart
                com.watabou.gltextures.TextureCache.clear();
            } catch (Throwable t) {
                error[0] = t.toString();
            }
        });

        if (error[0] != null) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"" + error[0] + "\"}");
        }
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                "{\"success\":true}");
    }

    // /debug/texture_health - GL-thread scan of every live texture id: any name the
    // driver no longer knows (glIsTexture false) renders black and was deleted
    // behind our back (eviction/context-loss race). Run this on a device repro
    // while the blanking is visible - samples name the owner class of each dead id.
    public static NanoHTTPD.Response handleDebugTextureHealth(NanoHTTPD.IHTTPSession session) {
        final String[] result = new String[1];
        final String[] error = new String[1];
        GameLoop.pushUiTaskAndWait(() -> {
            try {
                result[0] = Texture.textureHealth() + " | " + Texture.glStats() + " | " + DrawStats.frameStats();
            } catch (Throwable t) {
                error[0] = t.toString();
            }
        });

        if (error[0] != null) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"" + error[0] + "\"}");
        }
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                "{\"result\":\"" + result[0].replace("\n", "\\n").replace("\"", "\\\"") + "\"}");
    }

    // /debug/texture_evict_repro - deterministic repro of the texture-eviction
    // blanking class (bd 3tf option C): an UNCACHED SmartTexture is bound (gen at
    // epoch E), then three TextureCache.clear()+bind() cycles simulate scene
    // switches with the texture still drawn. The old evictIdleIds deleted the GL id
    // behind the alive owner at the 3rd clear (glIsTexture false; rebind cannot
    // regenerate - permanent blank). Alive owners must never be touched.
    // /debug/texture_evict_repro?forceDead=1 - with forceDead, phase 2 deletes the
    // texture's GL name behind the owner's back (simulating EGL context loss) and
    // binds again: the texture is NOT healable (no heal source), so the first such
    // dead bind fires the Crashlytics bad-bind event (latched process-wide).
    // /debug/texture_evict_repro?healDead=1 - same deletion but on a HEALABLE
    // texture (heal source re-creates the bitmap): bind() self-heals - regenerates
    // a new GL name and re-decodes the pixels - instead of rendering black
    // (bd 3tf option D). Response carries badBindReported / healReported.
    public static NanoHTTPD.Response handleDebugTextureEvictRepro(NanoHTTPD.IHTTPSession session) {
        final String[] result = new String[1];
        final String[] error = new String[1];
        final String query = session.getQueryParameterString();
        final boolean forceDead = query != null && query.contains("forceDead=1");
        final boolean healDead = query != null && query.contains("healDead=1");
        GameLoop.pushUiTaskAndWait(() -> {
            try {
                BitmapData bmp = BitmapData.createBitmap(8, 8);
                bmp.eraseColor(0xFF00FF00);
                SmartTexture tx = new SmartTexture(bmp);
                tx.bind();
                int glId = tx.debugGlId();
                String statsBefore = Texture.glStats();

                for (int i = 0; i < 3; i++) {
                    TextureCache.clear();
                    tx.bind(); // the sprite keeps drawing across scene switches
                }

                org.json.JSONObject json = new org.json.JSONObject();
                json.put("glId", glId);
                json.put("glIsTexture", Texture.debugGlIsTexture(glId));
                json.put("hasLiveGlId", tx.debugHasLiveGlId());
                json.put("statsBefore", statsBefore);
                json.put("statsAfter", Texture.glStats());
                json.put("health", Texture.textureHealth());

                if (forceDead) {
                    boolean aliveBefore = Texture.debugGlIsTexture(glId);
                    Texture.debugGlDeleteName(glId);
                    tx.bind(); // bad bind about to happen -> first one reports
                    json.put("forceDead_aliveBefore", aliveBefore);
                    json.put("forceDead_aliveAfter", Texture.debugGlIsTexture(glId));
                    json.put("badBindReported", Texture.badBindReported());
                }

                if (healDead) {
                    SmartTexture healTx = new SmartTexture(BitmapData.createBitmap(8, 8));
                    healTx.setHealSource(() -> {
                        BitmapData healed = BitmapData.createBitmap(8, 8);
                        healed.eraseColor(0xFF00FF00);
                        return healed;
                    });
                    healTx.bind();
                    int healId = healTx.debugGlId();
                    boolean aliveBefore = Texture.debugGlIsTexture(healId);
                    Texture.debugGlDeleteName(healId);
                    healTx.bind(); // dead name + heal source -> self-heals
                    json.put("heal_idBefore", healId);
                    json.put("heal_idAfter", healTx.debugGlId());
                    json.put("heal_aliveBefore", aliveBefore);
                    json.put("heal_aliveAfter", Texture.debugGlIsTexture(healTx.debugGlId()));
                    json.put("healReported", Texture.healReported());
                }
                result[0] = json.toString();
            } catch (Throwable t) {
                error[0] = t.toString();
            }
        });

        if (error[0] != null) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"" + error[0] + "\"}");
        }
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", result[0]);
    }

    // test endpoint: /debug/test_equip?id=<mob>&item=<ItemFactory name>&level=<n> -
    // force-equips an item on any char, bypassing the STR gate (same freedom the
    // pet equip window has). Negative armor level raises requiredSTR - makes the
    // wearer overloaded, useful to test encumbrance speed/evasion penalties.
    public static NanoHTTPD.Response handleDebugTestEquip(NanoHTTPD.IHTTPSession session) {
        try {
            String idParam = null, itemType = null;
            int level = 0;
            String query = session.getQueryParameterString();
            if (query != null) {
                for (String param : query.split("&")) {
                    if (param.startsWith("id=")) {
                        idParam = URLDecoder.decode(param.substring(3), "UTF-8");
                    } else if (param.startsWith("item=")) {
                        itemType = URLDecoder.decode(param.substring(5), "UTF-8");
                    } else if (param.startsWith("level=")) {
                        level = Integer.parseInt(param.substring(6));
                    }
                }
            }

            Char chr;
            if ("hero".equals(idParam)) {
                chr = Dungeon.hero();
            } else if (idParam != null) {
                chr = findMobById(Integer.parseInt(idParam));
            } else {
                chr = null;
            }

            if (chr == null || itemType == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("need id (\"hero\" or mob id) & item").toString());
            }

            final Char finalChr = chr;
            final String finalItemType = itemType;
            final int finalLevel = level;
            final String[] error = new String[1];
            final String[] equippedSlot = new String[1];
            GameLoop.pushUiTaskAndWait(() -> {
                try {
                    Item item = ItemFactory.itemByName(finalItemType);
                    item.level(finalLevel);
                    if (!(item instanceof EquipableItem)) {
                        error[0] = "not equipable: " + finalItemType;
                        return;
                    }
                    if (!finalChr.getBelongings().collect(item)) {
                        error[0] = "backpack full";
                        return;
                    }
                    Belongings.Slot slot = ((EquipableItem) item).slot(finalChr.getBelongings());
                    if (slot == Belongings.Slot.NONE) {
                        error[0] = "no slot for " + finalItemType;
                        return;
                    }
                    finalChr.getBelongings().equip((EquipableItem) item, slot);
                    equippedSlot[0] = slot.name();
                } catch (Exception e) {
                    error[0] = e.getMessage();
                }
            });

            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    createErrorResponse(error[0]).toString());
            }

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                String.format(Locale.ROOT, "{\"success\":true,\"item\":\"%s\",\"level\":%d,\"slot\":\"%s\",\"effectiveSTR\":%d,\"speed\":%f}",
                    itemType, finalLevel, equippedSlot[0], chr.effectiveSTR(), chr.speed()));
        } catch (Exception e) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse(e.getMessage()).toString());
        }
    }

    // caveman: drive the real Mob.zap chain (onZap hook, zapHit, zapProc) without AI scheduling
    public static NanoHTTPD.Response handleDebugForceZap(NanoHTTPD.IHTTPSession session) {
        String query = session.getQueryParameterString();
        int attackerId = -2, targetId = -2;
        if (query != null) {
            for (String param : query.split("&")) {
                if (param.startsWith("attacker=")) {
                    attackerId = Integer.parseInt(param.substring(9));
                } else if (param.startsWith("target=")) {
                    targetId = Integer.parseInt(param.substring(7));
                }
            }
        }
        if (Dungeon.level == null) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                createErrorResponse("game running required").toString());
        }
        final Mob attacker = findMobById(attackerId);
        final Char target = findCharByIdOrHero(targetId);
        if (attacker == null || target == null || !attacker.isAlive() || !target.isAlive()) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                createErrorResponse("need live attacker & target (target -1 = hero)").toString());
        }
        GameLoop.pushUiTaskAndWait(() -> attacker.zap(target));
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
            String.format("{\"success\":true,\"attacker\":\"%s\",\"target\":\"%s\"}",
                attacker.getEntityKind(), target.getEntityKind()));
    }

    // caveman: AI-state probe - why is this mob not attacking?
    public static NanoHTTPD.Response handleDebugMobBrain(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            int id = -1;
            if (query != null) {
                for (String param : query.split("&")) {
                    if (param.startsWith("id=")) {
                        id = Integer.parseInt(param.substring(3));
                    }
                }
            }
            final Mob mob = findMobById(id);
            if (mob == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("need id of a live mob").toString());
            }

            final Char enemy = mob.getEnemy();
            JSONObject json = new JSONObject();
            json.put("id", mob.getId());
            json.put("kind", mob.getEntityKind());
            json.put("pos", mob.getPos());
            json.put("state", mob.getState() != null ? mob.getState().getTag() : "none");
            json.put("enemyValid", enemy != null && enemy.valid());
            json.put("enemyId", enemy != null && enemy.valid() ? enemy.getId() : -1);
            json.put("enemyKind", enemy != null && enemy.valid() ? enemy.getEntityKind() : "none");
            json.put("enemyPos", enemy != null && enemy.valid() ? enemy.getPos() : -1);
            json.put("enemyAlive", enemy != null && enemy.valid() && enemy.isAlive());
            json.put("enemyInFov", mob.isEnemyInFov());
            json.put("enemySeen", mob.enemySeen);
            json.put("canAttackEnemy", enemy != null && enemy.valid() && mob.canAttack(enemy));
            if (enemy != null && enemy.valid()) {
                JSONArray blocks = new JSONArray();
                int traceEnd = com.watabou.pixeldungeon.mechanics.Ballistica.cast(mob.getPos(), enemy.getPos(), false, true);
                for (int i = 1; i < com.watabou.pixeldungeon.mechanics.Ballistica.distance; i++) {
                    int cell = com.watabou.pixeldungeon.mechanics.Ballistica.trace[i];
                    JSONObject step = new JSONObject();
                    step.put("cell", cell);
                    step.put("passable", mob.level().passable[cell]);
                    step.put("losBlock", mob.level().losBlocking[cell]);
                    com.watabou.pixeldungeon.actors.Actor onCell = com.watabou.pixeldungeon.actors.Actor.findChar(cell);
                    step.put("char", onCell != null ? onCell.getEntityKind() : null);
                    blocks.put(step);
                }
                json.put("traceEnd", traceEnd);
                json.put("trace", blocks);
            }
            json.put("distance", enemy != null && enemy.valid() ? mob.level().distance(mob.getPos(), enemy.getPos()) : -1);
            json.put("paralysed", mob.paralysed);
            json.put("pacified", mob.pacified);
            json.put("hp", mob.hp());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json.toString());
        } catch (Exception e) {
            GLog.w("Error in handleDebugMobBrain: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    private static Mob findMobById(int id) {
        if (Dungeon.level == null) {
            return null;
        }
        for (Mob mob : Dungeon.level.mobs) {
            if (mob.getId() == id) {
                return mob;
            }
        }
        return null;
    }

    private static Char findCharByIdOrHero(int id) {
        if (id == -1 && Dungeon.hero() != null && Dungeon.hero().valid()) {
            return Dungeon.hero();
        }
        return findMobById(id);
    }

    private static void applyStance(Mob mob, String stance) {
        if ("friend".equalsIgnoreCase(stance) && Dungeon.hero() != null) {
            mob.makePet(Dungeon.hero());
        }
        // "foe" = untouched dungeon mob - nothing to do
    }

    // GET /debug/remote/spawn?type=Rat&x=&y=&stance=&revertAfter=
    public static NanoHTTPD.Response handleRemoteSpawn(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            String type = null;
            String stance = "foe";
            int x = -1, y = -1;
            int revertAfter = 10;

            if (query != null && !query.isEmpty()) {
                for (String param : query.split("&")) {
                    if (param.startsWith("type=")) {
                        type = URLDecoder.decode(param.substring(5), "UTF-8");
                    } else if (param.startsWith("stance=")) {
                        stance = URLDecoder.decode(param.substring(7), "UTF-8");
                    } else if (param.startsWith("revertAfter=")) {
                        try {
                            revertAfter = Integer.parseInt(URLDecoder.decode(param.substring(12), "UTF-8"));
                        } catch (NumberFormatException ignored) {
                        }
                    } else if (param.startsWith("x=")) {
                        try {
                            x = Integer.parseInt(URLDecoder.decode(param.substring(2), "UTF-8"));
                        } catch (NumberFormatException ignored) {
                        }
                    } else if (param.startsWith("y=")) {
                        try {
                            y = Integer.parseInt(URLDecoder.decode(param.substring(2), "UTF-8"));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
            }

            if (type == null || type.isEmpty()) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("Missing type parameter").toString());
            }
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("Game state not initialized - start a game first").toString());
            }
            if ("friend".equalsIgnoreCase(stance) && Dungeon.hero() == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("stance=friend needs a hero").toString());
            }

            final String finalType = type;
            final String finalStance = stance;
            final int finalX = x, finalY = y;
            final int finalRevertAfter = revertAfter;
            final int[] mobId = new int[1];
            final String[] error = new String[1];

            CountDownLatch latch = new CountDownLatch(1);
            GameLoop.pushUiTask(() -> {
                try {
                    Mob mob = MobFactory.mobByName(finalType);
                    if (mob == null) {
                        error[0] = "Unknown mob type: " + finalType;
                        return;
                    }
                    int cell = (finalX >= 0 && finalY >= 0)
                        ? finalX + finalY * Dungeon.level.getWidth()
                        : Dungeon.level.randomPassableCell();
                    mob.setPos(cell);
                    mob.remoteRevertStateTag = mob.getState().getTag();
                    Dungeon.level.spawnMob(mob);
                    applyStance(mob, finalStance);
                    mob.remoteRevertAfter = finalRevertAfter;
                    mob.remoteIdleTurns = 0;
                    mob.setState(MobAi.getStateByTag("RemoteControlled"));
                    mobId[0] = mob.getId();
                } catch (Exception e) {
                    error[0] = "spawn failed: " + e.getMessage();
                    GLog.n(error[0]);
                } finally {
                    latch.countDown();
                }
            });

            if (!latch.await(5, TimeUnit.SECONDS)) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    createErrorResponse("Timeout waiting for remote spawn").toString());
            }
            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    createErrorResponse(error[0]).toString());
            }

            Map<String, Object> response = new HashMap<>();
            response.put("success", true);
            response.put("id", mobId[0]);
            response.put("stance", finalStance);
            response.put("revertAfter", finalRevertAfter);
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                new JSONObject(response).toString());
        } catch (Exception e) {
            GLog.w("Error in handleRemoteSpawn: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    // GET /debug/remote/possess?id=&stance=&revertAfter=
    public static NanoHTTPD.Response handleRemotePossess(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            int id = -1;
            String stance = null;
            int revertAfter = -1;

            if (query != null && !query.isEmpty()) {
                for (String param : query.split("&")) {
                    if (param.startsWith("id=")) {
                        try {
                            id = Integer.parseInt(URLDecoder.decode(param.substring(3), "UTF-8"));
                        } catch (NumberFormatException ignored) {
                        }
                    } else if (param.startsWith("stance=")) {
                        stance = URLDecoder.decode(param.substring(7), "UTF-8");
                    } else if (param.startsWith("revertAfter=")) {
                        try {
                            revertAfter = Integer.parseInt(URLDecoder.decode(param.substring(12), "UTF-8"));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
            }

            final int finalId = id;
            final String finalStance = stance;
            final int finalRevertAfter = revertAfter;
            final String[] error = new String[1];

            CountDownLatch latch = new CountDownLatch(1);
            GameLoop.pushUiTask(() -> {
                try {
                    Mob mob = findMobById(finalId);
                    if (mob == null) {
                        error[0] = "No mob with id " + finalId;
                        return;
                    }
                    if (isRemote(mob)) {
                        return; // already remote - nothing to do
                    }
                    mob.remoteRevertStateTag = mob.getState().getTag();
                    if (finalStance != null) {
                        applyStance(mob, finalStance);
                    }
                    if (finalRevertAfter >= 0) {
                        mob.remoteRevertAfter = finalRevertAfter;
                    } else if (mob.remoteRevertAfter <= 0) {
                        mob.remoteRevertAfter = 10;
                    }
                    mob.remoteIdleTurns = 0;
                    mob.setState(MobAi.getStateByTag("RemoteControlled"));
                } catch (Exception e) {
                    error[0] = "possess failed: " + e.getMessage();
                    GLog.n(error[0]);
                } finally {
                    latch.countDown();
                }
            });

            if (!latch.await(5, TimeUnit.SECONDS)) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    createErrorResponse("Timeout waiting for possess").toString());
            }
            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.NOT_FOUND, "application/json",
                    createErrorResponse(error[0]).toString());
            }

            Map<String, Object> response = new HashMap<>();
            response.put("success", true);
            response.put("id", finalId);
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                new JSONObject(response).toString());
        } catch (Exception e) {
            GLog.w("Error in handleRemotePossess: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    // GET /debug/remote/release?id=
    public static NanoHTTPD.Response handleRemoteRelease(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            int id = -1;
            if (query != null && !query.isEmpty()) {
                for (String param : query.split("&")) {
                    if (param.startsWith("id=")) {
                        try {
                            id = Integer.parseInt(URLDecoder.decode(param.substring(3), "UTF-8"));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
            }

            final int finalId = id;
            final String[] error = new String[1];

            CountDownLatch latch = new CountDownLatch(1);
            GameLoop.pushUiTask(() -> {
                try {
                    Mob mob = findMobById(finalId);
                    if (mob == null) {
                        error[0] = "No mob with id " + finalId;
                        return;
                    }
                    mob.revertRemoteControl();
                } catch (Exception e) {
                    error[0] = "release failed: " + e.getMessage();
                    GLog.n(error[0]);
                } finally {
                    latch.countDown();
                }
            });

            if (!latch.await(5, TimeUnit.SECONDS)) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    createErrorResponse("Timeout waiting for release").toString());
            }
            if (error[0] != null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.NOT_FOUND, "application/json",
                    createErrorResponse(error[0]).toString());
            }

            Map<String, Object> response = new HashMap<>();
            response.put("success", true);
            response.put("id", finalId);
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                new JSONObject(response).toString());
        } catch (Exception e) {
            GLog.w("Error in handleRemoteRelease: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    // GET /debug/remote/list
    public static NanoHTTPD.Response handleRemoteList(NanoHTTPD.IHTTPSession session) {
        try {
            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("Game state not initialized - start a game first").toString());
            }

            JSONArray list = new JSONArray();
            int width = Dungeon.level.getWidth();
            for (Mob mob : Dungeon.level.mobs) {
                if (!isRemote(mob)) {
                    continue;
                }
                JSONObject entry = new JSONObject();
                entry.put("id", mob.getId());
                entry.put("type", mob.getEntityKind());
                entry.put("x", mob.getPos() % width);
                entry.put("y", mob.getPos() / width);
                entry.put("stance", mob.isPet() ? "friend" : "foe");
                list.put(entry);
            }

            Map<String, Object> response = new HashMap<>();
            response.put("count", list.length());
            response.put("remote", list);
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
                new JSONObject(response).toString());
        } catch (Exception e) {
            GLog.w("Error in handleRemoteList: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    // GET /debug/char_status?id= - hero_status shape for any char on the level
    public static NanoHTTPD.Response handleCharStatus(NanoHTTPD.IHTTPSession session) {
        try {
            String query = session.getQueryParameterString();
            int id = -1;
            if (query != null && !query.isEmpty()) {
                for (String param : query.split("&")) {
                    if (param.startsWith("id=")) {
                        try {
                            id = Integer.parseInt(URLDecoder.decode(param.substring(3), "UTF-8"));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
            }

            if (Dungeon.level == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                    createErrorResponse("Game state not initialized - start a game first").toString());
            }

            // id=hero (or unparseable id) inspects the hero itself
            Char chr = findCharByIdOrHero(id);
            if (chr == null) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.NOT_FOUND, "application/json",
                    createErrorResponse("No mob with id " + id).toString());
            }

            int pos = chr.getPos();
            int width = Dungeon.level.getWidth();
            var action = chr.getCurAction();
            String actionName = (action == null) ? "idle" : action.getClass().getSimpleName();

            String buffs = chr.buffs().stream()
                .map(b -> "\"" + b.getEntityKind() + "\"")
                .collect(java.util.stream.Collectors.joining(","));

            // one-shot: the driver learns the watchdog fired
            boolean reverted = chr instanceof Mob && ((Mob) chr).remoteReverted;
            if (chr instanceof Mob) {
                ((Mob) chr).remoteReverted = false;
            }

            // caveman: backpack kinds - makes "mob consumed/read item X" assertions observable
            StringBuilder inv = new StringBuilder("[");
            Belongings belongings = chr.getBelongings();
            if (belongings != null && belongings.backpack != null) {
                for (Item it : belongings.backpack.items) {
                    if (inv.length() > 1) {
                        inv.append(",");
                    }
                    inv.append(String.format("\"%s\"", it.getEntityKind()));
                }
            }
            inv.append("]");

            String jsonString = String.format(Locale.ROOT, 
                "{\"alive\":%b,\"hp\":%d,\"ht\":%d,\"pos\":%d,\"x\":%d,\"y\":%d," +
                    "\"action\":\"%s\",\"levelId\":\"%s\",\"depth\":%d," +
                    "\"type\":\"%s\",\"fraction\":\"%s\",\"remote\":%b,\"reverted\":%b,\"revertAfter\":%d," +
                    "\"speed\":%f,\"str\":%d,\"atk\":%d,\"def\":%d,\"dmgMin\":%d,\"dmgMax\":%d," +
                    "\"state\":\"%s\",\"buffs\":[%s],\"inventory\":%s}",
                chr.isAlive(),
                chr.hp(),
                chr.ht(),
                pos, pos % width, pos / width,
                actionName,
                DungeonGenerator.getCurrentLevelId(),
                Dungeon.depth,
                chr.getEntityKind(),
                chr.fraction().name(),
                chr instanceof Mob && isRemote((Mob) chr),
                reverted,
                chr instanceof Mob ? ((Mob) chr).remoteRevertAfter : 0,
                chr.speed(),
                chr.effectiveSTR(),
                chr.getBaseAttackSkill(),
                chr.getBaseDefenseSkill(),
                chr instanceof Mob ? ((Mob) chr).getDmgMin() : 0,
                chr instanceof Mob ? ((Mob) chr).getDmgMax() : 0,
                chr.getState().getTag(),
                buffs,
                inv.toString()
            );

            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", jsonString);
        } catch (Exception e) {
            GLog.w("Error in handleCharStatus: " + e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse("Internal error: " + e.getMessage()).toString());
        }
    }

    /** Java-side script dispatch probe; lua_eval can't call java varargs. */
    // runs a script method on a mob by id (bd ltfr: drive the King spare
    // flow headless); hero=1 binds Dungeon.hero() for hero-taking methods,
    // string-returning methods (info-style probes) ride back as result
    public static NanoHTTPD.Response handleMobScript(NanoHTTPD.IHTTPSession session) {
        String query = session.getQueryParameterString();
        String id = null, method = null;
        boolean withHero = false;
        if (query != null) {
            for (String param : query.split("&")) {
                if (param.startsWith("id=")) {
                    id = param.substring(3);
                } else if (param.startsWith("method=")) {
                    method = param.substring(7);
                } else if (param.equals("hero=1")) {
                    withHero = true;
                }
            }
        }
        if (id == null || method == null) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                "{\"error\":\"Missing id or method parameter\"}");
        }

        final String fId = id, fMethod = method;
        final boolean fWithHero = withHero;
        final String[] json = new String[1];

        GameLoop.pushUiTaskAndWait(() -> {
            try {
                Char mob = CharsList.getById(Integer.parseInt(fId));
                if (mob == null || !mob.valid()) {
                    json[0] = String.format("{\"error\":\"no char with id %s\"}", fId);
                    return;
                }
                // single dispatch: runOptional executes and captures
                String result = fWithHero
                        ? mob.getScript().runOptional(fMethod, "", Dungeon.hero())
                        : mob.getScript().runOptional(fMethod, "");
                if (result != null && !result.isEmpty()) {
                    json[0] = String.format(
                        "{\"success\":true,\"id\":\"%s\",\"method\":\"%s\",\"result\":%s}",
                        fId, fMethod, JSONObject.quote(result));
                } else {
                    json[0] = String.format("{\"success\":true,\"id\":\"%s\",\"method\":\"%s\"}", fId, fMethod);
                }
            } catch (Exception e) {
                json[0] = String.format("{\"error\":\"%s\"}", e.getMessage());
            }
        });

        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json[0]);
    }

    public static NanoHTTPD.Response handleObjectScript(NanoHTTPD.IHTTPSession session) {
        String query = session.getQueryParameterString();
        String kind = null, method = null;
        boolean withHeroFlag = false;
        if (query != null) {
            for (String param : query.split("&")) {
                if (param.startsWith("kind=")) {
                    kind = param.substring(5);
                } else if (param.startsWith("method=")) {
                    method = param.substring(7);
                } else if (param.equals("hero=1")) {
                    withHeroFlag = true;
                }
            }
        }
        if (kind == null || method == null) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                "{\"error\":\"Missing kind or method parameter\"}");
        }

        final String fKind = kind, fMethod = method;
        final boolean fWithHero = withHeroFlag;
        final String[] json = new String[1];

        GameLoop.pushUiTaskAndWait(() -> {
            try {
                Level level = Dungeon.level;
                if (level == null) {
                    json[0] = "{\"error\":\"no level\"}";
                    return;
                }
                com.nyrds.pixeldungeon.levels.objects.LevelObject target = null;
                for (com.nyrds.pixeldungeon.levels.objects.LevelObject lo : level.getAllLevelObjects()) {
                    if (fKind.equals(lo.getEntityKind())) {
                        target = lo;
                        break;
                    }
                }
                if (!(target instanceof com.nyrds.pixeldungeon.levels.objects.CustomObject)) {
                    json[0] = String.format("{\"error\":\"no CustomObject of kind %s on level\"}", fKind);
                    return;
                }
                com.nyrds.pixeldungeon.levels.objects.CustomObject customTarget =
                        (com.nyrds.pixeldungeon.levels.objects.CustomObject) target;
                if (fWithHero) {
                    // hero-taking script methods (interact, stepOn, ...)
                    customTarget.runScript(fMethod, Dungeon.hero());
                } else {
                    customTarget.runScript(fMethod);
                }
                // string-returning probes (info, name, ...) ride along
                String result = customTarget.runScriptString(fMethod);
                if (result != null) {
                    json[0] = String.format(
                        "{\"success\":true,\"kind\":\"%s\",\"method\":\"%s\",\"result\":%s}",
                        fKind, fMethod, JSONObject.quote(result));
                } else {
                    json[0] = String.format("{\"success\":true,\"kind\":\"%s\",\"method\":\"%s\"}", fKind, fMethod);
                }
            } catch (Exception e) {
                json[0] = String.format("{\"error\":\"%s\"}", e.getMessage());
            }
        });

        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json[0]);
    }

    // runs a lua chunk in the engine's script environment (RPD table, luajava, require).
    // headless-testing workhorse: place blobs, move chars, poke internals - the real flows.
    public static NanoHTTPD.Response handleDebugRunLua(NanoHTTPD.IHTTPSession session) {
        Map<String, List<String>> params = session.getParameters();
        String code = params.containsKey("code") && !params.get("code").isEmpty()
                ? params.get("code").get(0) : null;
        if (code == null || code.isEmpty()) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, "application/json",
                "{\"error\":\"Missing code parameter\"}");
        }

        final String finalCode = code;
        final String[] result = new String[1];
        final String[] error = new String[1];

        // lua touches actors and level state - game thread like the other mutating endpoints
        CountDownLatch latch = new CountDownLatch(1);
        GameLoop.pushUiTask(() -> {
            try {
                // scripted actions stand in for player input - they must draw from
                // the seeded game stream or headless determinism tests diverge
                Random.enterDeterministicScope();
                try {
                    LuaValue chunk = LuaEngine.getGlobals().load(
                            new java.io.ByteArrayInputStream(finalCode.getBytes()),
                            "=debug_run_lua", "t", LuaEngine.getGlobals());
                    LuaValue ret = chunk.call();
                    result[0] = ret.tojstring();
                } finally {
                    Random.exitDeterministicScope();
                }
            } catch (Exception e) {
                // caveman: lua-side vm errors carry their message but lose the java
                // frames - append the whole cause chain so /debug/run_lua can root
                // cause java-level failures (e.g. GdxRuntimeException deep inside a
                // callback) without a rebuild
                StringBuilder msg = new StringBuilder(e.getMessage() == null ? e.toString() : e.getMessage());
                Throwable cause = e.getCause();
                while (cause != null) {
                    java.io.StringWriter sw = new java.io.StringWriter();
                    cause.printStackTrace(new java.io.PrintWriter(sw));
                    msg.append("\n--- java cause: ").append(sw);
                    cause = cause.getCause();
                }
                error[0] = msg.toString();
            } finally {
                latch.countDown();
            }
        });

        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"Timeout waiting for lua execution\"}");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                "{\"error\":\"Interrupted\"}");
        }

        if (error[0] != null) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                createErrorResponse(error[0]).toString());
        }

        Map<String, Object> ok = new HashMap<>();
        ok.put("success", true);
        ok.put("result", result[0] == null ? "nil" : result[0]);
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
            new JSONObject(ok).toString());
    }

    // End-to-end check of the createProxy replacement: build a LuaWndBagListener
    // around a lua closure from lua exactly the way mods do, fire onSelect from
    // the java side exactly like WndBag does, and report whether the closure ran.
    // Also asserts luajava.createProxy is gone - it is unavailable on every platform.
    public static NanoHTTPD.Response handleDebugListenerRoundtrip(NanoHTTPD.IHTTPSession session) {
        boolean throwInCallback = session.getParameters().containsKey("throw");
        final String[] result = new String[1];
        final String[] error = new String[1];

        // listener creation and dispatch touch the lua engine - game thread
        CountDownLatch latch = new CountDownLatch(1);
        GameLoop.pushUiTask(() -> {
            try {
                String callbackBody = throwInCallback
                    ? "error('boom-listener-test')"
                    : "_G.listenerRoundtripHits = (_G.listenerRoundtripHits or 0) + 1";
                LuaValue chunk = LuaEngine.getGlobals().load(
                        new ByteArrayInputStream((
                                "_G.listenerRoundtripHits = nil\n" +
                                "assert(luajava.createProxy == nil, 'createProxy must not exist')\n" +
                                "_G.listenerRoundtrip = luajava.newInstance('com.nyrds.pixeldungeon.windows.LuaWndBagListener'," +
                                "  function(item, sel) " + callbackBody + " end)\n" +
                                "return type(_G.listenerRoundtrip)").getBytes()),
                        "=debug_listener_roundtrip", "t", LuaEngine.getGlobals());
                String listenerType = chunk.call().tojstring();

                Object listenerObj = LuaEngine.getGlobals().get("listenerRoundtrip").checkuserdata();
                if (!(listenerObj instanceof WndBag.Listener)) {
                    error[0] = "not a WndBag.Listener: " + listenerObj.getClass().getName();
                    return;
                }
                ((WndBag.Listener) listenerObj).onSelect(null, null);

                int hits = LuaEngine.getGlobals().get("listenerRoundtripHits").optint(0);
                result[0] = String.format("listener=%s createProxy=nil javaDispatchHits=%d throw=%s dispatchSurvived=true",
                        listenerType, hits, throwInCallback);
            } catch (Exception e) {
                error[0] = e.getMessage();
            } finally {
                latch.countDown();
            }
        });

        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                    "{\"error\":\"Timeout waiting for listener roundtrip\"}");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                "{\"error\":\"Interrupted\"}");
        }

        if (error[0] != null) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "application/json",
                String.format("{\"error\":\"%s\"}", error[0].replace("\"", "'")));
        }

        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json",
            String.format("{\"success\":true,\"result\":\"%s\"}", result[0]));
    }
}
