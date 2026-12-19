package com.tac5studios.elementsshieldwall.mixin;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Entity.class)
public interface EntityInvoker {
    @Invoker("getBlockSpeedFactor")
    float shieldwall$blockSpeedFactor();
}
