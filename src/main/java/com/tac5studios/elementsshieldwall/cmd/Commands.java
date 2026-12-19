package com.tac5studios.elementsshieldwall.cmd;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.tac5studios.elementsshieldwall.check.Check;
import com.tac5studios.elementsshieldwall.checks.Mining;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.config.Features;
import com.tac5studios.elementsshieldwall.core.Budget;
import com.tac5studios.elementsshieldwall.core.Events;
import com.tac5studios.elementsshieldwall.core.Flags;
import com.tac5studios.elementsshieldwall.core.Lag;
import com.tac5studios.elementsshieldwall.core.Learn;
import com.tac5studios.elementsshieldwall.core.Logs;
import com.tac5studios.elementsshieldwall.core.Punish;
import com.tac5studios.elementsshieldwall.data.PData;
import com.tac5studios.elementsshieldwall.data.PlayersDb;
import com.tac5studios.elementsshieldwall.data.Record;
import com.tac5studios.elementsshieldwall.data.Records;
import com.tac5studios.elementsshieldwall.join.Alts;
import com.tac5studios.elementsshieldwall.join.JoinChecks;
import com.tac5studios.elementsshieldwall.join.Login;
import com.tac5studios.elementsshieldwall.join.Lookup;
import com.tac5studios.elementsshieldwall.join.Vpn;
import com.tac5studios.elementsshieldwall.net.Transactions;
import com.tac5studios.elementsshieldwall.perm.Perm;
import com.tac5studios.elementsshieldwall.util.Text;
import com.tac5studios.elementsshieldwall.web.RecordsWeb;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/** /shieldwall and every subcommand. Staff tools are OP 3 and OP 4 only. */
public final class Commands {

    private static final SimpleDateFormat WHEN = new SimpleDateFormat("yyyy-MM-dd HH:mm");

    private Commands() {}

    private static LiteralArgumentBuilder<CommandSourceStack> lit(String n) {
        return net.minecraft.commands.Commands.literal(n);
    }

    private static <T> RequiredArgumentBuilder<CommandSourceStack, T> arg(String n, com.mojang.brigadier.arguments.ArgumentType<T> t) {
        return net.minecraft.commands.Commands.argument(n, t);
    }

    private static final SuggestionProvider<CommandSourceStack> KNOWN = (c, b) -> {
        Set<String> names = new HashSet<>();
        for (ServerPlayer p : c.getSource().getServer().getPlayerList().getPlayers()) names.add(p.getGameProfile().getName());
        for (Record r : Records.all()) if (r.name != null) names.add(r.name);
        return SharedSuggestionProvider.suggest(names, b);
    };

