package com.tac5studios.elementsshieldwall.config;

import com.electronwill.nightconfig.core.Config;
import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.tac5studios.elementsshieldwall.ElementsShieldWall;
import net.neoforged.fml.loading.FMLPaths;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * A hand-written TOML file in config/elements_shieldwall/.
 * The first time, the default file (with all its comments) is copied out of the mod jar.
 * After that the owner's copy is read and never rewritten.
 */
public class TomlFile {

    private final String name;
    private Config data = Config.inMemory();
    private Config defaults = Config.inMemory();

    public TomlFile(String name) {
        this.name = name;
    }

    public String name() {
        return name;
    }

    public Path path() {
        return FMLPaths.CONFIGDIR.get().resolve(ElementsShieldWall.MOD_ID).resolve(name);
    }

    /** Copy the default if missing, then read the file. Returns false if it could not be read. */
    public boolean load() {
        Path p = path();
        defaults = readDefaults();
        try {
            if (!Files.exists(p)) {
                Files.createDirectories(p.getParent());
                try (InputStream in = ElementsShieldWall.class.getResourceAsStream("/defaults/" + name)) {
                    if (in == null) throw new IllegalStateException("default " + name + " missing from the jar");
                    Files.copy(in, p);
                }
            }
            try (CommentedFileConfig cfg = CommentedFileConfig.builder(p).build()) {
                cfg.load();
                data = Config.copy(cfg);
            }
            return true;
        } catch (Exception e) {
            ElementsShieldWall.LOGGER.error("[ShieldWall] Could not read {} ({}). Using built-in defaults.", p.getFileName(), e.getMessage());
            data = defaults;
            return false;
        }
    }

    /** The jar's own copy, used for any key the owner's file leaves out. */
    private Config readDefaults() {
        try (InputStream in = ElementsShieldWall.class.getResourceAsStream("/defaults/" + name)) {
            if (in == null) return Config.inMemory();
            Path tmp = Files.createTempFile("shieldwall", ".toml");
            try {
                Files.copy(in, tmp, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                try (CommentedFileConfig cfg = CommentedFileConfig.builder(tmp).build()) {
                    cfg.load();
                    return Config.copy(cfg);
                }
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (Exception e) {
            return Config.inMemory();
        }
    }

    private Object get(String key) {
        List<String> path = path(key);
        Object v = data.get(path);
        return v != null ? v : defaults.get(path);
    }

    /** a.b."c:d".e -> [a, b, c:d, e] (quoted parts keep their dots and colons). */
    static List<String> path(String key) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c == '"') quoted = !quoted;
            else if (c == '.' && !quoted) {
                out.add(cur.toString());
                cur.setLength(0);
            } else cur.append(c);
        }
        out.add(cur.toString());
        return out;
    }

    public String str(String key, String def) {
        return get(key) instanceof String s ? s : def;
    }

    public boolean bool(String key, boolean def) {
        return get(key) instanceof Boolean b ? b : def;
    }

    public int num(String key, int def) {
        return get(key) instanceof Number n ? n.intValue() : def;
    }

    public double dbl(String key, double def) {
        return get(key) instanceof Number n ? n.doubleValue() : def;
    }

    public boolean has(String key) {
        return data.contains(path(key)) || defaults.contains(path(key));
    }

    public List<String> strings(String key) {
        List<String> out = new ArrayList<>();
        if (get(key) instanceof List<?> l) for (Object o : l) if (o != null) out.add(String.valueOf(o));
        return out;
    }

    public List<Config> tables(String key) {
        List<Config> out = new ArrayList<>();
        if (get(key) instanceof List<?> l) for (Object o : l) if (o instanceof Config c) out.add(c);
        return out;
    }

    /** A sub-table, or an empty one. */
    public Config table(String key) {
        return get(key) instanceof Config c ? c : Config.inMemory();
    }
}
