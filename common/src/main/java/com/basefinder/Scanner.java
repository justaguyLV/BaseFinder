package com.basefinder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;

/** Finds clusters of player-made things in the chunks the server has sent us. */
final class Scanner {
    private static final double BLOCK_CAP = 6.0;     // max score a single chunk can get from plain blocks
    private static final int BLOCK_BUDGET = 10;      // chunks whose blocks we scan per pass
    private static final int BLOCK_REFRESH = 150;    // passes (~5 min) before a chunk is scanned again

    static final class Info {
        double s;
        double sx;
        double sy;
        double sz;
        final Map<String, Integer> kinds = new HashMap<>();

        void add(String kind, double w, double x, double y, double z) {
            s += w;
            sx += x * w;
            sy += y * w;
            sz += z * w;
            kinds.merge(kind, 1, Integer::sum);
        }

        void merge(Info o) {
            s += o.s;
            sx += o.sx;
            sy += o.sy;
            sz += o.sz;
            o.kinds.forEach((k, v) -> kinds.merge(k, v, Integer::sum));
        }
    }

    record Cand(double score, int x, int y, int z, String summary) {}

    static int loadedChunks;

    private static final Map<Long, Info> blockCache = new HashMap<>();
    private static final Map<Long, Integer> blockAge = new HashMap<>();
    private record BW(double w, String kind) {}

    private static final Set<String> PEN_ANIMALS =
        Set.of("cow", "sheep", "pig", "chicken", "horse", "donkey", "mule");

    private static Map<Block, BW> artificial;

    /** Per-chunk score from the last scan (without neighbours), used by /basefinder map. */
    private static final Map<Long, Double> heat = new HashMap<>();
    private static int heatCx;
    private static int heatCz;
    private static String lastDim = "";
    private static int pass = 0;

    private Scanner() {}

    static void reset() {
        blockCache.clear();
        blockAge.clear();
        lastDim = "";
    }

    static String dimName(Level l) {
        if (l.dimension().equals(Level.NETHER)) return "Nether";
        if (l.dimension().equals(Level.END)) return "End";
        return "Overworld";
    }

    private static void initArtificial() {
        if (artificial != null) return;
        Map<String, Double> exact = new HashMap<>();
        for (String n : new String[] {"observer", "piston", "sticky_piston", "comparator", "repeater",
            "redstone_lamp", "note_block", "target", "daylight_detector", "tnt"}) {
            exact.put(n, 0.08);
        }
        for (String n : new String[] {"iron_block", "gold_block", "diamond_block", "emerald_block",
            "netherite_block", "lapis_block", "redstone_block", "slime_block", "honey_block", "lodestone",
            "respawn_anchor"}) {
            exact.put(n, 0.15);
        }
        for (String n : new String[] {"quartz_block", "quartz_pillar", "quartz_bricks", "smooth_quartz",
            "glass", "beehive"}) {
            exact.put(n, 0.05);
        }
        Map<Block, BW> map = new HashMap<>();
        for (Block b : BuiltInRegistries.BLOCK) {
            String p = BuiltInRegistries.BLOCK.getKey(b).getPath();
            if (p.endsWith("_concrete")) {
                map.put(b, new BW(0.05, "concrete"));
            } else if (p.endsWith("_stained_glass") || p.endsWith("_stained_glass_pane")) {
                map.put(b, new BW(0.05, "stained_glass"));
            } else if (p.endsWith("_glazed_terracotta")) {
                map.put(b, new BW(0.05, "glazed_terracotta"));
            } else if (p.startsWith("waxed_")) {
                map.put(b, new BW(0.05, "waxed"));
            } else if (exact.containsKey(p)) {
                map.put(b, new BW(exact.get(p), p));
            }
        }
        artificial = map;
    }

