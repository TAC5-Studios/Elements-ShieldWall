package com.tac5studios.elementsshieldwall.checks;

import com.tac5studios.elementsshieldwall.ElementsShieldWall;
import com.tac5studios.elementsshieldwall.check.Check;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.config.Features;
import com.tac5studios.elementsshieldwall.core.Flags;
import com.tac5studios.elementsshieldwall.data.PData;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;

import java.lang.reflect.Method;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;

/** Economy anomalies, only when Elements: Vault is installed (no hard dependency: read through reflection). */
public final class Economy {

    private static Method type, player, other, amount, moneyAmount, cause, causeType, causeSource, result, success;

    private Economy() {}

    @SuppressWarnings("unchecked")
    public static void hook() {
        if (!ModList.get().isLoaded("elements_vault")) return;
        try {
            Class<?> post = Class.forName("com.tac5studios.elementsvault.event.TransactionEvent$Post");
            Class<?> base = Class.forName("com.tac5studios.elementsvault.event.TransactionEvent");
            type = base.getMethod("type");
            player = base.getMethod("player");
            other = base.getMethod("other");
            amount = base.getMethod("amount");
            cause = base.getMethod("cause");
            result = post.getMethod("result");
            Class<?> money = Class.forName("com.tac5studios.elementsvault.Money");
            moneyAmount = money.getMethod("amount");
            Class<?> c = Class.forName("com.tac5studios.elementsvault.Cause");
            causeType = c.getMethod("type");
            causeSource = c.getMethod("source");
            success = Class.forName("com.tac5studios.elementsvault.Result").getMethod("success");
            NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, false, (Class<Event>) post, Economy::on);
            ElementsShieldWall.LOGGER.info("[ShieldWall] Watching Elements: Vault transactions");
        } catch (Throwable t) {
            ElementsShieldWall.LOGGER.warn("[ShieldWall] Elements: Vault found but its events couldn't be read: {}", t.toString());
        }
    }

    private static void on(Event e) {
        if (!Features.on("economy")) return;
        try {
            if (!(Boolean) success.invoke(result.invoke(e))) return;
            String t = String.valueOf(type.invoke(e));
            Object c = cause.invoke(e);
            String ct = String.valueOf(causeType.invoke(c));
            String src = String.valueOf(causeSource.invoke(c));
            if ("COMMAND".equals(ct) || "SYSTEM".equals(ct)) return;
            List<String> trusted = Cfg.CHECKS.strings("economy.trusted_causes");
            for (String s : trusted) if (src.equalsIgnoreCase(s) || src.startsWith(s + ":")) return;
            UUID receiver;
            if ("DEPOSIT".equals(t)) receiver = (UUID) player.invoke(e);
            else if ("TRANSFER".equals(t)) receiver = (UUID) other.invoke(e);
            else return;
            if (receiver == null) return;
            BigInteger amt = (BigInteger) moneyAmount.invoke(amount.invoke(e));
            gained(receiver, amt.doubleValue(), ct.toLowerCase() + " " + src);
        } catch (Throwable ignored) {
        }
    }

    private static void gained(UUID id, double amount, String why) {
        PData d = PData.get(id);
        if (!Flags.active(d, Check.ECONOMY)) return;
        double single = Cfg.CHECKS.dbl("economy.max_single_deposit", 1_000_000);
        if (amount > single) Flags.flag(d, Check.ECONOMY, "received " + (long) amount + " at once (" + why + ")");
        @SuppressWarnings("unchecked")
        ArrayDeque<double[]> q = (ArrayDeque<double[]>) d.extra.computeIfAbsent("econ", k -> new ArrayDeque<double[]>());
        long now = System.currentTimeMillis();
        q.addLast(new double[]{now, amount});
        while (!q.isEmpty() && now - q.peekFirst()[0] > 3_600_000) q.pollFirst();
        double sum = 0;
        for (double[] v : q) sum += v[1];
        double max = Cfg.CHECKS.dbl("economy.max_gain_per_hour", 5_000_000);
        if (sum > max) {
            q.clear();
            Flags.flag(d, Check.ECONOMY, "gained " + (long) sum + " in under an hour (max " + (long) max + ")");
        }
    }
}
