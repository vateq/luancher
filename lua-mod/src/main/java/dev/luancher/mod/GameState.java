package dev.luancher.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import static dev.luancher.mod.LuaApi.of;

/**
 * GameService: which menu is open and whether the player is in a world. Every menu has an id: a few fixed
 * ones (main_menu, singleplayer, multiplayer, settings, inventory, chest, ...) and, for any other screen, its
 * class name in snake_case (VideoSettingsScreen -> video_settings).
 */
final class GameState {
    private GameState() {}

    private static final Map<String, String> IDS = new LinkedHashMap<>();
    private static final Map<String, String> NAMES = new LinkedHashMap<>();
    static {
        id("TitleScreen", "main_menu", "Main menu");
        id("SelectWorldScreen", "singleplayer", "Singleplayer");
        id("CreateWorldScreen", "create_world", "Create world");
        id("EditWorldScreen", "edit_world", "Edit world");
        id("JoinMultiplayerScreen", "multiplayer", "Multiplayer");
        id("ManageServerScreen", "edit_server", "Edit server");
        id("DirectJoinServerScreen", "direct_connect", "Direct connection");
        id("ConnectScreen", "connecting", "Connecting");
        id("LevelLoadingScreen", "loading_world", "Loading world");
        id("ReceivingLevelScreen", "loading_world", "Loading world");
        id("GenericMessageScreen", "message", "Message");
        id("ProgressScreen", "progress", "Progress");
        id("DisconnectedScreen", "disconnected", "Disconnected");
        id("OptionsScreen", "settings", "Settings");
        id("VideoSettingsScreen", "video_settings", "Video settings");
        id("SoundOptionsScreen", "sound_settings", "Sound settings");
        id("ControlsScreen", "controls", "Controls");
        id("KeyBindsScreen", "key_binds", "Key binds");
        id("LanguageSelectScreen", "language", "Language");
        id("PackSelectionScreen", "resource_packs", "Resource packs");
        id("SkinCustomizationScreen", "skin_settings", "Skin customization");
        id("AccessibilityOptionsScreen", "accessibility", "Accessibility");
        id("ChatOptionsScreen", "chat_settings", "Chat settings");
        id("PauseScreen", "pause", "Game menu");
        id("ChatScreen", "chat", "Chat");
        id("InventoryScreen", "inventory", "Inventory");
        id("CreativeModeInventoryScreen", "creative_inventory", "Creative inventory");
        id("ContainerScreen", "chest", "Chest");
        id("ShulkerBoxScreen", "shulker_box", "Shulker box");
        id("CraftingScreen", "crafting_table", "Crafting table");
        id("FurnaceScreen", "furnace", "Furnace");
        id("BlastFurnaceScreen", "blast_furnace", "Blast furnace");
        id("SmokerScreen", "smoker", "Smoker");
        id("AnvilScreen", "anvil", "Anvil");
        id("EnchantmentScreen", "enchanting_table", "Enchanting table");
        id("BrewingStandScreen", "brewing_stand", "Brewing stand");
        id("MerchantScreen", "villager_trades", "Trading");
        id("HopperScreen", "hopper", "Hopper");
        id("DispenserScreen", "dispenser", "Dispenser");
        id("BeaconScreen", "beacon", "Beacon");
        id("GrindstoneScreen", "grindstone", "Grindstone");
        id("StonecutterScreen", "stonecutter", "Stonecutter");
        id("LoomScreen", "loom", "Loom");
        id("SmithingScreen", "smithing_table", "Smithing table");
        id("CartographyTableScreen", "cartography_table", "Cartography table");
        id("HorseInventoryScreen", "horse_inventory", "Horse inventory");
        id("BookViewScreen", "book", "Book");
        id("BookEditScreen", "book_edit", "Book and quill");
        id("SignEditScreen", "sign", "Sign");
        id("HangingSignEditScreen", "sign", "Sign");
        id("DeathScreen", "death", "Death screen");
        id("WinScreen", "credits", "Credits");
        id("AdvancementsScreen", "advancements", "Advancements");
        id("StatsScreen", "statistics", "Statistics");
        id("ShareToLanScreen", "open_to_lan", "Open to LAN");
        id("ConfirmScreen", "confirm", "Confirm");
        id("ScriptsScreen", "luancher_scripts", "Luancher scripts");
        id("CodeEditor", "luancher_editor", "Luancher editor");
        id("ConsoleScreen", "luancher_console", "Luancher console");
        id("SettingsScreen", "luancher_settings", "Luancher settings");
        id("LuaUiScreen", "lua_ui", "Lua UI");
    }

