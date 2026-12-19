package com.tac5studios.elementsshieldwall.mixin;

import com.tac5studios.elementsshieldwall.join.JoinChecks;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.protocol.configuration.ServerConfigurationPacketListener;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.Set;

/** The channels a NeoForge client announces during login: all a server-only mod can see of its mods. */
@Mixin(value = NetworkRegistry.class, remap = false)
@SuppressWarnings({"unused", "UnstableApiUsage"}) // handlers are called by Mixin; NeoForge has no public API for the announced channels
public abstract class NetworkRegistryMixin {

    @Inject(method = "initializeNeoForgeConnection(Lnet/minecraft/network/protocol/configuration/ServerConfigurationPacketListener;Ljava/util/Map;)V",
            at = @At("HEAD"))
    private static void shieldwall$channels(ServerConfigurationPacketListener listener,
                                            Map<ConnectionProtocol, Set<net.neoforged.neoforge.network.payload.ModdedNetworkQueryComponent>> channels,
                                            CallbackInfo ci) {
        try {
            JoinChecks.onChannels(listener, channels);
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$channels", t);
        }
    }

    @Inject(method = "onMinecraftRegister", at = @At("HEAD"))
    private static void shieldwall$register(Connection connection, Set<ResourceLocation> ids, CallbackInfo ci) {
        try {
            JoinChecks.onRegister(connection, ids);
        } catch (Throwable t) {
            com.tac5studios.elementsshieldwall.util.Safe.log("shieldwall$register", t);
        }
    }
}
