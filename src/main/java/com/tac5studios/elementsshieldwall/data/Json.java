package com.tac5studios.elementsshieldwall.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.tac5studios.elementsshieldwall.ElementsShieldWall;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** JSON files in config/elements_shieldwall/, written atomically with one rolling backup. */
public final class Json {

    public static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private Json() {}

    public static Path dir() {
        return FMLPaths.CONFIGDIR.get().resolve(ElementsShieldWall.MOD_ID);
    }

    public static <T> T read(Path p, Class<T> type) {
        if (!Files.exists(p)) return null;
        try {
            return GSON.fromJson(Files.readString(p, StandardCharsets.UTF_8), type);
        } catch (Exception e) {
            ElementsShieldWall.LOGGER.error("[ShieldWall] {} could not be read: {}", p.getFileName(), e.toString());
            Path bak = backupOf(p);
            if (Files.exists(bak)) {
                try {
                    ElementsShieldWall.LOGGER.warn("[ShieldWall] Using the backup of {}", p.getFileName());
                    return GSON.fromJson(Files.readString(bak, StandardCharsets.UTF_8), type);
                } catch (Exception ignored) {
                }
            }
            return null;
        }
    }

    /** Write text: the old file becomes the one backup, then the new text replaces it. */
    public static void write(Path p, String text) {
        try {
            Files.createDirectories(p.getParent());
            if (Files.exists(p)) Files.copy(p, backupOf(p), StandardCopyOption.REPLACE_EXISTING);
            Path tmp = p.resolveSibling(p.getFileName() + ".tmp");
            Files.writeString(tmp, text, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            ElementsShieldWall.LOGGER.error("[ShieldWall] Could not write {}: {}", p, e.toString());
        }
    }

    public static Path backupOf(Path p) {
        return p.resolveSibling(p.getFileName() + ".bak");
    }

    public static void delete(Path p) {
        try {
            Files.deleteIfExists(p);
            Files.deleteIfExists(backupOf(p));
        } catch (IOException ignored) {
        }
    }
}
