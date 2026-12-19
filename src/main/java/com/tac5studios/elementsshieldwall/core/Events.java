package com.tac5studios.elementsshieldwall.core;

import com.tac5studios.elementsshieldwall.ElementsShieldWall;
import com.tac5studios.elementsshieldwall.checks.AntiEsp;
import com.tac5studios.elementsshieldwall.checks.Behaviour;
import com.tac5studios.elementsshieldwall.checks.Combat;
import com.tac5studios.elementsshieldwall.checks.Economy;
import com.tac5studios.elementsshieldwall.checks.Items;
import com.tac5studios.elementsshieldwall.checks.Mining;
import com.tac5studios.elementsshieldwall.checks.Movement;
import com.tac5studios.elementsshieldwall.checks.Packets;
import com.tac5studios.elementsshieldwall.checks.World;
import com.tac5studios.elementsshieldwall.cmd.Commands;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.config.Features;
import com.tac5studios.elementsshieldwall.config.Msg;
import com.tac5studios.elementsshieldwall.data.PData;
import com.tac5studios.elementsshieldwall.data.PlayersDb;
import com.tac5studios.elementsshieldwall.data.Record;
import com.tac5studios.elementsshieldwall.data.Records;
import com.tac5studios.elementsshieldwall.join.JoinChecks;
import com.tac5studios.elementsshieldwall.join.Login;
import com.tac5studios.elementsshieldwall.join.Lookup;
import com.tac5studios.elementsshieldwall.join.SignProbe;
import com.tac5studios.elementsshieldwall.join.Vpn;
import com.tac5studios.elementsshieldwall.perm.Perm;
import com.tac5studios.elementsshieldwall.util.Gear;
import com.tac5studios.elementsshieldwall.util.Safe;
import com.tac5studios.elementsshieldwall.util.Text;
import com.tac5studios.elementsshieldwall.web.RecordsWeb;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.CommandEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingUseTotemEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkWatchEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.server.permission.events.PermissionGatherEvent;

import java.time.LocalDate;
import java.util.List;

/** Every NeoForge event ShieldWall listens to, and the per-tick work. */
public final class Events {

    private static MinecraftServer server;
    private static int tick;
    private static String lastRetention = "";

    private Events() {}

    public static void register() {
        on(ServerStartingEvent.class, "server start", Events::starting);
        on(ServerStoppingEvent.class, "server stop", Events::stopping);
        on(PermissionGatherEvent.Nodes.class, "permission nodes", Perm::onGatherNodes);
        on(RegisterCommandsEvent.class, "commands", e -> Commands.register(e.getDispatcher()));
        on(ServerTickEvent.Post.class, "tick", Events::tick);
        on(PlayerEvent.PlayerLoggedInEvent.class, "join", Events::login);
        on(PlayerEvent.PlayerLoggedOutEvent.class, "leave", Events::logout);
        on(PlayerEvent.PlayerRespawnEvent.class, "respawn", e -> grace(e.getEntity()));
        on(PlayerEvent.PlayerChangedDimensionEvent.class, "dimension", e -> grace(e.getEntity()));
        on(LivingIncomingDamageEvent.class, "damage", Events::damage);
        on(LivingUseTotemEvent.class, "totem", e -> {
            if (e.getEntity() instanceof ServerPlayer p) Combat.onTotemUsed(p);
        });
        on(BlockEvent.BreakEvent.class, "block break", Events::breakBlock);
        on(ExplosionEvent.Detonate.class, "explosion", e -> {
            if (e.getLevel() instanceof ServerLevel l) Mining.onExplosion(l, e.getAffectedBlocks());
        });
        on(ChunkWatchEvent.Sent.class, "chunk sent", e -> Mining.onChunkSent(e.getPlayer(), e.getLevel(), e.getPos()));
        on(ChunkWatchEvent.UnWatch.class, "chunk unwatch", e -> Mining.onChunkUnwatch(e.getPlayer(), e.getPos()));
        on(ItemEntityPickupEvent.Pre.class, "pickup", Events::pickup);
        on(PlayerContainerEvent.Open.class, "container open", e -> {
            if (e.getEntity() instanceof ServerPlayer p) Items.onContainerOpen(p);
        });
        on(ServerChatEvent.class, "chat", Events::chat);
        on(CommandEvent.class, "command", Events::command);
    }

