package com.tac5studios.elementsshieldwall.mixin;

import com.tac5studios.elementsshieldwall.checks.Packets;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Every incoming packet, on the network thread: packet flood limits and packet order. */
@Mixin(Connection.class)
@SuppressWarnings({"unused", "DataFlowIssue", "ConstantConditions"}) // handlers are called by Mixin; (Object) this is the target class at run time
public abstract class ConnectionMixin {

    @Inject(method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V",
            at = @At("HEAD"), cancellable = true)
    private void shieldwall$read(ChannelHandlerContext ctx, Packet<?> pk, CallbackInfo ci) {
        try {
            if (Packets.onIncoming((Connection) (Object) this, pk)) ci.cancel();
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$read", t);
        }
    }
}
