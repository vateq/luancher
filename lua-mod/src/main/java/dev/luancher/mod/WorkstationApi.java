package dev.luancher.mod;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundRenameItemPacket;
import net.minecraft.network.protocol.game.ServerboundSetBeaconPacket;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.world.level.block.entity.BeaconBlockEntity;
import party.iroiro.luajava.Lua;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static dev.luancher.mod.LuaApi.*;

/** Extra reads and packets on the player's existing menu. No simulated input or persistent screen references. */
final class WorkstationApi {
    private WorkstationApi() {}

    static void register(Map<String, LuaApi.Native> n) {
        // stationInfo() returns type, menu ID, synchronized progress and visible input/output data, or nil.
        n.put("stationInfo", (sc, l) -> info());
        // stationChoose(menuId, type, index) selects a one-based Stonecutter recipe or Loom pattern.
        n.put("stationChoose", (sc, l) -> choose(l));
        // stationRename(menuId, name) submits a plain-text name to an open anvil. Returns success and reason.
        n.put("stationRename", (sc, l) -> rename(l));
        // stationBeacon(menuId, primary, secondary?) submits the effects using the beacon's payment.
        n.put("stationBeacon", (sc, l) -> beacon(l));
    }

    private static void item(Map<String, Object> out, String key, ItemStack item) {
        if (!item.isEmpty()) out.put(key, EntityData.itemData(item));
    }

    private static String key(Holder<?> holder) {
        return holder.unwrapKey().map(k -> k.identifier().toString()).orElse("?");
    }

    private static Object[] info() {
        var player = mc().player;
        if (player == null || mc().level == null) return NIL;
        AbstractContainerMenu menu = player.containerMenu;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("MenuId", menu.containerId);
        if (menu instanceof AbstractFurnaceMenu f) {
            out.put("Type", "Furnace");
            out.put("Lit", f.isLit());
            out.put("FuelRemaining", f.getLitProgress());
            out.put("Progress", f.getBurnProgress());
            item(out, "Input", f.getSlot(AbstractFurnaceMenu.INGREDIENT_SLOT).getItem());
            item(out, "Fuel", f.getSlot(AbstractFurnaceMenu.FUEL_SLOT).getItem());
            item(out, "Result", f.getResultSlot().getItem());
        } else if (menu instanceof BrewingStandMenu b) {
            out.put("Type", "BrewingStand");
            out.put("Fuel", b.getFuel());
            out.put("TotalFuel", b.getTotalFuel());
            out.put("Ticks", b.getBrewingTicks());
            out.put("TotalTicks", b.getTotalBrewingTicks());
            item(out, "Ingredient", b.getSlot(3).getItem());
            for (int i = 0; i < 3; i++) item(out, "Bottle" + (i + 1), b.getSlot(i).getItem());
        } else if (menu instanceof SmithingMenu s) {
            out.put("Type", "Smithing");
            out.put("RecipeError", s.hasRecipeError());
            item(out, "Template", s.getSlot(SmithingMenu.TEMPLATE_SLOT).getItem());
            item(out, "Base", s.getSlot(SmithingMenu.BASE_SLOT).getItem());
            item(out, "Addition", s.getSlot(SmithingMenu.ADDITIONAL_SLOT).getItem());
            item(out, "Result", s.getSlot(SmithingMenu.RESULT_SLOT).getItem());
        } else if (menu instanceof AnvilMenu a) {
            out.put("Type", "Anvil");
            out.put("Cost", a.getCost());
            item(out, "Input", a.getSlot(AnvilMenu.INPUT_SLOT).getItem());
            item(out, "Addition", a.getSlot(AnvilMenu.ADDITIONAL_SLOT).getItem());
            item(out, "Result", a.getSlot(AnvilMenu.RESULT_SLOT).getItem());
        } else if (menu instanceof LoomMenu loom) {
            out.put("Type", "Loom");
            out.put("Selected", loom.getSelectedBannerPatternIndex() + 1);
            out.put("Choices", loom.getSelectablePatterns().stream().map(WorkstationApi::key).toList());
            item(out, "Banner", loom.getBannerSlot().getItem());
            item(out, "Dye", loom.getDyeSlot().getItem());
            item(out, "Pattern", loom.getPatternSlot().getItem());
            item(out, "Result", loom.getResultSlot().getItem());
        } else if (menu instanceof StonecutterMenu stone) {
            out.put("Type", "Stonecutter");
            out.put("Selected", stone.getSelectedRecipeIndex() + 1);
            var choices = new ArrayList<Object>();
            var context = SlotDisplayContext.fromLevel(mc().level);
            for (var entry : stone.getVisibleRecipes().entries()) {
                if (choices.size() >= 2048) throw new IllegalArgumentException("Too many visible recipes (limit 2048)");
                var result = entry.recipe().optionDisplay().resolveForFirstStack(context);
                choices.add(result.isEmpty() ? Map.of("Empty", true) : EntityData.itemData(result));
            }
            out.put("Choices", choices);
            item(out, "Input", stone.getSlot(StonecutterMenu.INPUT_SLOT).getItem());
            item(out, "Result", stone.getSlot(StonecutterMenu.RESULT_SLOT).getItem());
        } else if (menu instanceof BeaconMenu beacon) {
            out.put("Type", "Beacon");
            out.put("Levels", beacon.getLevels());
            out.put("Payment", beacon.hasPayment());
            if (beacon.getPrimaryEffect() != null) out.put("Primary", key(beacon.getPrimaryEffect()));
            if (beacon.getSecondaryEffect() != null) out.put("Secondary", key(beacon.getSecondaryEffect()));
        } else if (menu instanceof LecternMenu lectern) {
            out.put("Type", "Lectern");
            BlockEntityApi.book(out, lectern.getBook(), lectern.getPage());
        } else return NIL;
        return of(out);
    }

