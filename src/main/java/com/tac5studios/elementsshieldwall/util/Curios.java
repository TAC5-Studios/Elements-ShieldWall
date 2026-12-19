package com.tac5studios.elementsshieldwall.util;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Curios slots, read through its API by reflection when Curios is installed (optional). */
public final class Curios {

    private static Boolean present;
    private static Method getInventory;

    private Curios() {}

    public static List<ItemStack> stacks(ServerPlayer p) {
        List<ItemStack> out = new ArrayList<>();
        if (present == null) init();
        if (!present) return out;
        try {
            Object opt = getInventory.invoke(null, p);
            if (opt instanceof Optional<?> o && o.isPresent()) {
                Object handler = o.get();
                Object handlerObj = handler.getClass().getMethod("getEquippedCurios").invoke(handler);
                Method getSlots = handlerObj.getClass().getMethod("getSlots");
                Method getStack = handlerObj.getClass().getMethod("getStackInSlot", int.class);
                int n = (int) getSlots.invoke(handlerObj);
                for (int i = 0; i < n; i++) {
                    Object st = getStack.invoke(handlerObj, i);
                    if (st instanceof ItemStack s && !s.isEmpty()) out.add(s);
                }
            }
        } catch (Throwable t) {
            present = false;
        }
        return out;
    }

    private static void init() {
        present = false;
        if (!ModList.get().isLoaded("curios")) return;
        try {
            Class<?> api = Class.forName("top.theillusivec4.curios.api.CuriosApi");
            getInventory = api.getMethod("getCuriosInventory", net.minecraft.world.entity.LivingEntity.class);
            present = true;
        } catch (Throwable ignored) {
        }
    }
}
