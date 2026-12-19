package com.tac5studios.elementsshieldwall.join;

import com.tac5studios.elementsshieldwall.check.Check;
import com.tac5studios.elementsshieldwall.checks.Packets;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.config.Features;
import com.tac5studios.elementsshieldwall.core.Alerts;
import com.tac5studios.elementsshieldwall.core.Flags;
import com.tac5studios.elementsshieldwall.core.Logs;
import com.tac5studios.elementsshieldwall.data.PData;
import com.tac5studios.elementsshieldwall.data.PlayersDb;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.BrandPayload;
import net.minecraft.network.protocol.configuration.ServerConfigurationPacketListener;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.network.payload.ModdedNetworkQueryComponent;
import net.neoforged.neoforge.network.registration.ChannelAttributes;
import net.neoforged.neoforge.network.registration.NetworkPayloadSetup;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.WeakHashMap;

/**
 * Join-time checks: client brand, the channel fingerprint (NeoForge 1.21.1 clients send no mod list, so the
 * channels they announce are all a server-only mod can see), and the sign probe after spawn.
 */
@SuppressWarnings("UnstableApiUsage") // NeoForge has no public API for the channels a client announced
public final class JoinChecks {

    private static final Map<Connection, String> BRANDS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Connection, Set<String>> CHANNELS = Collections.synchronizedMap(new WeakHashMap<>());
    private static MinecraftServer server;

    private JoinChecks() {}

    public static void server(MinecraftServer s) {
        server = s;
    }

    // =====================================================================
    // network thread hooks
    // =====================================================================

    /** Returns true to drop the payload. */
    public static boolean onPayload(ServerCommonPacketListenerImpl listener, ServerboundCustomPayloadPacket pk) {
        if (pk.payload() instanceof BrandPayload(String brand)) {
            BRANDS.put(listener.getConnection(), brand.length() > 64 ? brand.substring(0, 64) : brand);
            if (listener instanceof ServerGamePacketListenerImpl g) {
                PData d = PData.get(g.player);
                if (d != null && d.ticks > 100 && !d.brand.isEmpty() && !d.brand.equals(brand) && server != null) {
                    server.execute(() -> Flags.flag(d, Check.CLIENT_BRAND, "changed brand from " + d.brand + " to " + brand));
                }
            }
            return false;
        }
        if (listener instanceof ServerGamePacketListenerImpl g) return Packets.channel(g, pk);
        return false;
    }

    public static void onChannels(ServerConfigurationPacketListener listener, Map<ConnectionProtocol, Set<ModdedNetworkQueryComponent>> channels) {
        Set<String> all = new HashSet<>();
        for (Set<ModdedNetworkQueryComponent> s : channels.values()) for (ModdedNetworkQueryComponent c : s) all.add(c.id().toString());
        CHANNELS.computeIfAbsent(listener.getConnection(), k -> Collections.synchronizedSet(new HashSet<>())).addAll(all);
    }

    public static void onRegister(Connection connection, Set<ResourceLocation> ids) {
        Set<String> set = CHANNELS.computeIfAbsent(connection, k -> Collections.synchronizedSet(new HashSet<>()));
        for (ResourceLocation r : ids) set.add(r.toString());
    }

    // =====================================================================
    // after login (server thread)
    // =====================================================================

