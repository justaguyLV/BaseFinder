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
    private static final double BLOCK_WEIGHT = 0.05; // one "artificial" block
    private static final double BLOCK_CAP = 6.0;     // max score a single chunk can get from plain blocks
    private static final int BLOCK_BUDGET = 6;       // chunks whose blocks we scan per pass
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
    private static Set<Block> artificial;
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
        Set<String> exact = Set.of(
            "observer", "piston", "sticky_piston", "comparator", "repeater", "redstone_lamp", "note_block",
            "target", "slime_block", "honey_block", "iron_block", "gold_block", "diamond_block",
            "emerald_block", "netherite_block", "lapis_block", "redstone_block", "quartz_block",
            "quartz_pillar", "quartz_bricks", "smooth_quartz", "lodestone", "respawn_anchor",
            "daylight_detector");
        Set<Block> set = new HashSet<>();
        for (Block b : BuiltInRegistries.BLOCK) {
            String p = BuiltInRegistries.BLOCK.getKey(b).getPath();
            if (p.endsWith("_concrete") || p.endsWith("_stained_glass") || p.endsWith("_stained_glass_pane")
                || p.endsWith("_glazed_terracotta") || p.startsWith("waxed_") || exact.contains(p)) {
                set.add(b);
            }
        }
        artificial = set;
    }

    private static Info scanBlocks(LevelChunk chunk, int cx, int cz) {
        Info info = new Info();
        LevelChunkSection[] sections = chunk.getSections();
        int minSection = chunk.getMinSection();
        for (int i = 0; i < sections.length; i++) {
            LevelChunkSection sec = sections[i];
            if (sec == null || sec.hasOnlyAir()) continue;
            if (!sec.maybeHas(st -> artificial.contains(st.getBlock()))) continue;
            int baseY = (minSection + i) * 16;
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        BlockState st = sec.getBlockState(x, y, z);
                        if (artificial.contains(st.getBlock())) {
                            if (info.s >= BLOCK_CAP) return info;
                            info.add("blocks", BLOCK_WEIGHT, cx * 16 + x, baseY + y, cz * 16 + z);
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
                    blockCache.put(ck, scanBlocks(chunk, cx, cz));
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
        for (Entity e : level.getEntities((Entity) null,
            new AABB(px - reach, -2048, pz - reach, px + reach, 2048, pz + reach))) {
            if (e instanceof Player) continue;
            var key = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType());
            if (key == null) continue;
            String p = key.getPath();
            double w = Weights.entity(p);
            if (w <= 0) {
                if (!e.hasCustomName()) continue;
                w = 0.5;
                p = "named_mob";
            }
            if (!overworld && Weights.isLoot(p)) w *= 0.5;
            long ck = pack((int) Math.floor(e.getX()) >> 4, (int) Math.floor(e.getZ()) >> 4);
            data.computeIfAbsent(ck, k -> new Info()).add(p, w, e.getX(), e.getY(), e.getZ());
        }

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
            if (tot.s < Config.threshold) continue;
            if (nearNatural(natural, cx, cz)) continue; // village / dungeon / vault / ancient city nearby
            String summary = tot.kinds.entrySet().stream()
                .sorted((x, y) -> y.getValue() - x.getValue())
                .limit(4)
                .map(e -> e.getKey() + " x" + e.getValue())
                .collect(Collectors.joining(", "));
            out.add(new Cand(tot.s, (int) Math.round(tot.sx / tot.s), (int) Math.round(tot.sy / tot.s),
                (int) Math.round(tot.sz / tot.s), summary));
        }
        out.sort((a, b) -> Double.compare(b.score(), a.score()));
        return out;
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
