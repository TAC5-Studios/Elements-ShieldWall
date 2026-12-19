package com.tac5studios.elementsshieldwall.mixin;

import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ServerGamePacketListenerImpl.class)
public interface ServerGamePacketListenerAccessor {
    @Accessor("awaitingPositionFromClient")
    Vec3 shieldwall$awaitingPosition();

    @Accessor("awaitingTeleport")
    int shieldwall$awaitingTeleport();

    @Accessor("tickCount")
    int shieldwall$tickCount();
}