    private static final SuggestionProvider<CommandSourceStack> CHECKS = (c, b) -> {
        List<String> ids = new ArrayList<>();
        for (Check ch : Check.values()) ids.add(ch.id());
        return SharedSuggestionProvider.suggest(ids, b);
    };

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        var root = lit("shieldwall");
        root.then(lit("alerts").requires(s -> Perm.has(s, Perm.ALERTS)).executes(Commands::alerts));
        root.then(lit("tp").requires(s -> Perm.has(s, Perm.ALERTS) && s.getPlayer() != null)
                .then(arg("player", EntityArgument.player()).executes(Commands::tp)));
        root.then(lit("status").requires(s -> Perm.has(s, Perm.STATUS)).then(arg("player", EntityArgument.player()).executes(Commands::status)));
        root.then(lit("history").requires(s -> Perm.has(s, Perm.STATUS)).then(arg("player", StringArgumentType.word()).suggests(KNOWN).executes(Commands::history)));
        root.then(lit("record").requires(s -> Perm.has(s, Perm.RECORDS)).then(arg("player", StringArgumentType.word()).suggests(KNOWN).executes(Commands::history)));
        root.then(lit("mods").requires(s -> Perm.has(s, Perm.MODS)).then(arg("player", EntityArgument.player()).executes(Commands::mods)));
        root.then(lit("freeze").requires(s -> Perm.has(s, Perm.FREEZE)).then(arg("player", EntityArgument.player()).executes(Commands::freeze)));
        root.then(lit("spectate").requires(s -> Perm.has(s, Perm.SPECTATE) && s.getPlayer() != null)
                .executes(c -> spectate(c, null))
                .then(arg("player", EntityArgument.player()).executes(c -> spectate(c, EntityArgument.getPlayer(c, "player")))));
        root.then(lit("top").requires(s -> Perm.has(s, Perm.STATUS)).executes(Commands::top));
        root.then(lit("evidence").requires(s -> Perm.has(s, Perm.STATUS))
                .then(arg("player", StringArgumentType.word()).suggests(KNOWN).executes(c -> evidence(c, null))
                        .then(arg("file", StringArgumentType.greedyString()).executes(c -> evidence(c, StringArgumentType.getString(c, "file"))))));
        root.then(lit("session").requires(s -> Perm.has(s, Perm.STATUS))
                .then(arg("player", StringArgumentType.word()).suggests(KNOWN).executes(c -> session(c, null))
                        .then(arg("start", StringArgumentType.word()).executes(c -> session(c, StringArgumentType.getString(c, "start"))))));
        root.then(lit("alts").requires(s -> Perm.has(s, Perm.ALTS)).then(arg("player", StringArgumentType.word()).suggests(KNOWN).executes(Commands::alts)));
        root.then(lit("fingerprint").requires(s -> Perm.has(s, Perm.ALTS)).then(arg("player", StringArgumentType.word()).suggests(KNOWN).executes(Commands::fingerprint)));
        root.then(lit("exempt").requires(s -> Perm.has(s, Perm.EXEMPT))
                .then(arg("player", EntityArgument.player()).then(arg("minutes", IntegerArgumentType.integer(1, 1440))
                        .executes(c -> exempt(c, null))
                        .then(arg("check", StringArgumentType.word()).suggests(CHECKS).executes(c -> exempt(c, StringArgumentType.getString(c, "check")))))));
        root.then(lit("review").requires(s -> Perm.has(s, Perm.REVIEW))
                .then(lit("list").executes(Commands::reviewList))
                .then(lit("allow").then(arg("namespace", StringArgumentType.word()).executes(c -> review(c, "allowed"))))
                .then(lit("deny").then(arg("namespace", StringArgumentType.word()).executes(c -> review(c, "denied"))))
                .then(lit("forget").then(arg("namespace", StringArgumentType.word()).executes(Commands::reviewForget)))
                .then(lit("map").then(arg("namespace", StringArgumentType.word()).then(arg("project", StringArgumentType.word()).executes(Commands::reviewMap)))));
        root.then(lit("recheck").requires(s -> Perm.has(s, Perm.REVIEW)).then(arg("player", EntityArgument.player()).executes(Commands::recheck)));
        root.then(lit("allowpack").requires(s -> Perm.has(s, Perm.REVIEW)).then(arg("folder", StringArgumentType.greedyString()).executes(Commands::allowpack)));
        root.then(lit("punishlog").requires(s -> Perm.has(s, Perm.PUNISH)).executes(c -> punishlog(c, null))
                .then(arg("player", StringArgumentType.word()).suggests(KNOWN).executes(c -> punishlog(c, StringArgumentType.getString(c, "player")))));
        root.then(lit("banwave").requires(s -> Perm.has(s, Perm.PUNISH))
                .then(lit("list").executes(Commands::waveList))
                .then(lit("run").executes(c -> {
                    int n = Punish.runWave(c.getSource().getTextName());
                    ok(c, "&7Ban wave run: &f" + n + " &7players.");
                    return n;
                }))
                .then(lit("clear").executes(c -> {
                    Punish.clearWave();
                    ok(c, "&7Ban wave queue cleared.");
                    return 1;
                })));
        root.then(lit("case").requires(s -> Perm.has(s, Perm.PUNISH))
                .executes(Commands::cases)
                .then(arg("player", StringArgumentType.word()).suggests(KNOWN).executes(Commands::caseShow)
                        .then(lit("ban").executes(c -> caseDecide(c, true)))
                        .then(lit("release").executes(c -> caseDecide(c, false)))));
        root.then(lit("pardon").requires(s -> Perm.has(s, Perm.RECORDS))
                .then(arg("player", StringArgumentType.word()).suggests(KNOWN).executes(c -> pardon(c, 0))
                        .then(arg("level", IntegerArgumentType.integer(1, 4)).executes(c -> pardon(c, IntegerArgumentType.getInteger(c, "level"))))));
        root.then(lit("clear").requires(s -> Perm.has(s, Perm.RECORDS))
                .then(arg("player", StringArgumentType.word()).suggests(KNOWN).executes(Commands::clear)));
        root.then(lit("web").requires(s -> Perm.has(s, Perm.WEB)).executes(c -> RecordsWeb.open(c.getSource())));
        root.then(lit("learn").requires(s -> Perm.has(s, Perm.ADMIN))
                .then(lit("stop").executes(c -> {
                    if (!Learn.on()) return fail(c, "&7Learning mode isn't running.");
                    Learn.finish();
                    ok(c, "&7Learning mode stopped.");
                    return 1;
                }))
                .then(arg("minutes", IntegerArgumentType.integer(1, 240)).executes(Commands::learn)));
        root.then(lit("reload").requires(s -> Perm.has(s, Perm.ADMIN)).executes(Commands::reload));
        root.then(lit("profile").requires(s -> Perm.has(s, Perm.ADMIN)).executes(Commands::profile));
        root.then(lit("verify").requires(s -> s.getPlayer() != null).then(arg("pin", StringArgumentType.word()).executes(Commands::verify)));
        root.then(lit("pin").requires(s -> s.getPlayer() == null ? s.hasPermission(4) : Perm.has(s, Perm.PIN))
                .then(lit("set").then(arg("player", StringArgumentType.word()).suggests(KNOWN).executes(c -> pin(c, null))
                        .then(arg("pin", StringArgumentType.word()).executes(c -> pin(c, StringArgumentType.getString(c, "pin")))))));
        d.register(root);
    }

    // =====================================================================
    // helpers
    // =====================================================================

    private static void ok(CommandContext<CommandSourceStack> c, String text) {
        c.getSource().sendSuccess(() -> Text.color(text), false);
    }

    private static int fail(CommandContext<CommandSourceStack> c, String text) {
        c.getSource().sendFailure(Text.color(text));
        return 0;
    }

    private static UUID resolve(CommandContext<CommandSourceStack> c, String name) {
        ServerPlayer p = c.getSource().getServer().getPlayerList().getPlayerByName(name);
        if (p != null) return p.getUUID();
        Record r = Records.byName(name);
        if (r != null) return UUID.fromString(r.uuid);
        return PlayersDb.byName(name);
    }

    private static String nameOf(UUID id) {
        Record r = Records.get(id);
        if (r != null && r.name != null) return r.name;
        return Alts.name(id);
    }

    private static MutableComponent click(String text, String command, String hover) {
        return Text.color(text).withStyle(s -> s.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(hover))));
    }

    // =====================================================================
    // staff tools
    // =====================================================================

    private static int alerts(CommandContext<CommandSourceStack> c) {
        ServerPlayer p = c.getSource().getPlayer();
        if (p == null) return fail(c, "&cOnly players can toggle alerts.");
        PData d = PData.get(p);
        if (d == null) return 0;
        d.alertsOn = !d.alertsOn;
        ok(c, d.alertsOn ? "&aShieldWall alerts on." : "&7ShieldWall alerts off.");
        return 1;
    }

    private static int tp(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer t = EntityArgument.getPlayer(c, "player");
        ServerPlayer p = c.getSource().getPlayerOrException();
        p.teleportTo(t.serverLevel(), t.getX(), t.getY(), t.getZ(), p.getYRot(), p.getXRot());
        return 1;
    }

    private static int status(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer t = EntityArgument.getPlayer(c, "player");
        PData d = PData.get(t);
        if (d == null) return fail(c, "&cNo data for that player.");
        ok(c, "&b&lShieldWall &7» &f" + d.name + " &8| &7ping " + Logs.ping(d) + " ms (keep-alive " + t.connection.latency() + ") &8| &7total VL &f"
                + Text.round(d.totalVl(), 1) + (d.jailed ? " &c[held]" : "") + (d.frozen ? " &b[frozen]" : "") + (d.guardLocked ? " &e[guard]" : ""));
        List<Check> top = new ArrayList<>(List.of(Check.values()));
        top.sort(Comparator.comparingDouble((Check k) -> -d.vl[k.ordinal()]));
        StringBuilder b = new StringBuilder();
        for (Check k : top) {
            if (d.vl[k.ordinal()] < 0.05) break;
            b.append("&f").append(k.display()).append(" &7").append(Text.round(d.vl[k.ordinal()], 1)).append("  ");
        }
        ok(c, b.isEmpty() ? "&7No violations." : b.toString());
        Record r = Records.get(t.getUUID());
        if (r != null) {
            StringBuilder s = new StringBuilder("&7Strikes: ");
            for (var e : r.levels.entrySet()) s.append("&fL").append(e.getKey()).append(" &7").append(e.getValue().strikes).append("/3  ");
            ok(c, s.toString());
        }
        return 1;
    }

    private static int history(CommandContext<CommandSourceStack> c) {
        String name = StringArgumentType.getString(c, "player");
        UUID id = resolve(c, name);
        Record r = id == null ? null : Records.get(id);
        if (r == null) return fail(c, "&7No record for " + name + ".");
        ok(c, "&b&lShieldWall &7» &fRecord of " + r.name + (r.nickname.isEmpty() ? "" : " (" + r.nickname + ")") + (r.permBanned ? " &4[banned]" : "")
                + (r.jail != null ? " &c[held for review]" : ""));
        for (var e : r.levels.entrySet()) {
            Record.Level l = e.getValue();
            ok(c, "&7 L" + e.getKey() + ": &f" + l.strikes + " strikes&7, ban ladder step " + (l.ladder < 0 ? "-" : String.valueOf(l.ladder + 1)));
        }
        int from = Math.max(0, r.history.size() - 15);
        for (int i = from; i < r.history.size(); i++) {
            Record.Infraction f = r.history.get(i);
            ok(c, "&8" + WHEN.format(new Date(f.time)) + " &7L" + f.level + (f.strike > 0 ? " s" + f.strike : "") + " &f" + f.check + " &7→ &e" + f.action
                    + (f.pardoned ? " &a(pardoned)" : "") + " &8" + (f.detail == null ? "" : f.detail));
        }
        if (r.history.isEmpty()) ok(c, "&7No infractions.");
        return 1;
    }

    private static int mods(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer t = EntityArgument.getPlayer(c, "player");
        PData d = PData.get(t);
        PlayersDb.Entry e = PlayersDb.get(t.getUUID());
        if (d == null) return 0;
        ok(c, "&b&lShieldWall &7» &f" + d.name + " &7brand &f" + (d.brand.isEmpty() ? "(none)" : d.brand) + " &7| " + d.channels.size() + " channels");
        if (e != null && !e.extraChannels.isEmpty()) ok(c, "&7Not on the server: &f" + String.join(", ", e.extraChannels));
        else ok(c, "&7Every channel matches the server's mods.");
        return 1;
    }

    private static int freeze(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer t = EntityArgument.getPlayer(c, "player");
        PData d = PData.get(t);
        if (d == null) return 0;
        d.frozen = !d.frozen;
        if (d.frozen) {
            d.extra.put("freezeAt", t.position());
            t.sendSystemMessage(Text.color(Cfg.PUNISH.str("freeze_message", "&b&lShieldWall &7» &bYou are frozen while staff check something.")));
        } else {
            t.sendSystemMessage(Text.color(Cfg.PUNISH.str("unfreeze_message", "&b&lShieldWall &7» &aYou can move again.")));
        }
        Logs.event(c.getSource().getTextName() + (d.frozen ? " froze " : " unfroze ") + d.name);
        ok(c, (d.frozen ? "&bFroze " : "&aUnfroze ") + d.name + ".");
        return 1;
    }

    private static int spectate(CommandContext<CommandSourceStack> c, ServerPlayer target) {
        ServerPlayer p = c.getSource().getPlayer();
        PData d = PData.get(p);
        if (d == null) return 0;
        if (target == null || target.getUUID().equals(d.spectating)) {
            if (d.spectating == null) return fail(c, "&7You aren't spectating anyone.");
            Punish.endSpectate(d);
            ok(c, "&7Back where you were.");
            return 1;
        }
        if (target == p) return fail(c, "&cPick someone else.");
        Punish.startSpectate(p, target);
        ok(c, "&7Spectating &f" + target.getGameProfile().getName() + "&7. &f/shieldwall spectate &7to come back.");
        return 1;
    }

    private static int top(CommandContext<CommandSourceStack> c) {
        List<PData> all = new ArrayList<>(PData.online());
        all.sort(Comparator.comparingDouble(PData::totalVl).reversed());
        ok(c, "&b&lShieldWall &7» &fTop violation levels");
        int n = 0;
        for (PData d : all) {
            if (n++ >= 10) break;
            Check best = null;
            for (Check k : Check.values()) if (best == null || d.vl[k.ordinal()] > d.vl[best.ordinal()]) best = k;
            String line = "&f" + d.name + " &7" + Text.round(d.totalVl(), 1) + " &8(" + (best != null && d.vl[best.ordinal()] > 0 ? best.display() : "-") + ") &7ping " + Logs.ping(d);
            c.getSource().sendSuccess(() -> click(line, "/shieldwall status " + d.name, "Status"), false);
        }
        return 1;
    }

    private static int evidence(CommandContext<CommandSourceStack> c, String file) {
        String name = StringArgumentType.getString(c, "player");
        Path root = Logs.dir().resolve("evidence");
        if (file != null) {
            Path p = root.resolve(file).normalize();
            if (!p.startsWith(root) || !Files.exists(p)) return fail(c, "&cNo such evidence file.");
            try {
                var o = com.google.gson.JsonParser.parseString(Files.readString(p)).getAsJsonObject();
                ok(c, "&b" + o.get("check").getAsString() + " &7" + o.get("detail").getAsString());
                ok(c, "&7Time " + o.get("time").getAsString() + ", ping " + o.get("ping").getAsInt() + ", held " + (o.has("held") ? o.get("held").getAsString() : "-"));
                var ticks = o.getAsJsonArray("ticks");
                int show = Math.min(5, ticks.size());
                for (int i = ticks.size() - show; i < ticks.size(); i++) {
                    var t = ticks.get(i).getAsJsonObject();
                    ok(c, "&8 t" + t.get("tick") + " &7" + t.get("x") + " " + t.get("y") + " " + t.get("z") + " ground=" + t.get("ground"));
                }
            } catch (Exception e) {
                return fail(c, "&cCouldn't read it.");
            }
            return 1;
        }
        List<String> found = new ArrayList<>();
        if (Files.isDirectory(root)) {
            try (Stream<Path> s = Files.walk(root, 2)) {
                s.filter(p -> p.getFileName().toString().startsWith(name + "-")).sorted(Comparator.reverseOrder()).limit(10)
                        .forEach(p -> found.add(root.relativize(p).toString().replace('\\', '/')));
            } catch (IOException ignored) {
            }
        }
        if (found.isEmpty()) return fail(c, "&7No evidence for " + name + ".");
        ok(c, "&b&lShieldWall &7» &fEvidence for " + name + " (newest first, click one)");
        for (String f : found) c.getSource().sendSuccess(() -> click("&7 " + f, "/shieldwall evidence " + name + " " + f, "Show"), false);
        return found.size();
    }

    private static int session(CommandContext<CommandSourceStack> c, String start) {
        String name = StringArgumentType.getString(c, "player");
        Path file = Logs.session();
        if (start != null) {
            Path dir = Logs.dir().resolve("sessions");
            try (Stream<Path> s = Files.list(dir)) {
                file = s.filter(p -> p.getFileName().toString().startsWith(start)).sorted().findFirst().orElse(null);
            } catch (IOException e) {
                file = null;
            }
        }
        if (file == null) return fail(c, "&cNo session log found.");
        List<String> lines = new ArrayList<>();
        for (String l : Logs.read(file)) if (l.contains(" " + name + " ") || l.contains(" " + name + "(")) lines.add(l);
        if (lines.isEmpty()) return fail(c, "&7Nothing for " + name + " in " + file.getFileName() + ".");
        ok(c, "&b&lShieldWall &7» &f" + file.getFileName() + " &7(" + lines.size() + " lines, last 20)");
        for (int i = Math.max(0, lines.size() - 20); i < lines.size(); i++) ok(c, "&7" + lines.get(i));
        return lines.size();
    }

    private static int alts(CommandContext<CommandSourceStack> c) {
        String name = StringArgumentType.getString(c, "player");
        UUID id = resolve(c, name);
        if (id == null) return fail(c, "&cUnknown player.");
        Set<UUID> ip = PlayersDb.sameIp(id);
        Set<UUID> fp = PlayersDb.sameFingerprint(id);
        ok(c, "&b&lShieldWall &7» &fAccounts linked to " + name);
        if (ip.isEmpty() && fp.isEmpty()) ok(c, "&7None.");
        for (UUID u : ip) ok(c, "&7 same IP: &f" + nameOf(u) + (Alts.banned(c.getSource().getServer(), u) ? " &c(banned)" : ""));
        for (UUID u : fp) ok(c, "&7 same client mods: &f" + nameOf(u) + (Alts.banned(c.getSource().getServer(), u) ? " &c(banned)" : ""));
        return 1;
    }

    private static int fingerprint(CommandContext<CommandSourceStack> c) {
        String name = StringArgumentType.getString(c, "player");
        UUID id = resolve(c, name);
        PlayersDb.Entry e = id == null ? null : PlayersDb.get(id);
        if (e == null) return fail(c, "&cUnknown player.");
        ok(c, "&b&lShieldWall &7» &f" + name + " &7fingerprint &f" + (e.fingerprint.isEmpty() ? "(pack only)" : e.fingerprint) + " &7brand &f" + e.brand);
        return 1;
    }

    private static int exempt(CommandContext<CommandSourceStack> c, String check) throws CommandSyntaxException {
        ServerPlayer t = EntityArgument.getPlayer(c, "player");
        int minutes = IntegerArgumentType.getInteger(c, "minutes");
        Check k = check == null ? null : Check.byId(check);
        if (check != null && k == null) return fail(c, "&cUnknown check " + check + ".");
        PData d = PData.get(t);
        if (d == null) return 0;
        Flags.exempt(d, k, minutes * 1200, c.getSource().getTextName());
        Logs.event("Exempt " + d.name + " from " + (k == null ? "all checks" : k.id()) + " for " + minutes + " min by " + c.getSource().getTextName());
        ok(c, "&7" + d.name + " is exempt from " + (k == null ? "every check" : k.display()) + " for " + minutes + " minutes.");
        return 1;
    }

    // =====================================================================
    // review (client mods)
    // =====================================================================

    private static int reviewList(CommandContext<CommandSourceStack> c) {
        Map<String, String[]> all = Lookup.all();
        ok(c, "&b&lShieldWall &7» &fClient mod namespaces (" + all.size() + ")");
        for (var e : all.entrySet()) {
            String[] v = e.getValue();
            String color = switch (v[0]) {
                case "found", "allowed" -> "&a";
                case "denied", "none" -> "&c";
                default -> "&e";
            };
            ok(c, color + e.getKey() + " &7" + v[0] + " &8(" + v[1] + ", by " + v[3] + ")");
        }
        return all.size();
    }

    private static int review(CommandContext<CommandSourceStack> c, String result) {
        String ns = StringArgumentType.getString(c, "namespace").toLowerCase(Locale.ROOT);
        Lookup.set(ns, result, "staff", c.getSource().getTextName());
        Logs.event(c.getSource().getTextName() + " set client mod " + ns + " to " + result);
        ok(c, "&7" + ns + " is now &f" + result + "&7.");
        return 1;
    }

    private static int reviewForget(CommandContext<CommandSourceStack> c) {
        String ns = StringArgumentType.getString(c, "namespace").toLowerCase(Locale.ROOT);
        if (!Lookup.remove(ns)) return fail(c, "&7" + ns + " wasn't on the list.");
        ok(c, "&7" + ns + " removed. It's looked up again the next time a player has it.");
        return 1;
    }

    private static int reviewMap(CommandContext<CommandSourceStack> c) {
        String ns = StringArgumentType.getString(c, "namespace").toLowerCase(Locale.ROOT);
        String project = StringArgumentType.getString(c, "project");
        Lookup.set(ns, "allowed", "mapped:" + project, c.getSource().getTextName());
        ok(c, "&7" + ns + " mapped to " + project + " and allowed.");
        return 1;
    }

    private static int recheck(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer t = EntityArgument.getPlayer(c, "player");
        JoinChecks.recheck(t);
        ok(c, "&7Checking " + t.getGameProfile().getName() + " again.");
        return 1;
    }

    /** Every jar in a server folder: its mod ids go on the allow list. */
    private static int allowpack(CommandContext<CommandSourceStack> c) {
        String folder = StringArgumentType.getString(c, "folder");
        Path dir = FMLPaths.GAMEDIR.get().resolve(folder).normalize();
        if (!dir.startsWith(FMLPaths.GAMEDIR.get()) || !Files.isDirectory(dir)) return fail(c, "&cNo folder " + folder + " in the server folder.");
        List<String> ids = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            for (Path jar : s.filter(p -> p.toString().endsWith(".jar")).toList()) {
                try (JarFile jf = new JarFile(jar.toFile())) {
                    var entry = jf.getEntry("META-INF/neoforge.mods.toml");
                    if (entry == null) continue;
                    String toml = new String(jf.getInputStream(entry).readAllBytes());
                    var m = java.util.regex.Pattern.compile("modId\\s*=\\s*\"([a-z0-9_.-]+)\"").matcher(toml);
                    while (m.find()) if (!List.of("neoforge", "minecraft").contains(m.group(1))) ids.add(m.group(1));
                } catch (IOException ignored) {
                }
            }
        } catch (IOException e) {
            return fail(c, "&cCouldn't read the folder.");
        }
        for (String id : ids) Lookup.set(id, "allowed", "pack:" + folder, c.getSource().getTextName());
        ok(c, "&7Allowed &f" + ids.size() + " &7mod ids from " + folder + ".");
        return ids.size();
    }

    // =====================================================================
    // punishments
    // =====================================================================

    private static int punishlog(CommandContext<CommandSourceStack> c, String player) {
        List<String> lines = Logs.read(Logs.dir().resolve("punishments.log"));
        List<String> out = new ArrayList<>();
        for (String l : lines) if (player == null || l.contains(" " + player + " ")) out.add(l);
        if (out.isEmpty()) return fail(c, "&7Nothing in the punishment log" + (player == null ? "." : " for " + player + "."));
        for (int i = Math.max(0, out.size() - 20); i < out.size(); i++) ok(c, "&7" + out.get(i));
        return out.size();
    }

    private static int waveList(CommandContext<CommandSourceStack> c) {
        List<String[]> q = Punish.waveQueue();
        ok(c, "&b&lShieldWall &7» &fBan wave queue (" + q.size() + ")");
        for (String[] e : q) ok(c, "&f" + e[1] + " &7" + e[2] + " step " + (Integer.parseInt(e[3]) + 1));
        return q.size();
    }

    private static int cases(CommandContext<CommandSourceStack> c) {
        int n = 0;
        for (Record r : Records.all()) {
            if (r.jail == null) continue;
            n++;
            String line = "&c" + r.name + " &7" + r.jail.check + " &8" + WHEN.format(new Date(r.jail.since)) + " &7" + r.jail.detail;
            c.getSource().sendSuccess(() -> click(line, "/shieldwall case " + r.name, "Open the case"), false);
        }
        if (n == 0) ok(c, "&7No one is held for review.");
        return n;
    }

    private static int caseShow(CommandContext<CommandSourceStack> c) {
        String name = StringArgumentType.getString(c, "player");
        UUID id = resolve(c, name);
        Record r = id == null ? null : Records.get(id);
        if (r == null || r.jail == null) return fail(c, "&7" + name + " isn't held for review.");
        ok(c, "&c&lCase: &f" + r.name + " &7" + r.jail.check + " since " + WHEN.format(new Date(r.jail.since)));
        ok(c, "&7" + r.jail.detail);
        if (!r.jail.evidence.isEmpty()) c.getSource().sendSuccess(() -> click("&7Evidence: &f" + r.jail.evidence, "/shieldwall evidence " + r.name + " " + r.jail.evidence, "Show"), false);
        c.getSource().sendSuccess(() -> click("&4[Genuine: permanent ban]", "/shieldwall case " + r.name + " ban", "Permanently ban " + r.name)
                .append(Component.literal("  ")).append(click("&a[False alarm: release and clear]", "/shieldwall case " + r.name + " release", "Release " + r.name)), false);
        return 1;
    }

    private static int caseDecide(CommandContext<CommandSourceStack> c, boolean ban) {
        String name = StringArgumentType.getString(c, "player");
        UUID id = resolve(c, name);
        Record r = id == null ? null : Records.get(id);
        if (r == null || r.jail == null) return fail(c, "&7" + name + " isn't held for review.");
        boolean done = ban ? Punish.permBan(r, c.getSource().getTextName()) : Punish.release(r, c.getSource().getTextName());
        if (done) ok(c, ban ? "&4" + r.name + " is permanently banned." : "&a" + r.name + " was released.");
        return done ? 1 : 0;
    }

    private static int pardon(CommandContext<CommandSourceStack> c, int level) {
        String name = StringArgumentType.getString(c, "player");
        UUID id = resolve(c, name);
        Record r = id == null ? null : Records.get(id);
        if (r == null) return fail(c, "&7No record for " + name + ".");
        Punish.pardon(r, level, c.getSource().getTextName());
        ok(c, "&aPardoned " + r.name + (level > 0 ? " at level " + level : "") + ".");
        return 1;
    }

    private static int clear(CommandContext<CommandSourceStack> c) {
        String name = StringArgumentType.getString(c, "player");
        UUID id = resolve(c, name);
        Record r = id == null ? null : Records.get(id);
        if (r == null) return fail(c, "&7No record for " + name + ".");
        if (r.jail != null) return fail(c, "&c" + r.name + " is held for review. Decide the case first.");
        Punish.clear(r, c.getSource().getTextName());
        ok(c, "&aCleared " + r.name + "'s record.");
        return 1;
    }

    // =====================================================================
    // admin
    // =====================================================================

    private static int learn(CommandContext<CommandSourceStack> c) {
        int m = IntegerArgumentType.getInteger(c, "minutes");
        Learn.start(m);
        ok(c, "&eLearning mode on for " + m + " minutes. Every check is silent; the highest values go to learned_overrides.toml.");
        return 1;
    }

    private static int reload(CommandContext<CommandSourceStack> c) {
        List<String> bad = Events.reload();
        int guarded = Features.guarded().size();
        ok(c, "&aShieldWall reloaded." + (guarded > 0 ? " &7Overlap guard turned off " + guarded + " feature(s): " + Features.guarded() : "")
                + (bad.isEmpty() ? "" : " &cCouldn't read: " + bad));
        return 1;
    }

    private static int profile(CommandContext<CommandSourceStack> c) {
        ok(c, "&b&lShieldWall &7» &fProfile (last minute)");
        ok(c, "&7Per tick: avg &f" + Text.round(Budget.avgMs(), 3) + " ms&7, peak &f" + Text.round(Budget.peakMs(), 3) + " ms&7 (budget "
                + Cfg.PERF.dbl("tick_budget_ms", 2.0) + ") | rays last tick &f" + Budget.raysLastTick() + "&7/" + Cfg.PERF.num("max_raycasts_per_tick", 200));
        ok(c, "&7Server tick &f" + Text.round(Lag.mspt(), 1) + " ms" + (Lag.paused() ? " &c(lag: actions held)" : "") + (Budget.shedding() ? " &e(shedding " + Budget.shedOrder() + ")" : ""));
        for (var e : Budget.perCheck().entrySet()) {
            long[] v = e.getValue();
            ok(c, "&7 " + e.getKey() + ": &f" + Text.round(v[0] / 1_000_000.0 / Math.max(1, v[1]), 4) + " ms avg&7, peak " + Text.round(v[2] / 1_000_000.0, 3) + " ms, " + v[1] + " runs");
        }
        ok(c, "&7VPN ranges: &f" + Vpn.size() + " &7" + Vpn.counts() + " | online tracked: " + PData.online().size()
                + " | decoys sent: " + PData.online().stream().mapToInt(d -> Mining.decoyCount(d.id)).sum());
        for (PData d : PData.online()) {
            if (d.trans.rtt >= 0) {
                ok(c, "&8 " + d.name + " transaction ping " + Math.round(d.trans.rtt) + " ms, rewind " + Math.round(Transactions.rewindMs(d)) + " ms");
            }
        }
        return 1;
    }

    private static int verify(CommandContext<CommandSourceStack> c) {
        ServerPlayer p = c.getSource().getPlayer();
        PData d = PData.get(p);
        if (d == null || !d.guardLocked) return fail(c, "&7Nothing to verify.");
        if (Login.verify(p, StringArgumentType.getString(c, "pin"))) {
            ok(c, "&aVerified. Welcome back.");
            return 1;
        }
        return p.hasDisconnected() ? 0 : fail(c, "&cWrong PIN.");
    }

    private static int pin(CommandContext<CommandSourceStack> c, String pin) {
        String name = StringArgumentType.getString(c, "player");
        UUID id = resolve(c, name);
        if (id == null) return fail(c, "&cUnknown player (they need to have joined once).");
        String use = pin;
        if (use == null) {
            SecureRandom r = new SecureRandom();
            use = String.format("%06d", r.nextInt(1_000_000));
        }
        if (use.length() < 4) return fail(c, "&cUse at least 4 characters.");
        Login.setPin(id, name, use);
        Logs.event("Guard PIN set for " + name + " by " + c.getSource().getTextName());
        String shown = use;
        ok(c, "&aGuard PIN for " + name + " set" + (pin == null ? ": &f" + shown + " &7(shown once, tell them in person)" : "."));
        return 1;
    }
}
