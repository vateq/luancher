package dev.luancher.mod;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** LuaClient settings (config/luancher-client.json), independent from Minecraft's own options. */
public final class ClientConfig {
    /** Size of all Luancher screens and Lua UI (screen pixels per GUI pixel), independent from Minecraft's GUI scale. */
    public double uiSize = 2;
    /** Same as uiSize; kept for the code that reads it. Derived, not saved. */
    public transient double guiScale = 2;
    /** Debug: draws slot numbers on inventory and container slots. */
    public boolean debugSlots = false;
    /** Debug boxes on the HUD: the block / entity under the crosshair, and your own position. */
    public boolean debugTargetBlock = false;
    public boolean debugTargetEntity = false;
    public boolean debugPlayer = false;
    /** Text size in the in-game code editor, relative to the GUI scale. */
    public double editorScale = 1.0;
    public boolean showIndicator = true;
    public boolean editorAutocomplete = true;
    public int editorTabSize = 2;
    /** Smooth vector font (sharp at any UI size). false = Minecraft's pixel font. */
    public boolean smoothFont = true;
    /** The small Luancher logo in the top left corner of the game. RenderService.SetLogo(false) turns it off. */
    public boolean showLogo = true;
    /** Theme colour (#RRGGBB) of Luancher menus; the launcher writes its own theme here when the game starts. */
    public String accent = "#3DDC84";

    private static volatile ClientConfig instance;

    private static Path file() { return FabricLoader.getInstance().getConfigDir().resolve("luancher-client.json"); }

    public static ClientConfig get() {
        var config = instance;
        return config == null ? initialize() : config;
    }

    private static synchronized ClientConfig initialize() {
        if (instance == null) {
            try { instance = load(file()); }
            catch (RuntimeException e) {
                instance = new ClientConfig();
                LuaLog.local(LuaLog.Level.WARN, "Luancher", "Settings folder unavailable: " + e.getMessage());
            }
        }
        return instance;
    }

    static ClientConfig load(Path file) {
        try {
            if (Files.notExists(file)) return new ClientConfig();
            if (!Files.isRegularFile(file) || Files.size(file) > 65536)
                throw new java.io.IOException("Expected a JSON settings file up to 64 KiB");
            var data = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            if (!data.has("uiSize") && data.has("guiScale")) data.add("uiSize", data.get("guiScale"));
            ClientConfig config = new Gson().fromJson(data, ClientConfig.class);
            config.clamp();
            return config;
        } catch (Exception e) {
            LuaLog.local(LuaLog.Level.WARN, "Luancher", "Using default settings: " + e.getMessage());
            return new ClientConfig();
        }
    }

    void clamp() {
        if (!Double.isFinite(uiSize)) uiSize = 2;
        if (!Double.isFinite(editorScale)) editorScale = 1;
        if (accent == null || !accent.matches("#?[0-9a-fA-F]{6}")) accent = "#3DDC84";
        // Steps of 0.05. The smooth font is sharp at any size; the Minecraft font only at whole numbers.
        uiSize = Math.max(0.75, Math.min(4, Math.round(uiSize * 20) / 20.0));
        guiScale = uiSize;
        editorScale = Math.max(0.5, Math.min(3, editorScale));
        editorTabSize = Math.max(1, Math.min(8, editorTabSize));
    }

    void saveTo(Path path) throws java.io.IOException {
        Files.createDirectories(path.getParent());
        Path temp = Files.createTempFile(path.getParent(), "luancher-client-", ".tmp");
        try {
            Files.writeString(temp, new GsonBuilder().setPrettyPrinting().create().toJson(this), StandardCharsets.UTF_8);
            // Windows can briefly deny a second rename while another instance replaces this file.
            // Keep the finished temporary file, retry only this collision, and never truncate the destination.
            for (int attempt = 0; ; attempt++) {
                try {
                    try { Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
                    catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {
                        Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
                    }
                    break;
                } catch (java.nio.file.AccessDeniedException denied) {
                    if (attempt >= 4 || Thread.currentThread().isInterrupted()) throw denied;
                    java.util.concurrent.locks.LockSupport.parkNanos(1_000_000L << attempt);
                }
            }
        } finally { Files.deleteIfExists(temp); }
    }

    public void save() {
        clamp();
        try {
            saveTo(file());
        } catch (Exception e) {
            LuaLog.warn("Luancher", "Could not save the settings: " + e.getMessage());
        }
    }
}