    public static void onJoin(ServerPlayer p) {
        PData d = PData.get(p);
        if (d == null) return;
        Connection conn = p.connection.getConnection();
        String brand = BRANDS.getOrDefault(conn, "");
        Set<String> chans = new HashSet<>(CHANNELS.getOrDefault(conn, Set.of()));
        d.brand = brand;
        d.channels = chans;
        PlayersDb.Entry e = PlayersDb.of(p.getUUID(), p.getGameProfile().getName());
        e.brand = brand;

        boolean neo = ChannelAttributes.getConnectionType(conn) == ConnectionType.NEOFORGE;
        d.extra.put("neoforgeConnection", neo);
        if (!Features.on("mod_check")) return;

        // channels the server doesn't have
        Set<String> serverHas = new HashSet<>();
        NetworkPayloadSetup setup = ChannelAttributes.getPayloadSetup(conn);
        if (setup != null) {
            for (ConnectionProtocol proto : ConnectionProtocol.values()) {
                try {
                    setup.getChannels(proto).keySet().forEach(r -> serverHas.add(r.toString()));
                } catch (RuntimeException ignored) {
                }
            }
        }
        Set<String> known = knownNamespaces();
        TreeSet<String> personal = new TreeSet<>();
        TreeSet<String> unknownNs = new TreeSet<>();
        for (String c : chans) {
            if (serverHas.contains(c)) continue;
            String ns = c.contains(":") ? c.substring(0, c.indexOf(':')) : c;
            if (ns.equals("minecraft") || ns.equals("neoforge") || ns.equals("c")) continue; // every NeoForge client has these
            personal.add(c);
            if (!known.contains(ns)) unknownNs.add(ns);
        }
        e.extraChannels = new ArrayList<>(personal);
        e.fingerprint = personal.isEmpty() ? "" : sha(String.join("\n", personal));
        PlayersDb.markDirty();
        Logs.session("JOIN " + d.name + " brand=" + brand + " channels=" + chans.size() + " extra=" + personal);
        Alts.onJoin(p, d, e);

        for (String ns : unknownNs) lookup(p, d, ns, 0);
        SignProbe.schedule(d);
    }

    /** 5 seconds after join: the brand can arrive late, so it is read then (alert only: easy to fake). */
    public static void tick(PData d) {
        if (d.ticks != 100 || d.player == null || !Features.on("mod_check") || !Features.on("client_brand")) return;
        String brand = BRANDS.getOrDefault(d.player.connection.getConnection(), d.brand);
        d.brand = brand;
        PlayersDb.Entry e = PlayersDb.get(d.id);
        if (e != null) e.brand = brand;
        List<String> allowed = Cfg.JOIN.strings("brand.allowed");
        if (allowed.isEmpty()) allowed = List.of("neoforge");
        if (brand.isEmpty()) Flags.flag(d, Check.CLIENT_BRAND, "sent no client brand");
        else if (!allowed.contains(brand)) Flags.flag(d, Check.CLIENT_BRAND, "client brand \"" + brand + "\"");
    }

    private static void lookup(ServerPlayer p, PData d, String ns, int round) {
        Lookup.check(ns, r -> server.execute(() -> {
            if (p.hasDisconnected()) return;
            switch (r) {
                case FOUND -> Logs.session("CHANNEL " + d.name + " " + ns + " is a published mod: allowed");
                case NONE -> Flags.flag(d, Check.UNKNOWN_CHANNEL, "client mod \"" + ns + "\" is not a published mod on Modrinth or CurseForge");
                case ERROR -> {
                    Alerts.staffQuiet("&e" + d.name + " &7has client mod &f" + ns + "&7 that couldn't be checked yet (lookup failed). Pending.", d.name);
                    Logs.session("CHANNEL " + d.name + " " + ns + " pending (lookup failed)");
                }
            }
        }));
    }

    /** Server mods, built-in namespaces, aliases and the owner's allow list. */
    static Set<String> knownNamespaces() {
        Set<String> k = new HashSet<>(List.of("minecraft", "neoforge", "c", "forge", "fml"));
        for (var m : ModList.get().getMods()) k.add(m.getModId());
        k.addAll(Cfg.JOIN.strings("channels.allowed"));
        for (String a : Cfg.JOIN.strings("channels.aliases")) {
            int i = a.indexOf('=');
            if (i > 0) k.add(a.substring(0, i).trim());
        }
        return k;
    }

    /** /shieldwall recheck: run the join checks again. */
    public static void recheck(ServerPlayer p) {
        PData d = PData.get(p);
        if (d == null) return;
        for (String c : d.channels) {
            String ns = c.contains(":") ? c.substring(0, c.indexOf(':')) : c;
            String[] s = Lookup.get(ns);
            if (!knownNamespaces().contains(ns) && (s == null || !"found".equals(s[0]) && !"allowed".equals(s[0]))) {
                if (s != null && "none".equals(s[0])) Lookup.remove(ns);
                lookup(p, d, ns, 1);
            }
        }
        SignProbe.schedule(d);
    }

    static String sha(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))).substring(0, 32);
        } catch (Exception e) {
            return "";
        }
    }

    public static void forget(Connection c) {
        BRANDS.remove(c);
        CHANNELS.remove(c);
    }
}