    static int choice(double number, int size) {
        if (number != (int) number || number < 1 || number > size)
            throw new IllegalArgumentException("Expected an available choice starting at 1");
        return (int) number - 1;
    }

    private static Object[] choose(Lua l) {
        var player = actionPlayer();
        var menu = player.containerMenu;
        if (l.toNumber(1) != menu.containerId) return of(false, "menu_changed");
        int size;
        if (menu instanceof StonecutterMenu stone && str(l, 2).equals("Stonecutter")) size = stone.getNumberOfVisibleRecipes();
        else if (menu instanceof LoomMenu loom && str(l, 2).equals("Loom")) size = loom.getSelectablePatterns().size();
        else return of(false, "wrong_menu");
        int index = choice(l.toNumber(3), size);
        if (!menu.clickMenuButton(player, index)) return of(false, "unchanged");
        mc().gameMode.handleInventoryButtonClick(menu.containerId, index);
        return of(true);
    }

    static void validateName(String name) {
        if (name.length() > AnvilMenu.MAX_NAME_LENGTH || name.codePoints().anyMatch(c -> c < 32 || c == 127 || c == 167))
            throw new IllegalArgumentException("Expected a plain anvil name of at most " + AnvilMenu.MAX_NAME_LENGTH + " characters");
    }

    private static Object[] rename(Lua l) {
        var player = actionPlayer();
        if (!(player.containerMenu instanceof AnvilMenu menu) || menu.containerId != l.toNumber(1))
            return of(false, "anvil_closed");
        if (!menu.getSlot(AnvilMenu.INPUT_SLOT).hasItem()) return of(false, "empty_input");
        if (l.type(2) != Lua.LuaType.STRING) throw new IllegalArgumentException("Expected an anvil name");
        String name = str(l, 2);
        validateName(name);
        if (!menu.setItemName(name)) return of(false, "unchanged");
        player.connection.send(new ServerboundRenameItemPacket(name));
        return of(true);
    }

    private static Holder<MobEffect> effect(String id) {
        return BuiltInRegistries.MOB_EFFECT.get(RegistryData.identifier(id))
            .orElseThrow(() -> new IllegalArgumentException("Unknown beacon effect: " + id));
    }

    private static Object[] beacon(Lua l) {
        var player = actionPlayer();
        if (!(player.containerMenu instanceof BeaconMenu menu) || menu.containerId != l.toNumber(1))
            return of(false, "beacon_closed");
        if (!menu.hasPayment()) return of(false, "missing_payment");
        var primary = effect(str(l, 2));
        var secondary = l.isNoneOrNil(3) ? null : effect(str(l, 3));
        if (!BeaconBlockEntity.validateEffects(primary, secondary, menu.getLevels())) return of(false, "invalid_effects");
        player.connection.send(new ServerboundSetBeaconPacket(Optional.of(primary), Optional.ofNullable(secondary)));
        return of(true);
    }
}
