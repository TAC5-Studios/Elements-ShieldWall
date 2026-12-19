package com.tac5studios.elementsshieldwall.join;

import com.mojang.authlib.GameProfile;
import com.tac5studios.elementsshieldwall.check.Check;
import com.tac5studios.elementsshieldwall.config.Features;
import com.tac5studios.elementsshieldwall.core.Alerts;
import com.tac5studios.elementsshieldwall.core.Flags;
import com.tac5studios.elementsshieldwall.data.PData;
import com.tac5studios.elementsshieldwall.data.PlayersDb;
import com.tac5studios.elementsshieldwall.data.Record;
import com.tac5studios.elementsshieldwall.data.Records;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Set;
import java.util.UUID;

/** Alts and ban evasion: same IP or same client fingerprint as a banned account (alert only), and account watch. */
public final class Alts {

    private Alts() {}

    public static boolean banned(MinecraftServer server, UUID id) {
        Record r = Records.get(id);
        if (r != null && (r.permBanned || r.jail != null)) return true;
        PlayersDb.Entry e = PlayersDb.get(id);
        String name = e == null ? "" : e.name;
        return server.getPlayerList().getBans().isBanned(new GameProfile(id, name == null ? "" : name));
    }

    static void onJoin(ServerPlayer p, PData d, PlayersDb.Entry e) {
        MinecraftServer server = p.server;
        if (Features.on("alts")) {
            for (UUID other : PlayersDb.sameIp(p.getUUID())) {
                if (banned(server, other)) {
                    Flags.flag(d, Check.ALT, "joined from an IP used by banned account " + name(other));
                    break;
                }
            }
            for (UUID other : PlayersDb.sameFingerprint(p.getUUID())) {
                if (banned(server, other)) {
                    Flags.flag(d, Check.ALT, "has the same client mods as banned account " + name(other));
                    break;
                }
            }
        }
        if (Features.on("account_watch") && !Login.isStaff(p)) {
            String ip = Login.ip(p.connection.getConnection());
            Vpn.Hit hit = Vpn.match(ip);
            if (hit != null && !e.hostingSeen && e.ips.size() > 1) {
                Alerts.staffQuiet("&e" + d.name + " &7joined from a hosting/VPN range for the first time (" + hit.range() + ")", d.name);
            }
            if (hit != null) e.hostingSeen = true;
        }
    }

    public static String name(UUID id) {
        PlayersDb.Entry e = PlayersDb.get(id);
        return e == null || e.name == null ? id.toString() : e.name;
    }

    public static Set<UUID> list(UUID id) {
        Set<UUID> s = PlayersDb.sameIp(id);
        s.addAll(PlayersDb.sameFingerprint(id));
        return s;
    }
}
