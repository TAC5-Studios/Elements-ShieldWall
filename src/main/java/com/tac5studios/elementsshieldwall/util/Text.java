package com.tac5studios.elementsshieldwall.util;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

import java.time.Duration;

/** & color codes and small formatting helpers. */
public final class Text {

    private Text() {}

    public static MutableComponent color(String s) {
        MutableComponent out = Component.empty();
        if (s == null || s.isEmpty()) return out;
        Style style = Style.EMPTY;
        StringBuilder buf = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c == '&' || c == '§') && i + 1 < s.length()) {
                char k = s.charAt(i + 1);
                if (k == '#' && i + 7 < s.length() && s.substring(i + 2, i + 8).matches("[0-9a-fA-F]{6}")) {
                    flush(out, buf, style);
                    style = Style.EMPTY.withColor(TextColor.fromRgb(Integer.parseInt(s.substring(i + 2, i + 8), 16)));
                    i += 7;
                    continue;
                }
                ChatFormatting f = ChatFormatting.getByCode(Character.toLowerCase(k));
                if (f != null) {
                    flush(out, buf, style);
                    if (f == ChatFormatting.RESET) style = Style.EMPTY;
                    else if (f.isColor()) style = Style.EMPTY.withColor(f);
                    else style = style.applyFormat(f);
                    i++;
                    continue;
                }
            }
            buf.append(c);
        }
        flush(out, buf, style);
        return out;
    }

    private static void flush(MutableComponent out, StringBuilder buf, Style style) {
        if (buf.isEmpty()) return;
        out.append(Component.literal(buf.toString()).withStyle(style));
        buf.setLength(0);
    }

    public static String strip(String s) {
        return s == null ? "" : s.replaceAll("[&§](#[0-9a-fA-F]{6}|[0-9a-fk-orA-FK-OR])", "");
    }

    /** "1h 5m", "3d", "45s". */
    public static String duration(long ms) {
        if (ms <= 0) return "0s";
        Duration d = Duration.ofMillis(ms);
        long days = d.toDays(), h = d.toHoursPart(), m = d.toMinutesPart(), sec = d.toSecondsPart();
        StringBuilder b = new StringBuilder();
        if (days > 0) b.append(days).append("d ");
        if (h > 0) b.append(h).append("h ");
        if (m > 0 && days == 0) b.append(m).append("m ");
        if (sec > 0 && days == 0 && h == 0) b.append(sec).append("s");
        return b.toString().trim();
    }

    public static String round(double v, int places) {
        return java.math.BigDecimal.valueOf(v).setScale(places, java.math.RoundingMode.HALF_UP).toPlainString();
    }
}
