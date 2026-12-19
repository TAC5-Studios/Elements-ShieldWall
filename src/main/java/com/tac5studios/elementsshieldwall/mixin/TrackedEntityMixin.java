package com.tac5studios.elementsshieldwall.mixin;

import com.tac5studios.elementsshieldwall.checks.AntiEsp;
import com.tac5studios.elementsshieldwall.util.ShieldTracked;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerPlayerConnection;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;

/** Anti-ESP: players with no line of sight and out of range aren't sent to the viewer. */
@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
@SuppressWarnings({"unused", "MismatchedQueryAndUpdateOfCollection"}) // handlers are called by Mixin; @Shadow fields are filled by Mixin
public abstract class TrackedEntityMixin implements ShieldTracked {

    @Shadow @Final Entity entity;
    @Shadow @Final private Set<ServerPlayerConnection> seenBy;

    @Shadow public abstract void removePlayer(ServerPlayer player);

    @Shadow public abstract void updatePlayer(ServerPlayer player);

    @Inject(method = "updatePlayer", at = @At("HEAD"), cancellable = true)
    private void shieldwall$hide(ServerPlayer viewer, CallbackInfo ci) {
        try {
            if (entity instanceof ServerPlayer target && target != viewer && AntiEsp.hidden(viewer, target)) {
                if (seenBy.contains(viewer.connection)) removePlayer(viewer);
                ci.cancel();
            }
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$hide", t);
        }
    }

    @Override
    public void shieldwall$update(ServerPlayer viewer) {
        updatePlayer(viewer);
    }

    @Override
    public boolean shieldwall$sees(ServerPlayer viewer) {
        return seenBy.contains(viewer.connection);
    }

    @Override
    public Entity shieldwall$entity() {
        return entity;
    }
}
