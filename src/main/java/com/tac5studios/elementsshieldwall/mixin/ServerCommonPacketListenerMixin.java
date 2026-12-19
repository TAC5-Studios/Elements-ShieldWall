package com.tac5studios.elementsshieldwall.mixin;

import com.tac5studios.elementsshieldwall.checks.Packets;
import com.tac5studios.elementsshieldwall.join.JoinChecks;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerCommonPacketListenerImpl.class)
@SuppressWarnings({"unused", "DataFlowIssue", "ConstantConditions"}) // handlers are called by Mixin; (Object) this is the target class at run time
public abstract class ServerCommonPacketListenerMixin {

    /** Network thread. */
    @Inject(method = "handlePong", at = @At("HEAD"))
    private void shieldwall$pong(ServerboundPongPacket pk, CallbackInfo ci) {
        try {
            Packets.onPong((ServerCommonPacketListenerImpl) (Object) this, pk.getId());
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$pong", t);
        }
    }

    /** Network thread: client brand, and mod channel limits in play. */
    @Inject(method = "handleCustomPayload", at = @At("HEAD"), cancellable = true)
    private void shieldwall$payload(ServerboundCustomPayloadPacket pk, CallbackInfo ci) {
        try {
            if (JoinChecks.onPayload((ServerCommonPacketListenerImpl) (Object) this, pk)) ci.cancel();
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$payload", t);
        }
    }

    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketSendListener;)V", at = @At("TAIL"))
    private void shieldwall$sent(Packet<?> pk, PacketSendListener listener, CallbackInfo ci) {
        try {
            Packets.onSent((ServerCommonPacketListenerImpl) (Object) this, pk);
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$sent", t);
        }
    }
}
