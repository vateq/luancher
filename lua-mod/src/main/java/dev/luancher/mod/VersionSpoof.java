package dev.luancher.mod;

import java.util.LinkedHashMap;
import java.util.Map;

import static dev.luancher.mod.LuaApi.NIL;
import static dev.luancher.mod.LuaApi.NONE;
import static dev.luancher.mod.LuaApi.of;
import static dev.luancher.mod.LuaApi.str;

/**
 * VersionService: the Minecraft version and client brand that servers (and the title screen / F3) see.
 * The protocol number goes into the handshake of server pings and joins (HandshakeMixin), the brand into the
 * minecraft:brand message (BrandMixin), the name onto the title screen and F3 (VersionTextMixin).
 */
public final class VersionSpoof {
    private VersionSpoof() {}

    /** Protocol numbers of release versions (several versions can share one). */
    static final Map<String, Integer> PROTOCOLS = new LinkedHashMap<>();
    static {
        Object[][] t = {
            {"1.8.9", 47}, {"1.9.4", 110}, {"1.10.2", 210}, {"1.11.2", 316}, {"1.12.2", 340}, {"1.13.2", 404}, {"1.14.4", 498},
            {"1.15.2", 578}, {"1.16.1", 736}, {"1.16.5", 754}, {"1.17", 755}, {"1.17.1", 756}, {"1.18.1", 757}, {"1.18.2", 758},
            {"1.19", 759}, {"1.19.2", 760}, {"1.19.3", 761}, {"1.19.4", 762}, {"1.20", 763}, {"1.20.1", 763}, {"1.20.2", 764},
            {"1.20.3", 765}, {"1.20.4", 765}, {"1.20.5", 766}, {"1.20.6", 766}, {"1.21", 767}, {"1.21.1", 767}, {"1.21.2", 768},
            {"1.21.3", 768}, {"1.21.4", 769}, {"1.21.5", 770}, {"1.21.6", 771}, {"1.21.7", 772}, {"1.21.8", 772}, {"1.21.9", 773},
            {"1.21.10", 773}, {"1.21.11", 774},
        };
        for (Object[] r : t) PROTOCOLS.put((String) r[0], (Integer) r[1]);
    }

    /** The version name shown and its protocol, or null = the real ones. */
    private record Version(String name, int protocol, boolean pingOnly, LuaScript owner) {}
    private static volatile Version version;
    private static LuaScript brandOwner;
    /** The brand sent to servers, or null = the real one ("fabric"). */
    public static volatile String brand;

    public static String realName() { return net.minecraft.SharedConstants.getCurrentVersion().name(); }
    public static int realProtocol() { return net.minecraft.SharedConstants.getProtocolVersion(); }

    /** The protocol to put into a handshake; status = a server-list ping. */
    public static int protocolFor(int real, boolean status) {
        Version v = version;
        return v == null || (v.pingOnly && !status) ? real : v.protocol;
    }

    public static String shownName(String real) {
        Version v = version;
        return v == null ? real : v.name;
    }

    static boolean owns(LuaScript s) {
        Version v = version;
        return brandOwner == s || (v != null && v.owner == s);
    }

    static void release(LuaScript s) {
        if (version != null && version.owner == s) version = null;
        if (brandOwner == s) { brand = null; brandOwner = null; }
    }

    static void reset() {
        version = null;
        brandOwner = null;
        brand = null;
    }

    static void register(Map<String, LuaApi.Native> n) {
        // versionSet(name, protocol?, pingOnly?): protocol nil = looked up from the name.
        n.put("versionSet", (sc, l) -> {
            if (l.isNoneOrNil(1)) { version = null; return NONE; }
            String v = str(l, 1).trim();
            Integer p = PROTOCOLS.get(v);
            if (!l.isNoneOrNil(2)) {
                double supplied = l.toNumber(2);
                if (!l.isNumber(2) || supplied != (int) supplied)
                    throw new IllegalArgumentException("VersionService.SetVersion: expected an integer protocol number");
                p = (int) supplied;
            }
            if (p == null) {
                if (v.equals(realName())) p = realProtocol();
                else throw new IllegalArgumentException("VersionService.SetVersion: unknown version " + v
                    + ". Give the protocol number too: SetVersion(\"" + v + "\", 767)");
            }
            boolean pingOnly = l.toBoolean(3);
            version = new Version(v, p, pingOnly, sc);
            LuaLog.info("Luancher", "Version for servers: " + v + " (protocol " + p + (pingOnly ? ", server list only" : "") + ")");
            return NONE;
        });
        n.put("versionGet", (sc, l) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            Version v = version;
            m.put("name", v == null ? realName() : v.name);
            m.put("protocol", v == null ? realProtocol() : v.protocol);
            m.put("realName", realName());
            m.put("realProtocol", realProtocol());
            m.put("spoofed", v != null);
            m.put("pingOnly", v != null && v.pingOnly);
            m.put("brand", brand == null ? net.minecraft.client.ClientBrandRetriever.getClientModName() : brand);
            return of(m);
        });
        n.put("versionBrand", (sc, l) -> {
            String value = l.isNoneOrNil(1) ? null : str(l, 1);
            if (value != null && (value.isEmpty() || value.length() > 64))
                throw new IllegalArgumentException("VersionService.SetBrand: 1-64 characters");
            brand = value;
            brandOwner = value == null ? null : sc;
            return NONE;
        });
        n.put("versionList", (sc, l) -> {
            var versions = new LinkedHashMap<>(PROTOCOLS);
            versions.put(realName(), realProtocol());
            return of(versions);
        });
        n.put("versionProtocol", (sc, l) -> {
            String name = str(l, 1).trim();
            if (name.equals(realName())) return of(realProtocol());
            Integer p = PROTOCOLS.get(name);
            return p == null ? NIL : of(p);
        });
    }
}
