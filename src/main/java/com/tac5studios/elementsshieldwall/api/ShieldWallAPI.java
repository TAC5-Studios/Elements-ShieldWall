package com.tac5studios.elementsshieldwall.api;

import com.tac5studios.elementsshieldwall.check.Check;
import com.tac5studios.elementsshieldwall.core.Flags;
import com.tac5studios.elementsshieldwall.data.PData;
import net.minecraft.server.level.ServerPlayer;

/**
 * For other mods. No hard dependency needed: check ModList.get().isLoaded("elements_shieldwall") first.
 * <pre>
 * ShieldWallAPI.exempt(player, Check.SPEED, 40, "mymod:dash");
 * ShieldWallAPI.exemptAll(player, 20, "mymod:teleport");
 * ShieldWallAPI.violations(player, Check.REACH);
 * </pre>
 */
public final class ShieldWallAPI {

    private ShieldWallAPI() {}

    /** Skip one check for this player for a number of ticks. "by" is logged (e.g. "mymod:dash"). */
    public static void exempt(ServerPlayer player, Check check, int ticks, String by) {
        PData d = PData.get(player);
        if (d != null && check != null) Flags.exempt(d, check, ticks, by);
    }

    /** Skip every check for this player for a number of ticks. */
    public static void exemptAll(ServerPlayer player, int ticks, String by) {
        PData d = PData.get(player);
        if (d != null) Flags.exempt(d, null, ticks, by);
    }

    /** The player's current violation level for a check (0 when offline). */
    public static double violations(ServerPlayer player, Check check) {
        PData d = PData.get(player);
        return d == null ? 0 : d.vl[check.ordinal()];
    }
}