    private static void id(String cls, String id, String name) { IDS.put(cls, id); NAMES.putIfAbsent(id, name); }

    private static String last = null;

    static String currentId() {
        Screen s = Minecraft.getInstance().gui.screen();
        return s == null ? "none" : idOf(s);
    }

    static String idOf(Screen s) {
        for (Class<?> c = s.getClass(); c != null && c != Screen.class; c = c.getSuperclass()) {
            String id = IDS.get(c.getSimpleName());
            if (id != null) return id;
        }
        String n = s.getClass().getSimpleName().replaceAll("Screen$", "");
        if (n.isEmpty()) n = "screen";
        return n.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
    }

    static String nameOf(String id) {
        if (id.equals("none")) return "None";
        String n = NAMES.get(id);
        if (n != null) return n;
        Screen s = Minecraft.getInstance().gui.screen();
        if (s != null && idOf(s).equals(id) && s.getTitle() != null && !s.getTitle().getString().isBlank()) return s.getTitle().getString();
        String t = id.replace('_', ' ');
        return t.isEmpty() ? id : Character.toUpperCase(t.charAt(0)) + t.substring(1);
    }

    static boolean inGame() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.level != null;
    }

    static void tick(Minecraft mc) {
        if (ScriptManager.watching(LuaScript.Signal.menu)) {
            String id = currentId();
            if (last != null && !id.equals(last)) ScriptManager.notifySignal(LuaScript.Signal.menu, id, last);
            last = id;
        } else last = null;
        EntityData.tick(mc);
        PacketHooks.afterTick();
    }

    static void register(Map<String, LuaApi.Native> n) {
        // signalListen(name, enabled) enables sampling of target, blocktarget or menu for this script.
        n.put("signalListen", (sc, l) -> {
            if (!l.isBoolean(2)) throw new IllegalArgumentException("Expected a boolean");
            sc.signal(LuaScript.Signal.parse(LuaApi.str(l, 1)), l.toBoolean(2));
            return LuaApi.NONE;
        });
        n.put("gameMenuId", (sc, l) -> of(currentId()));
        n.put("gameMenuName", (sc, l) -> of(nameOf(l.isNoneOrNil(1) ? currentId() : LuaApi.str(l, 1))));
        n.put("gameMenuTitle", (sc, l) -> {
            Screen s = Minecraft.getInstance().gui.screen();
            return of(s == null || s.getTitle() == null ? "" : s.getTitle().getString());
        });
        n.put("gameMenuClass", (sc, l) -> {
            Screen s = Minecraft.getInstance().gui.screen();
            return of(s == null ? "" : s.getClass().getSimpleName());
        });
        n.put("clipboardSet", (sc, l) -> { Minecraft.getInstance().keyboardHandler.setClipboard(LuaApi.str(l, 1)); return LuaApi.NONE; });
        n.put("clipboardGet", (sc, l) -> of(Minecraft.getInstance().keyboardHandler.getClipboard()));
        n.put("resetGame", (sc, l) -> { ScriptManager.resetGame(); return LuaApi.NONE; });
        n.put("gameCloseMenu", (sc, l) -> { var mc = net.minecraft.client.Minecraft.getInstance(); boolean open = mc.gui.screen() != null; if (open) { if (mc.player != null && mc.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) mc.player.closeContainer(); else mc.gui.setScreen(null); } return of(open); });
        n.put("gameInGame", (sc, l) -> of(inGame()));
        n.put("gameMenuIds", (sc, l) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            NAMES.forEach(m::put);
            return of(m);
        });
        n.put("gameServer", (sc, l) -> {
            Minecraft mc = Minecraft.getInstance();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("InGame", inGame());
            m.put("Singleplayer", mc.hasSingleplayerServer());
            var sd = mc.getCurrentServer();
            if (sd != null) { m.put("Address", sd.ip); m.put("Name", sd.name); }
            if (mc.level != null) m.put("Dimension", mc.level.dimension().identifier().toString());
            if (mc.getConnection() != null) m.put("Players", (double) mc.getConnection().getOnlinePlayers().size());
            return of(m);
        });
    }
}
