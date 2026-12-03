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
    public static volatile String name;
    public static volatile Integer protocol;
    /** true: only server-list pings use the fake protocol; joining uses the real one. */
    public static volatile boolean pingOnly;
    /** The brand sent to servers, or null = the real one ("fabric"). */
    public static volatile String brand;

    public static String realName() { return net.minecraft.SharedConstants.getCurrentVersion().name(); }
    public static int realProtocol() { return net.minecraft.SharedConstants.getProtocolVersion(); }

    /** The protocol to put into a handshake; status = a server-list ping. */
    public static int protocolFor(int real, boolean status) {
        Integer p = protocol;
        if (p == null || (pingOnly && !status)) return real;
        return p;
    }

    public static String shownName(String real) {
        String n = name;
        return n == null ? real : n;
    }

    static void reset() {
        name = null;
        protocol = null;
        pingOnly = false;
        brand = null;
    }

    static void register(Map<String, LuaApi.Native> n) {
        // versionSet(name, protocol?, pingOnly?): protocol nil = looked up from the name.
        n.put("versionSet", (sc, l) -> {
            if (l.isNoneOrNil(1)) { name = null; protocol = null; pingOnly = false; return NONE; }
            String v = str(l, 1).trim();
            Integer p = l.isNoneOrNil(2) ? PROTOCOLS.get(v) : (int) l.toNumber(2);
            if (p == null) {
                if (v.equals(realName())) p = realProtocol();
                else throw new IllegalArgumentException("VersionService.SetVersion: unknown version " + v
                    + ". Give the protocol number too: SetVersion(\"" + v + "\", 767)");
            }
            name = v;
            protocol = p;
            pingOnly = l.toBoolean(3);
            LuaLog.info("Luancher", "Version for servers: " + v + " (protocol " + p + (pingOnly ? ", server list only" : "") + ")");
            return NONE;
        });
        n.put("versionGet", (sc, l) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name == null ? realName() : name);
            m.put("protocol", protocol == null ? realProtocol() : protocol);
            m.put("realName", realName());
            m.put("realProtocol", realProtocol());
            m.put("spoofed", name != null);
            m.put("pingOnly", pingOnly);
            m.put("brand", brand == null ? net.minecraft.client.ClientBrandRetriever.getClientModName() : brand);
            return of(m);
        });
        n.put("versionBrand", (sc, l) -> {
            brand = l.isNoneOrNil(1) ? null : str(l, 1);
            if (brand != null && (brand.isEmpty() || brand.length() > 64)) { brand = null; throw new IllegalArgumentException("VersionService.SetBrand: 1-64 characters"); }
            return NONE;
        });
        n.put("versionList", (sc, l) -> of(new LinkedHashMap<>(PROTOCOLS)));
        n.put("versionProtocol", (sc, l) -> { Integer p = PROTOCOLS.get(str(l, 1).trim()); return p == null ? NIL : of(p); });
    }
}
