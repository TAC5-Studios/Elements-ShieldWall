package com.tac5studios.elementsshieldwall.config;

import com.tac5studios.elementsshieldwall.util.Text;
import net.minecraft.network.chat.MutableComponent;

/** messages.toml lookups with {placeholders}. */
public final class Msg {

    private Msg() {}

    public static String raw(String key, String def, Object... kv) {
        String s = Cfg.MESSAGES.str(key, def);
        for (int i = 0; i + 1 < kv.length; i += 2) s = s.replace("{" + kv[i] + "}", String.valueOf(kv[i + 1]));
        return s;
    }

    public static MutableComponent get(String key, String def, Object... kv) {
        return Text.color(raw(key, def, kv));
    }
}