    private static Info scanBlocks(LevelChunk chunk, int cx, int cz, int minY) {
        Info info = new Info();
        LevelChunkSection[] sections = chunk.getSections();
        for (int i = 0; i < sections.length; i++) {
            LevelChunkSection sec = sections[i];
            if (sec == null || sec.hasOnlyAir()) continue;
            if (!sec.maybeHas(st -> artificial.containsKey(st.getBlock()))) continue;
            int baseY = minY + i * 16;
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        BlockState st = sec.getBlockState(x, y, z);
                        BW bw = artificial.get(st.getBlock());
                        if (bw != null) {
                            if (info.s >= BLOCK_CAP) return info;
                            info.add(bw.kind(), bw.w(), cx * 16 + x, baseY + y, cz * 16 + z);
                        }
                    }
                }
            }
        }
        return info;
    }

    static List<Cand> scan(Minecraft mc) {
        initArtificial();
        ClientLevel level = mc.level;
        String dim = dimName(level);
        if (!dim.equals(lastDim)) {
            reset();
            lastDim = dim;
        }
        boolean overworld = dim.equals("Overworld");
        int r = Config.radius;
        BlockPos pp = mc.player.blockPosition();
        int pcx = pp.getX() >> 4;
        int pcz = pp.getZ() >> 4;
        pass++;
        int minY = level.dimensionType().minY();

        Map<Long, Info> data = new HashMap<>();
        Set<Long> natural = new HashSet<>();
        int budget = BLOCK_BUDGET;
        int loaded = 0;

        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                int cx = pcx + dx;
                int cz = pcz + dz;
                if (!level.hasChunk(cx, cz)) continue;
                loaded++;
                long ck = pack(cx, cz);
                LevelChunk chunk = level.getChunk(cx, cz);

                for (BlockEntity be : new ArrayList<>(chunk.getBlockEntities().values())) {
                    var key = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType());
                    if (key == null) continue;
                    String p = key.getPath();
                    if (Weights.isNatural(p)) {
                        natural.add(ck);
                        continue;
                    }
                    double w = Weights.blockEntity(p);
                    if (w <= 0) continue;
                    if (!overworld && Weights.isLoot(p)) w *= 0.5;
                    BlockPos bp = be.getBlockPos();
                    data.computeIfAbsent(ck, k -> new Info()).add(p, w, bp.getX(), bp.getY(), bp.getZ());
                }

                Integer age = blockAge.get(ck);
                if (budget > 0 && (age == null || pass - age > BLOCK_REFRESH)) {
                    blockCache.put(ck, scanBlocks(chunk, cx, cz, minY));
                    blockAge.put(ck, pass);
                    budget--;
                }
                Info bi = blockCache.get(ck);
                if (bi != null && bi.s > 0) data.computeIfAbsent(ck, k -> new Info()).merge(bi);
            }
        }
        loadedChunks = loaded;

        // Forget cached chunks that are far away.
        blockCache.keySet().removeIf(k -> Math.abs(unpackX(k) - pcx) > r + 2 || Math.abs(unpackZ(k) - pcz) > r + 2);
        blockAge.keySet().removeIf(k -> !blockCache.containsKey(k));

        // Entities (item frames, armor stands, chest boats, name-tagged mobs...).
        double px = mc.player.getX();
        double pz = mc.player.getZ();
        double reach = r * 16.0;
        Map<Long, Map<String, Integer>> pens = new HashMap<>();
        for (Entity e : level.getEntities((Entity) null,
            new AABB(px - reach, -2048, pz - reach, px + reach, 2048, pz + reach))) {
            if (e instanceof Player) continue;
            var key = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType());
            if (key == null) continue;
            String p = key.getPath();
            long ck = pack((int) Math.floor(e.getX()) >> 4, (int) Math.floor(e.getZ()) >> 4);
            if (PEN_ANIMALS.contains(p) || p.equals("villager")) {
                pens.computeIfAbsent(ck, k -> new HashMap<>()).merge(p, 1, Integer::sum);
            }
            double w = Weights.entity(p);
            if (w <= 0) {
                if (!e.hasCustomName()) continue;
                w = 0.5;
                p = "named_mob";
            }
            if (!overworld && Weights.isLoot(p)) w *= 0.5;
            data.computeIfAbsent(ck, k -> new Info()).add(p, w, e.getX(), e.getY(), e.getZ());
        }

        // Animal pens and villager halls: many of the same mob packed into one chunk.
        for (Map.Entry<Long, Map<String, Integer>> en : pens.entrySet()) {
            for (Map.Entry<String, Integer> m : en.getValue().entrySet()) {
                boolean villager = m.getKey().equals("villager");
                int n = m.getValue();
                if (n < (villager ? 3 : 8)) continue;
                int ccx = unpackX(en.getKey());
                int ccz = unpackZ(en.getKey());
                data.computeIfAbsent(en.getKey(), k -> new Info())
                    .add(villager ? "villager_hall" : "animal_pen", Math.min(3.0, 0.2 * n),
                        ccx * 16 + 8, mc.player.getY(), ccz * 16 + 8);
            }
        }

        heat.clear();
        for (Map.Entry<Long, Info> en : data.entrySet()) heat.put(en.getKey(), en.getValue().s);
        heatCx = pcx;
        heatCz = pcz;

        // Score every chunk together with its 8 neighbours.
        List<Cand> out = new ArrayList<>();
        for (long k : data.keySet()) {
            int cx = unpackX(k);
            int cz = unpackZ(k);
            Info tot = new Info();
            for (int a = -1; a <= 1; a++) {
                for (int b = -1; b <= 1; b++) {
                    Info d = data.get(pack(cx + a, cz + b));
                    if (d != null) tot.merge(d);
                }
            }
            // Many different kinds of player-made things together = much more likely a real base.
            double score = tot.s * (tot.kinds.size() >= 4 ? 1.25 : 1.0);
            if (score < Config.threshold) continue;
            if (nearNatural(natural, cx, cz)) continue; // village / dungeon / vault / ancient city nearby
            String summary = tot.kinds.entrySet().stream()
                .sorted((x, y) -> y.getValue() - x.getValue())
                .limit(4)
                .map(e -> e.getKey() + " x" + e.getValue())
                .collect(Collectors.joining(", "));
            out.add(new Cand(score, (int) Math.round(tot.sx / tot.s), (int) Math.round(tot.sy / tot.s),
                (int) Math.round(tot.sz / tot.s), summary));
        }
        out.sort((a, b) -> Double.compare(b.score(), a.score()));
        return out;
    }

    /** Chat-friendly top-down heat map of the last scan (north is up, + is you). */
    static List<String> heatMap() {
        List<String> lines = new ArrayList<>();
        int R = 8;
        for (int dz = -R; dz <= R; dz++) {
            StringBuilder sb = new StringBuilder();
            for (int dx = -R; dx <= R; dx++) {
                if (dx == 0 && dz == 0) {
                    sb.append("\u00a7b+");
                    continue;
                }
                Double v = heat.get(pack(heatCx + dx, heatCz + dz));
                if (v == null || v <= 0) {
                    sb.append("\u00a78\u00b7");
                } else if (v < Config.threshold * 0.25) {
                    sb.append("\u00a7a\u25a0");
                } else if (v < Config.threshold * 0.6) {
                    sb.append("\u00a7e\u25a0");
                } else if (v < Config.threshold) {
                    sb.append("\u00a76\u25a0");
                } else {
                    sb.append("\u00a7c\u25a0");
                }
            }
            lines.add(sb.toString());
        }
        return lines;
    }

    private static boolean nearNatural(Set<Long> natural, int cx, int cz) {
        for (int a = -2; a <= 2; a++) {
            for (int b = -2; b <= 2; b++) {
                if (natural.contains(pack(cx + a, cz + b))) return true;
            }
        }
        return false;
    }

    private static long pack(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    private static int unpackX(long k) {
        return (int) (k >> 32);
    }

    private static int unpackZ(long k) {
        return (int) k;
    }
}
