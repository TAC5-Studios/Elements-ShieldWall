package com.tac5studios.elementsshieldwall.perm;

import com.tac5studios.elementsshieldwall.ElementsShieldWall;
import com.tac5studios.elementsshieldwall.check.Check;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.server.permission.PermissionAPI;
import net.neoforged.neoforge.server.permission.events.PermissionGatherEvent;
import net.neoforged.neoforge.server.permission.nodes.PermissionNode;
import net.neoforged.neoforge.server.permission.nodes.PermissionTypes;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Every shieldwall.* node. All are registered at startup whether their feature is on or not.
 * Staff tools are OP 3 and OP 4 only.
 */
public final class Perm {

    private static final Map<String, PermissionNode<Boolean>> NODES = new LinkedHashMap<>();
    private static final Map<String, Integer> OP = new LinkedHashMap<>();

    public static final String ALERTS = node("alerts", 3);
    public static final String STATUS = node("status", 3);
    public static final String MODS = node("mods", 3);
    public static final String FREEZE = node("freeze", 3);
    public static final String SPECTATE = node("spectate", 3);
    public static final String ALTS = node("alts", 3);
    public static final String EXEMPT = node("exempt", 3);
    public static final String REVIEW = node("review", 3);
    public static final String PUNISH = node("punish", 3);
    public static final String RECORDS = node("records", 3);
    public static final String ADMIN = node("admin", 3);
    public static final String WEB = node("web", 3);
    public static final String GUARD = node("guard", 3);
    public static final String PIN = node("pin", 4);
    /** Every check skipped. OP 4 only. */
    public static final String BYPASS = node("bypass", 4);

    static {
        for (Check c : Check.values()) node("bypass." + c.id(), 4);
        node("bypass.esp", 4);
    }

    private Perm() {}

    private static String node(String path, int op) {
        PermissionNode<Boolean> n = new PermissionNode<>(ElementsShieldWall.PERM_NS, path, PermissionTypes.BOOLEAN,
                (player, uuid, ctx) -> player != null && player.hasPermissions(op));
        NODES.put(n.getNodeName(), n);
        OP.put(n.getNodeName(), op);
        return n.getNodeName();
    }

    public static void onGatherNodes(PermissionGatherEvent.Nodes event) {
        event.addNodes(NODES.values().toArray(new PermissionNode<?>[0]));
    }

    public static boolean has(CommandSourceStack src, String node) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return src.hasPermission(Math.max(3, OP.getOrDefault(node, 3)));
        return has(p, node);
    }

    public static boolean has(ServerPlayer p, String node) {
        PermissionNode<Boolean> n = NODES.get(node);
        if (n == null) return p.hasPermissions(4);
        try {
            return PermissionAPI.getPermission(p, n);
        } catch (RuntimeException e) {
            return p.hasPermissions(OP.getOrDefault(node, 4));
        }
    }

    public static String bypass(Check c) {
        return ElementsShieldWall.PERM_NS + ".bypass." + c.id();
    }

    /** OP 3/4 - who a jailed player may message, and who sees staff tools. */
    public static boolean isAdmin(ServerPlayer p) {
        return p.hasPermissions(3);
    }
}