    private static <E extends net.neoforged.bus.api.Event> void on(Class<E> type, String what, java.util.function.Consumer<E> handler) {
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.NORMAL, false, type, e -> Safe.run(what, () -> handler.accept(e)));
    }

    // =====================================================================
    // server
    // =====================================================================

    private static void starting(ServerStartingEvent e) {
        server = e.getServer();
        Features.load();
        List<String> bad = Cfg.loadAll();
        if (!bad.isEmpty()) ElementsShieldWall.LOGGER.warn("[ShieldWall] Couldn't read {}: built-in defaults used", bad);
        Io.start();
        Records.load();
        PlayersDb.load();
        Lookup.load();
        Items.load();
        reloadParts();
        Alerts.server(server);
        Punish.server(server);
        Packets.server(server);
        JoinChecks.server(server);
        SignProbe.server(server);
        Login.server(server);
        Logs.startSession();
        Vpn.start(true);
        Economy.hook();
        retention();
        ElementsShieldWall.LOGGER.info("[ShieldWall] Running{}", Features.on("enabled") ? "" : " with everything switched off (features.toml)");
    }

    /** Everything that reloads with /shieldwall reload (not the features.toml switches). */
    public static List<String> reload() {
        List<String> bad = Cfg.loadAll();
        reloadParts();
        Vpn.start(false);
        Features.guard();
        return bad;
    }

    private static void reloadParts() {
        Movement.reload();
        Items.reload();
        Gear.load();
    }

    private static void stopping(ServerStoppingEvent e) {
        Learn.finish();
        RecordsWeb.stop();
        PlayersDb.saveIfDirty();
        Items.save();
        Logs.session("Server stopping");
        Io.stop();
        PData.clearAll();
        server = null;
    }

    private static void retention() {
        String today = LocalDate.now().toString();
        if (today.equals(lastRetention)) return;
        lastRetention = today;
        Logs.retention();
        PlayersDb.prune();
    }

    // =====================================================================
    // ticks
    // =====================================================================

    private static void tick(ServerTickEvent.Post e) {
        if (server == null) return;
        Budget.tickStart();
        Lag.tick();
        if (!Features.on("enabled")) return;
        tick++;
        long t0 = Budget.start();
        boolean second = tick % 20 == 0;
        for (PData d : PData.online()) {
            ServerPlayer p = d.player;
            if (p == null) continue;
            Safe.run("player tick", () -> playerTick(d, p, second));
        }
        Budget.end("players", t0);
        long t1 = Budget.start();
        Safe.run("anti-esp", () -> AntiEsp.tick(server));
        Budget.end("anti_esp", t1);
        Safe.run("alerts", Alerts::tick);
        Safe.run("vpn", Vpn::tick);
        if (tick % 1200 == 0) Safe.run("minute", Events::minute);
    }

    private static void minute() {
        PlayersDb.saveIfDirty();
        Punish.minute();
        Items.minute();
        Login.minute();
        PData.pruneKept(Cfg.gi("vl_keep_minutes", 30) * 60_000L);
        Budget.resetProfile();
        Learn.on();
        retention();
    }

    private static void playerTick(PData d, ServerPlayer p, boolean second) {
        d.ticks++;
        d.hist.push(p, d.ticks);
        com.tac5studios.elementsshieldwall.net.Transactions.tick(d);
        SignProbe.tick(d);
        JoinChecks.tick(d);
        if (second) {
            Flags.decay(d);
            Packets.second(d);
            Behaviour.second(d);
            Behaviour.macroSample(d);
            World.rememberSpot(d);
            Punish.guardReminder(d);
        }
    }

    // =====================================================================
    // players
    // =====================================================================

    private static void login(PlayerEvent.PlayerLoggedInEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        PData d = PData.join(p);
        d.graceUntil = Cfg.gi("join_grace_ticks", 40);
        String name = p.getGameProfile().getName();
        String shown = Text.strip(p.getDisplayName().getString());
        Record r = Records.get(p.getUUID());
        if (r != null) {
            Records.names(p.getUUID(), name, shown.equalsIgnoreCase(name) ? "" : shown);
            if (r.jail != null) Punish.applyJail(p, r);
        }
        Logs.session("JOIN " + name + " (" + p.getUUID() + ") ping=" + p.connection.latency());
        if (!Features.on("enabled")) return;
        Login.onJoin(p);
        JoinChecks.onJoin(p);
        Items.onJoin(p);
    }

    private static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        PData d = PData.get(p);
        if (d != null) {
            Behaviour.onLeave(d);
            long since = System.currentTimeMillis() - d.lastFlag;
            if (d.lastFlag > 0 && since < Cfg.gi("relog_flag_seconds", 60) * 1000L) {
                Logs.session("RELOG-WHILE-FLAGGED " + d.name + " left " + since / 1000 + "s after a flag");
            }
            Logs.session("LEAVE " + d.name + " reason=" + d.extra.getOrDefault("quitReason", "?"));
            if (d.spectating != null) Punish.endSpectate(d);
        }
        PData.leave(p.getUUID());
        Mining.forget(p.getUUID());
        AntiEsp.forget(p.getUUID());
        JoinChecks.forget(p.connection.getConnection());
    }

    private static void grace(Player pl) {
        if (!(pl instanceof ServerPlayer p)) return;
        PData d = PData.get(p);
        if (d == null) return;
        d.graceUntil = d.ticks + Cfg.gi("join_grace_ticks", 40);
        d.move.init = false;
    }

    private static void damage(LivingIncomingDamageEvent e) {
        if (!Features.on("combat_log")) return;
        Entity src = e.getSource().getEntity();
        if (e.getEntity() instanceof ServerPlayer target) {
            if (src instanceof ServerPlayer attacker && attacker != target) {
                Behaviour.tag(target);
                Behaviour.tag(attacker);
            } else if (src != null && Cfg.CHECKS.bool("combat_log.mobs_tag", false)) {
                Behaviour.tag(target);
            }
        }
    }

    private static void breakBlock(BlockEvent.BreakEvent e) {
        if (e.getPlayer() instanceof ServerPlayer p && e.getLevel() instanceof ServerLevel l) Mining.onBreak(p, l, e.getPos(), e.getState());
        else if (e.getLevel() instanceof ServerLevel l) Mining.revealAround(l, e.getPos());
    }

    private static void pickup(ItemEntityPickupEvent.Pre e) {
        if (!(e.getPlayer() instanceof ServerPlayer p)) return;
        var st = e.getItemEntity().getItem();
        PData d = PData.get(p);
        if (d != null && (d.jailed || d.frozen || d.guardLocked)) {
            e.setCanPickup(TriState.FALSE);
            return;
        }
        Items.onPickup(p, st);
        if (st.isEmpty()) e.setCanPickup(TriState.FALSE);
    }

    private static void chat(ServerChatEvent e) {
        ServerPlayer p = e.getPlayer();
        PData d = PData.get(p);
        if (d == null) return;
        if (d.guardLocked) {
            e.setCanceled(true);
            p.sendSystemMessage(Msg.get("guard.locked", "&6&lShieldWall &7» &eNew location. Verify with &f/shieldwall verify <pin>&e before you can play."));
            return;
        }
        if (d.jailed) {
            e.setCanceled(true);
            Component line = Text.color(Msg.raw("punish.jail_chat", "&8[&cHeld&8] &f{player}&7: {message}", "player", d.name, "message", e.getRawText()));
            p.sendSystemMessage(line);
            server.sendSystemMessage(line);
            for (ServerPlayer o : server.getPlayerList().getPlayers()) if (o != p && Perm.isAdmin(o)) o.sendSystemMessage(line);
        }
    }

    private static void command(CommandEvent e) {
        ServerPlayer p = e.getParseResults().getContext().getSource().getPlayer();
        if (p == null) return;
        PData d = PData.get(p);
        if (d == null || !(d.jailed || d.frozen || d.guardLocked)) return;
        String cmd = e.getParseResults().getReader().getString();
        if (cmd.startsWith("/")) cmd = cmd.substring(1);
        if (cmd.startsWith("shieldwall verify") || Perm.isAdmin(p) && !d.guardLocked) return;
        e.setCanceled(true);
        p.sendSystemMessage(Msg.get("punish.no_commands", "&cYou can't use commands right now."));
    }

    public static MinecraftServer server() {
        return server;
    }
}
