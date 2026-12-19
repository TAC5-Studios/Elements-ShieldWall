package com.tac5studios.elementsshieldwall.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.tac5studios.elementsshieldwall.ElementsShieldWall;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.config.Features;
import com.tac5studios.elementsshieldwall.data.Json;
import com.tac5studios.elementsshieldwall.data.PData;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * logs/shieldwall/: daily flag log, punishments.log, one session log per server start, evidence files.
 * Every write happens on the IO thread.
 */
@SuppressWarnings("resource") // Level is only read, never owned
public final class Logs {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static Path session;

    private Logs() {}

    public static Path dir() {
        return FMLPaths.GAMEDIR.get().resolve("logs").resolve("shieldwall");
    }

    public static void startSession() {
        session = dir().resolve("sessions").resolve(LocalDateTime.now().format(STAMP) + ".log");
        append(session, "# ShieldWall session started " + LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
    }

    public static Path session() {
        return session;
    }

    private static String now() {
        return LocalTime() + " ";
    }

    private static String LocalTime() {
        return LocalDateTime.now().format(TIME);
    }

    public static void flag(PData d, String check, int level, String detail, int ping, boolean lag) {
        String line = now() + d.name + " (" + d.id + ") " + check + " L" + level + " " + detail + " ping=" + ping
                + (lag ? " [server lag]" : "");
        append(dir().resolve(LocalDate.now().format(DAY) + ".log"), line);
        if (session != null) append(session, "FLAG " + line);
    }

    public static void event(String text) {
        String line = now() + text;
        append(dir().resolve(LocalDate.now().format(DAY) + ".log"), line);
        if (session != null) append(session, line);
    }

    public static void session(String text) {
        if (session != null) append(session, now() + text);
    }

    public static void punishment(String text) {
        append(dir().resolve("punishments.log"), LocalDate.now().format(DAY) + " " + now() + text);
    }

    private static void append(Path p, String line) {
        Io.file(() -> {
            try {
                Files.createDirectories(p.getParent());
                Files.writeString(p, line + System.lineSeparator(), StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                        StandardOpenOption.APPEND);
            } catch (IOException e) {
                ElementsShieldWall.LOGGER.warn("[ShieldWall] Could not write {}: {}", p, e.toString());
            }
        });
    }

    /** Save the player's last 40 ticks. Returns the file name (relative to evidence/). */
    public static String evidence(PData d, String check, String detail) {
        if (!Features.on("evidence")) return "";
        ServerPlayer p = d.player;
        JsonObject o = new JsonObject();
        o.addProperty("player", d.name);
        o.addProperty("check", check);
        o.addProperty("detail", detail);
        o.addProperty("time", LocalDateTime.now().toString());
        o.addProperty("ping", ping(d));
        if (p != null) {
            o.addProperty("held", BuiltInRegistries.ITEM.getKey(p.getMainHandItem().getItem()).toString());
            o.addProperty("offhand", BuiltInRegistries.ITEM.getKey(p.getOffhandItem().getItem()).toString());
            o.addProperty("dimension", p.level().dimension().location().toString());
            o.addProperty("gamemode", p.gameMode.getGameModeForPlayer().getName());
            JsonArray fx = new JsonArray();
            for (MobEffectInstance e : p.getActiveEffects()) fx.add(e.getEffect().getRegisteredName() + " " + (e.getAmplifier() + 1));
            o.add("effects", fx);
            o.addProperty("velocity", p.getDeltaMovement().toString());
        }
        JsonArray ticks = new JsonArray();
        PData.Hist h = d.hist;
        for (int i = h.size() - 1; i >= 0; i--) {
            int k = h.at(i);
            JsonObject t = new JsonObject();
            t.addProperty("tick", h.tick[k]);
            t.addProperty("x", round(h.x[k]));
            t.addProperty("y", round(h.y[k]));
            t.addProperty("z", round(h.z[k]));
            t.addProperty("yaw", round(h.yaw[k]));
            t.addProperty("pitch", round(h.pitch[k]));
            t.addProperty("ground", h.ground[k]);
            ticks.add(t);
        }
        o.add("ticks", ticks);
        String day = LocalDate.now().format(DAY);
        String file = day + "/" + d.name + "-" + check + "-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH-mm-ss-SSS")) + ".json";
        Path p2 = dir().resolve("evidence").resolve(file);
        String text = Json.GSON.toJson(o);
        Io.file(() -> {
            try {
                Files.createDirectories(p2.getParent());
                Files.writeString(p2, text, StandardCharsets.UTF_8);
            } catch (IOException e) {
                ElementsShieldWall.LOGGER.warn("[ShieldWall] Could not write evidence: {}", e.toString());
            }
        });
        return file;
    }

    private static double round(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }

    public static int ping(PData d) {
        if (d.trans.rtt >= 0) return (int) d.trans.rtt;
        return d.player == null ? 0 : d.player.connection.latency();
    }

    /** Delete files past retention (punishments.log keeps its own, longer limit by line date). */
    public static void retention() {
        int days = Cfg.LOGS.num("retention_days", 30);
        int punishDays = Cfg.LOGS.num("punish_retention_days", 365);
        Io.file(() -> {
            long cut = System.currentTimeMillis() - days * 86_400_000L;
            Path root = dir();
            if (!Files.isDirectory(root)) return;
            try (Stream<Path> s = Files.walk(root)) {
                List<Path> all = new ArrayList<>(s.toList());
                all.sort(Comparator.reverseOrder());
                for (Path p : all) {
                    if (p.equals(root) || p.getFileName().toString().equals("punishments.log")) continue;
                    if (p.equals(session)) continue;
                    try {
                        if (Files.isDirectory(p)) {
                            try (Stream<Path> in = Files.list(p)) {
                                if (in.findAny().isEmpty() && !p.getParent().equals(root)) Files.delete(p);
                            }
                        } else if (Files.getLastModifiedTime(p).toMillis() < cut) {
                            Files.delete(p);
                        }
                    } catch (IOException ignored) {
                    }
                }
            } catch (IOException ignored) {
            }
            Path pl = root.resolve("punishments.log");
            if (Files.exists(pl)) {
                try {
                    String keepFrom = LocalDate.now().minusDays(punishDays).format(DAY);
                    List<String> lines = Files.readAllLines(pl, StandardCharsets.UTF_8);
                    List<String> kept = lines.stream().filter(l -> l.length() < 10 || l.substring(0, 10).compareTo(keepFrom) >= 0).toList();
                    if (kept.size() != lines.size()) Files.write(pl, kept, StandardCharsets.UTF_8);
                } catch (IOException ignored) {
                }
            }
        });
    }

    /** Read lines of a log file (on the calling thread; used by commands for small files). */
    public static List<String> read(Path p) {
        try {
            return Files.exists(p) ? Files.readAllLines(p, StandardCharsets.UTF_8) : List.of();
        } catch (IOException e) {
            return List.of();
        }
    }
}
