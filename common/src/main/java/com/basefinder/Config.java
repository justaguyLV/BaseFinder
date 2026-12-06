package com.basefinder;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;

/** User settings, saved to config/basefinder/config.properties. */
final class Config {
    static boolean enabled = true;
    static boolean players = true;
    static boolean hud = true;
    static int threshold = 8;
    static int radius = 16;
    static int volume = 100;
    static final Set<String> friends = new HashSet<>();

    private Config() {}

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("basefinder").resolve("config.properties");
    }

    static void load() {
        Path f = file();
        if (!Files.exists(f)) return;
        try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
            Properties p = new Properties();
            p.load(r);
            enabled = Boolean.parseBoolean(p.getProperty("enabled", "true"));
            players = Boolean.parseBoolean(p.getProperty("players", "true"));
            hud = Boolean.parseBoolean(p.getProperty("hud", "true"));
            threshold = clamp(parse(p.getProperty("threshold"), 8), 1, 200);
            radius = clamp(parse(p.getProperty("radius"), 16), 4, 32);
            volume = clamp(parse(p.getProperty("volume"), 100), 0, 100);
            friends.clear();
            for (String s : p.getProperty("friends", "").split(",")) {
                if (!s.isBlank()) friends.add(s.trim().toLowerCase(Locale.ROOT));
            }
        } catch (IOException ignored) {
        }
    }

    static void save() {
        try {
            Path f = file();
            Files.createDirectories(f.getParent());
            Properties p = new Properties();
            p.setProperty("enabled", String.valueOf(enabled));
            p.setProperty("players", String.valueOf(players));
            p.setProperty("hud", String.valueOf(hud));
            p.setProperty("threshold", String.valueOf(threshold));
            p.setProperty("radius", String.valueOf(radius));
            p.setProperty("volume", String.valueOf(volume));
            p.setProperty("friends", String.join(",", friends));
            try (Writer w = Files.newBufferedWriter(f, StandardCharsets.UTF_8)) {
                p.store(w, "BaseFinder settings");
            }
        } catch (IOException ignored) {
        }
    }

    private static int parse(String s, int def) {
        try {
            return s == null ? def : Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
