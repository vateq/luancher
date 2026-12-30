package dev.luancher.mod;

import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.core.Registry;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import party.iroiro.luajava.Lua;

import java.util.Map;

import static dev.luancher.mod.ClientReads.*;
import static dev.luancher.mod.LuaApi.*;

/** Page the registries actually available on this connection, including dynamic registries. */
final class CatalogReads {
    private CatalogReads() {}

    static void register(Map<String, LuaApi.Native> n) {
        n.put("registries", (sc, l) -> absent() ? NIL :
            page(l, 256, mc().level.registryAccess().listRegistryKeys().iterator(), key -> key.identifier().toString()));
        n.put("registryEntries", (sc, l) -> catalog(l, false));
        n.put("registryTagNames", (sc, l) -> catalog(l, true));
        n.put("registryTagPage", (sc, l) -> {
            if (absent()) return NIL;
            var registry = lookup(l);
            return registry == null ? of(null, "unknown_registry") : members(l, registry, str(l, 4));
        });
        n.put("disconnectReason", (sc, l) -> {
            if (mc().gui == null || !(mc().gui.screen() instanceof DisconnectedScreen screen)) return NIL;
            var details = (DisconnectionDetails) field(DisconnectedScreen.class, screen, "details");
            return of(details.reason().getString(4096));
        });
    }

    private static Registry<?> lookup(Lua l) {
        var key = ResourceKey.createRegistryKey(RegistryData.identifier(str(l, 3)));
        return mc().level.registryAccess().lookup(key).orElse(null);
    }

    private static Object[] catalog(Lua l, boolean tags) {
        if (absent()) return NIL;
        var registry = lookup(l);
        if (registry == null) return of(null, "unknown_registry");
        if (tags) return page(l, 256, registry.getTags().iterator(), tag -> tag.key().location().toString());
        return page(l, 256, registry.keySet().iterator(), Object::toString);
    }

    private static <T> Object[] members(Lua l, Registry<T> registry, String name) {
        var tag = registry.get(TagKey.create(registry.key(), RegistryData.identifier(name))).orElse(null);
        return tag == null ? of(null, "unknown_tag") :
            page(l, 256, tag.iterator(), holder -> registry.getKey(holder.value()).toString());
    }
}
