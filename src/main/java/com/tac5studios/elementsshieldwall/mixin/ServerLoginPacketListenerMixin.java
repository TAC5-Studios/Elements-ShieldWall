package com.tac5studios.elementsshieldwall.mixin;

import com.tac5studios.elementsshieldwall.join.Login;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.login.ServerboundHelloPacket;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import javax.annotation.Nullable;

@Mixin(ServerLoginPacketListenerImpl.class)
@SuppressWarnings("unused") // handlers are called by Mixin
public abstract class ServerLoginPacketListenerMixin {

    @Shadow @Final Connection connection;
    @Shadow @Nullable String requestedUsername;

    @Shadow public abstract void disconnect(Component reason);

    /** Network thread, before the sign-in check: login flood limit and VPN check. */
    @Inject(method = "handleHello", at = @At("HEAD"), cancellable = true)
    private void shieldwall$hello(ServerboundHelloPacket pk, CallbackInfo ci) {
        try {
            Component refuse = Login.onHello(connection, pk.name());
            if (refuse != null) {
                disconnect(refuse);
                ci.cancel();
            }
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$hello", t);
        }
    }

    /** The failed sign-in branch ends here with "unverified_username": impersonation alerts. */
    @Inject(method = "disconnect", at = @At("HEAD"))
    private void shieldwall$disconnect(Component reason, CallbackInfo ci) {
        try {
            Login.onLoginDisconnect(connection, requestedUsername, reason);
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$disconnect", t);
        }
    }
}
