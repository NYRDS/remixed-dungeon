package com.nyrds.platform.app;

import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3WindowAdapter;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3WindowListener;
import com.nyrds.lua.LuaSandbox;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.ml.BuildConfig;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.game.RemixedDungeon;
import com.nyrds.platform.util.PUtil;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.FileSystems;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.swing.JOptionPane;


public class RemixedDungeonApp {
    private static String[] savedArgs = new String[0];

    // Auth forwarding (VK Play GameCenter): enabled via "Advanced client settings"
    // in the developer dashboard, see tools/server/rpd_vkplay_service.py docs.
    private static String gcPersId = "";
    private static String gcToken = "";

    public static String gcPersId() {
        return gcPersId;
    }

    public static String gcToken() {
        return gcToken;
    }

    public static boolean hasGcTicket() {
        return !gcPersId.isEmpty() && !gcToken.isEmpty();
    }

    public static void main(String[] args){
        savedArgs = args;

        // Initialize BuildConfig with command line arguments
        BuildConfig.init(args);

        // Initialize LuaSandbox file logging for Desktop. getUserDataPath() is ""
        // for the plain desktop flavor (logs stay relative, like stdout.log below);
        // File(File(""), child) resolves to "/child" - redirect to the process cwd.
        File logDir = new File(getUserDataPath());
        if (logDir.getPath().isEmpty()) {
            logDir = new File(System.getProperty("user.dir"));
        }
        LuaSandbox.initDesktopFileLogging(logDir);

        // Check for web server parameter and start if requested
        int webServerPort = -1;
        boolean windowed = false;
        boolean minimized = false;
        for (String arg : args) {
            if (arg != null) {
                if (arg.startsWith("--webserver=") || arg.startsWith("-webserver=")) {
                    try {
                        String portStr = arg.split("=")[1];
                        webServerPort = Integer.parseInt(portStr);
                    } catch (Exception e) {
                        System.err.println("Invalid web server port: " + arg);
                    }
                } else if (arg.equals("--webserver") || arg.equals("-webserver")) {
                    webServerPort = 8080; // default port
                }
                if (arg.startsWith("--windowed")) {
                    windowed = true;
                    System.out.println("Windowed mode enabled via command line flag: " + arg);
                }
                if (arg.startsWith("--nosound")) {
                    GamePreferences.noSound = true;
                    System.out.println("Sound disabled via command line flag: " + arg);
                }
                if (arg.startsWith("--minimized")) {
                    minimized = true;
                    System.out.println("Minimized mode enabled via command line flag: " + arg);
                }
                if (arg.startsWith("--sz_pers_id=")) {
                    gcPersId = arg.substring("--sz_pers_id=".length());
                    System.out.println("GameCenter auth forwarding: pers_id received");
                }
                if (arg.startsWith("--sz_token=")) {
                    gcToken = arg.substring("--sz_token=".length());
                    System.out.println("GameCenter auth forwarding: token received");
                }
            }
        }

        // Start WebServer if requested, but don't block the main game
        if (webServerPort > 0) {
            try {
                WebServer server = new WebServer(webServerPort);
                server.start();
                System.out.println("WebServer started on port: " + webServerPort);
                System.out.println("Access at: " + WebServer.getServerAddress());
                System.out.println("Game will continue to run alongside the WebServer.");
            } catch (Exception e) {
                System.err.println("Failed to start WebServer: " + e.getMessage());
                EventCollector.logException(e);
            }
        }

        // an uncaught throwable on the main/render thread must never leave a
        // zombie process (loop dead, non-daemon webserver/executor threads
        // keeping the JVM alive) - log, then die cleanly in every mode
        final int fWebServerPort = webServerPort;
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            try {
                EventCollector.logException(throwable, "Uncaught on " + thread.getName());
            } catch (Throwable ignored) {
            }

            StringWriter stringWriter = new StringWriter();
            PrintWriter printWriter = new PrintWriter(stringWriter);
            throwable.printStackTrace(printWriter);
            String stackTrace = stringWriter.toString();

            if(!BuildConfig.DEBUG && fWebServerPort <= 0) {
                javax.swing.SwingUtilities.invokeLater(() -> {
                    try {
                        JOptionPane.showMessageDialog(
                                null,
                                "Unhandled Exception:\n" + throwable.getMessage() + "\n\nStack Trace:\n" + stackTrace,
                                "Error",
                                JOptionPane.ERROR_MESSAGE
                        );
                    } finally {
                        System.exit(1);
                    }
                });
            } else {
                System.err.println("Uncaught exception on " + thread.getName() + ":");
                throwable.printStackTrace();
                System.exit(1);
            }
        });

        if(!BuildConfig.DEBUG && webServerPort <= 0) {
            try {
                String logPath = getUserDataPath();
                // Ensure the directory exists
                new File(logPath).mkdirs();
                System.setOut(new PrintStream(new FileOutputStream(logPath + "stdout.log")));
                System.setErr(new PrintStream(new FileOutputStream(logPath + "stderr.log")));
            } catch (FileNotFoundException e) {
                EventCollector.logException(e);
            }
        }

        System.setProperty("https.protocols", "TLSv1.2");
        System.setProperty("jdk.module.addOpens", "java.base/java.util=ALL-UNNAMED");

        probeModules();

        Lwjgl3ApplicationConfiguration cfg = new Lwjgl3ApplicationConfiguration();
        cfg.setTitle("Remixed Pixel Dungeon");
        cfg.setBackBufferConfig(8, 8, 8, 8, 16, 0, 0);
        cfg.setForegroundFPS(60);
        
        if (minimized) {
            // Minimized window mode - 800x480 resolution but off-screen
            cfg.setWindowedMode(800, 480);
            cfg.setWindowPosition(-10000, -10000);
            cfg.setTitle("Remixed Dungeon - Minimized");
            cfg.setInitialVisible(false);
            System.out.println("Game configured to run in minimized mode: 800x480, off-screen (for screenshots)");
        } else if (windowed) {
            cfg.setWindowedMode(800, 480);
            System.out.println("Game configured to run in windowed mode: 800x480");
        } else {
            cfg.setFullscreenMode(Lwjgl3ApplicationConfiguration.getDisplayMode());
            System.out.println("Game configured to run in fullscreen mode");
        }
        cfg.enableGLDebugOutput(true, System.err);

        final RemixedDungeon game = new RemixedDungeon();

        // The lwjgl3 loop never invokes ApplicationListener.pause()/resume() - without this
        // the desktop build only saved on level transitions and window close, so a crash lost
        // everything done since the last transition. Mirror the Android lifecycle instead:
        // focus loss / minimize = pause (GameScene.pause saves), regain / restore = resume.
        cfg.setWindowListener(new Lwjgl3WindowAdapter() {
            @Override
            public void focusLost() {
                game.pause();
            }

            @Override
            public void focusGained() {
                game.resume();
            }

            @Override
            public void iconified(boolean iconified) {
                if (iconified) {
                    game.pause();
                } else {
                    game.resume();
                }
            }
        });


        final Lwjgl3Application app = new Lwjgl3Application(game, cfg);
    }

    private static void probeModules() {
        // Get the module of the current class
        Module currentModule = RemixedDungeonApp.class.getModule();

        // Get the module for java.base
        Module javaBaseModule = Object.class.getModule();

        // Open the java.util package to the current module
        javaBaseModule.addOpens("java.util", currentModule);
    }

    public static void restartApp() {
        try {
            // Get the Java Runtime
            Runtime runtime = Runtime.getRuntime();

            // Determine the operating system
            String os = System.getProperty("os.name").toLowerCase();

            // Create the command to restart the application
            List<String> command = new ArrayList<>();

            if (BuildConfig.FLAVOR_market.equals("snap")) {
                // On snap, re-execute the wrapper script to preserve all env vars and -D flags
                String snap = System.getenv("SNAP");
                if (snap != null) {
                    command.add(snap + "/bin/remixed-dungeon-wrapper.sh");
                    command.addAll(Arrays.asList(savedArgs));
                }
            }

            if (command.isEmpty() && BuildConfig.FLAVOR_market.equals("appimage")) {
                // On AppImage, re-execute via AppRun
                String appdir = System.getenv("APPDIR");
                if (appdir != null) {
                    command.add(appdir + "/AppRun");
                    command.addAll(Arrays.asList(savedArgs));
                }
            }

            if (command.isEmpty() && os.contains("win")) {
                // On Windows, use the RemixedDungeon.exe executable
                String exePath = System.getProperty("user.dir") + "/RemixedDungeon.exe";
                command.add(exePath);

                // Add saved arguments
                command.addAll(Arrays.asList(savedArgs));
            } else if (command.isEmpty()) {
                // On other platforms, use the Java command
                String java = System.getProperty("java.home") + "/bin/java";
                command.add(java);
                command.add("--add-opens");
                command.add("java.base/java.util=ALL-UNNAMED");
                command.add("-Dhttps.protocols=TLSv1.2");
                command.add("-cp");
                command.add(System.getProperty("java.class.path"));
                command.add(RemixedDungeonApp.class.getName());

                // Add saved arguments
                command.addAll(Arrays.asList(savedArgs));
            }

            PUtil.slog("app", "Restarting application with command: " + String.join(" ", command));

            // free the webserver port BEFORE exec: the successor process boots
            // while this one still lives and would die with BindException on
            // :8080 (bd 6tw). Retry-bind in BaseWebServer.start() is the net
            // for the wrappers we cannot stop here.
            try {
                if (BaseWebServer.instance != null) {
                    BaseWebServer.instance.shutdown();
                }
            } catch (Exception e) {
                PUtil.slog("app", "webserver shutdown on restart: " + e);
            }

            // Execute the command
            Process process = runtime.exec(command.toArray(new String[0]));

            // Print the process ID of the new process
            System.out.println("Restarting application with process ID: " + process.pid());

            // Exit the current instance of the application
            System.exit(0);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private static String getUserDataPath() {
        if (BuildConfig.FLAVOR_market.equals("snap") || BuildConfig.FLAVOR_market.equals("appimage")) {
            String home = System.getProperty("user.home");
            if (home != null && !home.isEmpty()) {
                String separator = FileSystems.getDefault().getSeparator();
                return home + separator + ".local" +
                        separator + "share" +
                        separator + "remixed-dungeon" +
                        separator;
            }
        }

        // Fallback to the original relative path behavior
        return "";
    }
}