package com.tac5studios.elementsshieldwall.mixin;

import com.tac5studios.elementsshieldwall.checks.Combat;
import com.tac5studios.elementsshieldwall.checks.Items;
import com.tac5studios.elementsshieldwall.checks.Movement;
import com.tac5studios.elementsshieldwall.checks.Packets;
import com.tac5studios.elementsshieldwall.checks.World;
import com.tac5studios.elementsshieldwall.join.SignProbe;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerAbilitiesPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.network.protocol.game.ServerboundSignUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The checks sit on the server's packet handlers. Each hook runs on the server thread, right after vanilla's
 * thread hand-off, and only reads state unless a check's prevent setting cancels the action.
 */
@Mixin(ServerGamePacketListenerImpl.class)
@SuppressWarnings({"unused", "DataFlowIssue", "ConstantConditions"}) // handlers are called by Mixin; (Object) this is the target class at run time
public abstract class ServerGamePacketListenerMixin {

    @Shadow public ServerPlayer player;

    private static final String ENSURE = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/server/level/ServerLevel;)V";

    @Inject(method = "handleMovePlayer", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER), cancellable = true)
    private void shieldwall$move(ServerboundMovePlayerPacket pk, CallbackInfo ci) {
        try {
            Movement.onMove((ServerGamePacketListenerImpl) (Object) this, player, pk, ci);
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$move", t);
        }
    }

    @Inject(method = "handleMovePlayer", at = @At("TAIL"))
    private void shieldwall$moveDone(ServerboundMovePlayerPacket pk, CallbackInfo ci) {
        try {
            Movement.afterMove((ServerGamePacketListenerImpl) (Object) this, player);
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$moveDone", t);
        }
    }

    @Inject(method = "handleMoveVehicle", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER), cancellable = true)
    private void shieldwall$vehicle(ServerboundMoveVehiclePacket pk, CallbackInfo ci) {
        try {
            Movement.onVehicle(player, pk, ci);
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$vehicle", t);
        }
    }

    @Inject(method = "handleAcceptTeleportPacket", at = @At("TAIL"))
    private void shieldwall$teleported(ServerboundAcceptTeleportationPacket pk, CallbackInfo ci) {
        try {
            Movement.onTeleportAccept((ServerGamePacketListenerImpl) (Object) this, player);
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$teleported", t);
        }
    }

    @Inject(method = "handlePlayerCommand", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER))
    private void shieldwall$command(ServerboundPlayerCommandPacket pk, CallbackInfo ci) {
        try {
            Movement.onCommand(player, pk);
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$command", t);
        }
    }

    @Inject(method = "handlePlayerAbilities", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER))
    private void shieldwall$abilities(ServerboundPlayerAbilitiesPacket pk, CallbackInfo ci) {
        try {
            Packets.onAbilities(player, pk);
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$abilities", t);
        }
    }

    @Inject(method = "handleInteract", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER), cancellable = true)
    private void shieldwall$interact(ServerboundInteractPacket pk, CallbackInfo ci) {
        try {
            Combat.onInteract(player, pk, ci);
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$interact", t);
        }
    }

    @Inject(method = "handleAnimate", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER))
    private void shieldwall$swing(ServerboundSwingPacket pk, CallbackInfo ci) {
        try {
            Combat.onSwing(player, pk);
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$swing", t);
        }
    }

    @Inject(method = "handlePlayerAction", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER), cancellable = true)
    private void shieldwall$action(ServerboundPlayerActionPacket pk, CallbackInfo ci) {
        try {
            World.onAction(player, pk, ci);
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$action", t);
        }
    }

    @Inject(method = "handlePlayerAction", at = @At("TAIL"))
    private void shieldwall$actionDone(ServerboundPlayerActionPacket pk, CallbackInfo ci) {
        try {
            Combat.afterAction(player, pk);
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$actionDone", t);
        }
    }

    @Inject(method = "handleUseItemOn", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER), cancellable = true)
    private void shieldwall$useOn(ServerboundUseItemOnPacket pk, CallbackInfo ci) {
        try {
            World.onUseItemOn(player, pk, ci);
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$useOn", t);
        }
    }

    @Inject(method = "handleUseItem", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER), cancellable = true)
    private void shieldwall$use(ServerboundUseItemPacket pk, CallbackInfo ci) {
        try {
            World.onUseItem(player, pk, ci);
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$use", t);
        }
    }

    @Inject(method = "handleContainerClick", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER), cancellable = true)
    private void shieldwall$click(ServerboundContainerClickPacket pk, CallbackInfo ci) {
        try {
            Items.onClick(player, pk, ci);
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$click", t);
        }
    }

    @Inject(method = "handleContainerClick", at = @At("TAIL"))
    private void shieldwall$clickDone(ServerboundContainerClickPacket pk, CallbackInfo ci) {
        try {
            Items.afterClick(player, pk);
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$clickDone", t);
        }
    }

    @Inject(method = "handleSetCarriedItem", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER), cancellable = true)
    private void shieldwall$slot(ServerboundSetCarriedItemPacket pk, CallbackInfo ci) {
        try {
            Packets.onSlot(player, pk, ci);
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$slot", t);
        }
    }

    @Inject(method = "handleSetCreativeModeSlot", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER), cancellable = true)
    private void shieldwall$creative(ServerboundSetCreativeModeSlotPacket pk, CallbackInfo ci) {
        try {
            Items.onCreativeSlot(player, pk, ci);
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$creative", t);
        }
    }

    @Inject(method = "onDisconnect", at = @At("HEAD"))
    private void shieldwall$disconnect(net.minecraft.network.DisconnectionDetails details, CallbackInfo ci) {
        try {
            com.tac5studios.elementsshieldwall.checks.Behaviour.onDisconnectReason(player, details.reason());
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$disconnect", t);
        }
    }

    /** Runs on the network thread: the sign probe's answer never reaches vanilla. */
    @Inject(method = "handleSignUpdate", at = @At("HEAD"), cancellable = true)
    private void shieldwall$sign(ServerboundSignUpdatePacket pk, CallbackInfo ci) {
        try {
            if (SignProbe.onSign(player, pk)) ci.cancel();
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$sign", t);
        }
    }
}
