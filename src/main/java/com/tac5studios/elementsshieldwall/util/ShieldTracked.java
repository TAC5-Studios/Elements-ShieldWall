package com.tac5studios.elementsshieldwall.util;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

/** Added to Minecraft's per-entity tracker. */
public interface ShieldTracked {
    void shieldwall$update(ServerPlayer viewer);

    boolean shieldwall$sees(ServerPlayer viewer);

    Entity shieldwall$entity();
}
