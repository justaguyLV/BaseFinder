package com.basefinder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;

/** Bases found so far, kept per server and saved to config/basefinder/bases-<server>.txt. */
final class Store {
    static final class Base {
        final String dim;
        final int x;
        final int y;
        final int z;
        int score;

        Base(String dim, int x, int y, int z, int score) {
            this.dim = dim;
            this.x = x;
            this.y = y;
            this.z = z;
            this.score = score;
        }
    }

    static final List<Base> bases = new ArrayList<>();
    private static String server = "singleplayer";

    private Store() {}

    static void switchServer(String id) {
        String s = id == null ? "" : id.replaceAll("[^A-Za-z0-9._-]", "_");
        server = s.isEmpty() ? "unknown" : s;
        bases.clear();
        load();
    }

    /** 1 = LOW, 2 = MEDIUM, 3 = HIGH, relative to the current threshold. */
    static int level(double score) {
        double r = score / Math.max(1, Config.threshold);
        return r >= 4 ? 3 : (r >= 2 ? 2 : 1);
    }

    static Base nearest(String dim, double x, double z, double max) {
        Base best = null;
        double bestD = max * max;
        for (Base b : bases) {
            if (!b.dim.equals(dim)) continue;
            double dx = b.x - x;
            double dz = b.z - z;
            double d = dx * dx + dz * dz;
            if (d <= bestD) {
                bestD = d;
                best = b;
            }
        }
        return best;
    }

    static void add(Base b) {
        bases.add(b);
        save();
    }

    static void remove(int index) {
        if (index >= 0 && index < bases.size()) {
            bases.remove(index);
            save();
        }
    }

    static void clear() {
        bases.clear();
        save();
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("basefinder").resolve("bases-" + server + ".txt");
    }

    static void save() {
        try {
            Path f = file();
            Files.createDirectories(f.getParent());
            StringBuilder sb = new StringBuilder();
            for (Base b : bases) {
                sb.append(b.dim).append('|').append(b.x).append('|').append(b.y).append('|')
                    .append(b.z).append('|').append(b.score).append('\n');
            }
            Files.writeString(f, sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
    }

    private static void load() {
        Path f = file();
        if (!Files.exists(f)) return;
        try {
            for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                String[] p = line.split("\\|");
                if (p.length < 5) continue;
                try {
                    bases.add(new Base(p[0], Integer.parseInt(p[1]), Integer.parseInt(p[2]),
                        Integer.parseInt(p[3]), Integer.parseInt(p[4])));
                } catch (NumberFormatException ignored) {
                }
            }
        } catch (IOException ignored) {
        }
    }
}
