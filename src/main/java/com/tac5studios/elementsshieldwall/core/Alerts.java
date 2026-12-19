package com.tac5studios.elementsshieldwall.core;

import com.google.gson.JsonObject;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.config.Features;
import com.tac5studios.elementsshieldwall.config.Msg;
import com.tac5studios.elementsshieldwall.data.PData;
import com.tac5studios.elementsshieldwall.perm.Perm;
import com.tac5studios.elementsshieldwall.util.Text;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;

/** Staff alerts in chat (click to teleport), grouped per player and check, plus the optional Discord webhook. */
public final class Alerts {

    /** Discord's webhook address. Only the webhook id and token come from alerts.toml. */
    private static final String DISCORD = "https://discord.com/api/webhooks/";
    private static final Deque<String> DISCORD_QUEUE = new ArrayDeque<>();
    private static long discordNext;
    private static MinecraftServer server;

    private Alerts() {}

    public static void server(MinecraftServer s) {
        server = s;
    }

    /** A check alert, grouped by alert_cooldown_seconds. */
    public static void flag(PData d, String check, int level, int count, String detail, int ping, boolean lag) {
        if (!Features.on("alerts")) return;
        int idx = checkIndex(check);
        long now = System.currentTimeMillis();
        long cd = Cfg.ALERTS.num("alert_cooldown_seconds", 5) * 1000L;
        if (idx >= 0) {
            if (now - d.lastAlert[idx] < cd) {
                d.suppressed[idx]++;
                return;
            }
            d.lastAlert[idx] = now;
        }
        int more = idx >= 0 ? d.suppressed[idx] : 0;
        if (idx >= 0) d.suppressed[idx] = 0;
        String text = Msg.raw("alerts.flag", "&8[&bShieldWall&8] &f{player} &7failed &c{check} &7L{level} &8x{count}{more} &7{detail} &8| &7ping {ping}ms{lag}",
                "player", d.name, "check", check, "level", level, "count", count, "more", more > 0 ? " (+" + more + ")" : "",
                "detail", detail, "ping", ping, "lag", lag ? " &e(server lag)" : "");
        staff(clickable(text, d.name), d.name);
        discord(level, Text.strip(text));
    }

    /** A plain staff alert (join checks, punishments, guard). */
    public static void staff(String text, String player) {
        staff(clickable(Msg.raw("alerts.prefix", "&8[&bShieldWall&8] ") + text, player), player);
        discord(5, Text.strip(text));
    }

    /** Alerts only shown in game (no Discord). */
    public static void staffQuiet(String text, String player) {
        staff(clickable(Msg.raw("alerts.prefix", "&8[&bShieldWall&8] ") + text, player), player);
    }

    private static MutableComponent clickable(String text, String player) {
        MutableComponent c = Text.color(text);
        if (player == null) return c;
        return c.withStyle(s -> s.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/shieldwall tp " + player))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Click to teleport to " + player))));
    }

    private static void staff(Component c, String player) {
        if (server == null) return;
        server.sendSystemMessage(c);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            PData pd = PData.get(p);
            if (pd != null && !pd.alertsOn) continue;
            if (Perm.has(p, Perm.ALERTS)) p.sendSystemMessage(c);
        }
    }

    private static int checkIndex(String check) {
        com.tac5studios.elementsshieldwall.check.Check c = com.tac5studios.elementsshieldwall.check.Check.byId(check);
        return c == null ? -1 : c.ordinal();
    }

    // ---------- Discord ----------

    public static void discord(int level, String text) {
        if (!Features.on("discord")) return;
        String id = Cfg.ALERTS.str("discord.webhook_id", "").trim();
        String token = Cfg.ALERTS.str("discord.webhook_token", "").trim();
        if (id.isEmpty() || token.isEmpty() || !id.matches("\\d+") || !token.matches("[A-Za-z0-9_-]+")) return;
        if (level < Cfg.ALERTS.num("discord.min_level", 3)) return;
        synchronized (DISCORD_QUEUE) {
            if (DISCORD_QUEUE.size() > 50) return;
            DISCORD_QUEUE.add(text);
        }
    }

    /** Called every tick: at most one Discord post every 2 seconds. */
    public static void tick() {
        String text;
        synchronized (DISCORD_QUEUE) {
            if (DISCORD_QUEUE.isEmpty() || System.currentTimeMillis() < discordNext) return;
            text = DISCORD_QUEUE.poll();
        }
        discordNext = System.currentTimeMillis() + 2000;
        String id = Cfg.ALERTS.str("discord.webhook_id", "").trim();
        String token = Cfg.ALERTS.str("discord.webhook_token", "").trim();
        JsonObject o = new JsonObject();
        o.addProperty("content", text.length() > 1900 ? text.substring(0, 1900) : text);
        o.addProperty("username", Cfg.ALERTS.str("discord.name", "ShieldWall"));
        JsonObject mentions = new JsonObject();
        mentions.add("parse", new com.google.gson.JsonArray());
        o.add("allowed_mentions", mentions);
        HttpRequest req = HttpRequest.newBuilder(URI.create(DISCORD + id + "/" + token)).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json").header("User-Agent", Io.userAgent())
                .POST(HttpRequest.BodyPublishers.ofString(o.toString())).build();
        Io.web(() -> {
            try {
                Io.HTTP.send(req, HttpResponse.BodyHandlers.discarding());
            } catch (Exception ignored) {
            }
        });
    }
}
