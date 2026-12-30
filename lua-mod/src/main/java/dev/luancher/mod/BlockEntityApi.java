package dev.luancher.mod;

import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.LecternMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.*;
import party.iroiro.luajava.Lua;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static dev.luancher.mod.LuaApi.*;

/** Only client-visible block entity information. Sign edits go through the active vanilla editor. */
final class BlockEntityApi {
    private BlockEntityApi() {}

    static void register(Map<String, LuaApi.Native> n) {
        // blockEntityAt(x,y,z) returns the block entity type and available sign, banner, lectern, head or bell data.
        n.put("blockEntityAt", (sc, l) -> read(WorldData.position(l)));
        // signEditor() returns the active sign editor coordinates, side and current four lines, or nil.
        n.put("signEditor", (sc, l) -> editor(l, false));
        // signSubmit(x,y,z,side,line1,...,line4) finishes exactly the matching editor and returns success and a reason.
        n.put("signSubmit", (sc, l) -> editor(l, true));
        // lecternPage(menuId,page) requests a one-based page of the currently open book.
        n.put("lecternPage", (sc, l) -> {
            var player = actionPlayer();
            if (!(player.containerMenu instanceof LecternMenu menu) || menu.containerId != l.toNumber(1))
                return of(false, "lectern_closed");
            int page = pageIndex(l.toNumber(2), pages(menu.getBook()));
            mc().gameMode.handleInventoryButtonClick(menu.containerId, LecternMenu.BUTTON_PAGE_JUMP_RANGE_START + page);
            return of(true);
        });
    }

    private static Map<String, Object> face(SignBlockEntity sign, SignTextSlot side) {
        var text = sign.getText(side);
        var lines = text.getMessages(mc().isTextFilteringEnabled()).stream().map(Component::getString).toList();
        return Map.of("Lines", lines, "Color", text.getColor().getSerializedName(), "Glowing", text.hasGlowingText());
    }

    private static Object[] read(BlockPos pos) {
        var level = mc().level;
        if (!WorldData.available(level, pos)) return of(null, "unloaded");
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null || be.isRemoved()) return of(null, "none");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("Type", BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType()).toString());
        if (be instanceof SignBlockEntity sign) {
            out.put("Waxed", sign.isWaxed());
            out.put("Front", face(sign, SignTextSlot.FRONT));
            out.put("Back", face(sign, SignTextSlot.BACK));
        } else if (be instanceof BannerBlockEntity banner) {
            out.put("BaseColor", banner.getBaseColor().getSerializedName());
            List<Object> patterns = new ArrayList<>();
            for (var layer : banner.getPatterns().layers()) {
                patterns.add(Map.of("Pattern", layer.pattern().unwrapKey().map(k -> k.identifier().toString()).orElse("?"),
                    "Color", layer.color().getSerializedName()));
            }
            out.put("Patterns", patterns);
        } else if (be instanceof LecternBlockEntity lectern) {
            out.put("HasBook", be.getBlockState().getValue(net.minecraft.world.level.block.LecternBlock.HAS_BOOK));
            if (lectern.hasBook()) book(out, lectern.getBook(), lectern.getPage());
        } else if (be instanceof SkullBlockEntity skull) {
            var profile = skull.getOwnerProfile();
            if (profile != null) profile.name().ifPresent(name -> out.put("Owner", name));
            if (skull.getNoteBlockSound() != null) out.put("NoteSound", skull.getNoteBlockSound().toString());
        } else if (be instanceof BellBlockEntity bell) {
            out.put("Shaking", bell.shaking);
            out.put("Ticks", bell.ticks);
            if (bell.clickDirection != null) out.put("Direction", bell.clickDirection.getSerializedName());
        }
        return of(out);
    }

    private static int pages(ItemStack stack) {
        var written = stack.get(DataComponents.WRITTEN_BOOK_CONTENT);
        if (written != null) return written.pages().size();
        var draft = stack.get(DataComponents.WRITABLE_BOOK_CONTENT);
        return draft == null ? 0 : draft.pages().size();
    }

    static int pageIndex(double page, int count) {
        if (page != (int) page || page < 1 || page > count || page > 1_000_000)
            throw new IllegalArgumentException("Expected a visible page number starting at 1");
        return (int) page - 1;
    }

    static void book(Map<String, Object> out, ItemStack stack, int page) {
        int count = pages(stack);
        out.put("PageCount", count);
        if (page < 0 || page >= count) return;
        out.put("Page", page + 1);
        boolean filter = mc().isTextFilteringEnabled();
        var written = stack.get(DataComponents.WRITTEN_BOOK_CONTENT);
        if (written != null) {
            out.put("Title", written.title().get(filter));
            out.put("Author", written.author());
            out.put("Text", written.pages().get(page).get(filter).getString());
        } else {
            var draft = stack.get(DataComponents.WRITABLE_BOOK_CONTENT);
            if (draft != null) out.put("Text", draft.pages().get(page).get(filter));
        }
    }

    private static Object field(AbstractSignEditScreen screen, String name) {
        try {
            Field field = AbstractSignEditScreen.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(screen);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Cannot read this Minecraft version's sign editor", ex);
        }
    }

    static void validateLine(String line) {
        if (line.length() > 384 || line.codePoints().anyMatch(c -> c < 32 || c == 127 || c == 167))
            throw new IllegalArgumentException("Sign lines must contain plain text, at most 384 characters");
    }

    private static Object[] editor(Lua l, boolean submit) {
        if (!(mc().gui.screen() instanceof AbstractSignEditScreen screen))
            return submit ? of(false, "editor_closed") : NIL;
        var sign = (SignBlockEntity) field(screen, "sign");
        String[] messages = (String[]) field(screen, "messages");
        String side = field(screen, "slot") == SignTextSlot.FRONT ? "Front" : "Back";
        var pos = sign.getBlockPos();
        if (!submit) return of(Map.of("X", pos.getX(), "Y", pos.getY(), "Z", pos.getZ(),
            "Side", side, "Lines", List.of(messages), "MaxWidth", sign.getMaxTextLineWidth()));
        var player = actionPlayer();
        if (!pos.equals(WorldData.position(l)) || !side.equalsIgnoreCase(str(l, 4))
            || sign.isRemoved() || sign.getLevel() != mc().level || sign.isWaxed()
            || sign.playerIsTooFarAwayToEdit(player.getUUID()) || mc().getConnection() == null)
            return of(false, "editor_changed");
        String[] lines = new String[4];
        for (int i = 0; i < 4; i++) {
            if (l.type(i + 5) != Lua.LuaType.STRING) throw new IllegalArgumentException("Expected four sign lines");
            validateLine(lines[i] = str(l, i + 5));
            if (mc().font.width(lines[i]) > sign.getMaxTextLineWidth())
                throw new IllegalArgumentException("Sign line " + (i + 1) + " is too wide");
        }
        // removed() sends the sign update packet exactly once. Restore the draft if a screen hook cancels closing.
        String[] before = messages.clone();
        System.arraycopy(lines, 0, messages, 0, 4);
        try { screen.onClose(); }
        finally { if (mc().gui.screen() == screen) System.arraycopy(before, 0, messages, 0, 4); }
        return mc().gui.screen() == screen ? of(false, "close_cancelled") : of(true);
    }
}
