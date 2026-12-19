package com.tac5studios.elementsshieldwall;

import com.mojang.logging.LogUtils;
import com.tac5studios.elementsshieldwall.core.Events;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

/** Elements: ShieldWall - server-side anti-cheat. */
@Mod(value = ElementsShieldWall.MOD_ID, dist = Dist.DEDICATED_SERVER)
public final class ElementsShieldWall {

    public static final String MOD_ID = "elements_shieldwall";
    /** Permission nodes are shieldwall.* */
    public static final String PERM_NS = "shieldwall";
    public static final Logger LOGGER = LogUtils.getLogger();

    public ElementsShieldWall() {
        Events.register();
    }

    public static String version() {
        return ModList.get().getModContainerById(MOD_ID).map(c -> c.getModInfo().getVersion().toString()).orElse("1");
    }
}
