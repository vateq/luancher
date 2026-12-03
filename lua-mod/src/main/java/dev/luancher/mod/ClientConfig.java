package dev.luancher.mod;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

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

    private static ClientConfig instance;

    private static Path file() { return FabricLoader.getInstance().getConfigDir().resolve("luancher-client.json"); }

    public static ClientConfig get() {
        if (instance == null) {
            try {
                if (Files.exists(file())) instance = new Gson().fromJson(Files.readString(file(), StandardCharsets.UTF_8), ClientConfig.class);
            } catch (Exception e) {
                LuaLog.warn("Luancher", "Could not load the Luancher settings: " + e.getMessage());
            }
            if (instance == null) instance = new ClientConfig();
            instance.clamp();
        }
        return instance;
    }

    void clamp() {
        // Steps of 0.05. The smooth font is sharp at any size; the Minecraft font only at whole numbers.
        uiSize = Math.max(0.75, Math.min(4, Math.round(uiSize * 20) / 20.0));
        guiScale = uiSize;
        editorScale = Math.max(0.5, Math.min(3, editorScale));
        editorTabSize = Math.max(1, Math.min(8, editorTabSize));
    }

    public void save() {
        clamp();
        try {
            Files.createDirectories(file().getParent());
            Files.writeString(file(), new GsonBuilder().setPrettyPrinting().create().toJson(this), StandardCharsets.UTF_8);
        } catch (Exception e) {
            LuaLog.warn("Luancher", "Could not save the settings: " + e.getMessage());
        }
    }
}
