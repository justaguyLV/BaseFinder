package com.basefinder;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * BaseFinder: scans the chunks the server sends you, scores clusters of
 * player-made block entities (chests, shulkers, furnaces, beds...) and alerts
 * you with a sound + coordinates when a cluster looks like a real base.
 */
public class BaseFinderClient implements ClientModInitializer {
    private static final int RADIUS = 16;          // chunks around you to scan
    private static final int SCAN_EVERY_TICKS = 40; // every 2 seconds
    private static final int MIN_BASE_DISTANCE = 64; // don't re-report the same base

    private static boolean enabled = true;
    private static boolean playerAlerts = true;
    private static int threshold = 8;

    private static final List<Base> bases = new ArrayList<>();
    private static final Map<UUID, Long> playerSeen = new HashMap<>();
    private int tick = 0;

    record Base(String dim, int x, int y, int z, int score) {}

    record Cand(long key, double score, double x, double y, double z) {}

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::onTick);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
            dispatcher.register(ClientCommandManager.literal("basefinder")
                .then(ClientCommandManager.literal("toggle").executes(c -> {
                    enabled = !enabled;
                    chat("\u00a7a[BaseFinder] \u00a7f" + (enabled ? "ON" : "OFF"));
                    return 1;
                }))
                .then(ClientCommandManager.literal("players").executes(c -> {
                    playerAlerts = !playerAlerts;
                    chat("\u00a7a[BaseFinder] \u00a7fplayer alerts " + (playerAlerts ? "ON" : "OFF"));
                    return 1;
                }))
                .then(ClientCommandManager.literal("list").executes(c -> {
                    if (bases.isEmpty()) {
                        chat("\u00a7a[BaseFinder] \u00a7fno bases found yet");
                    }
                    int from = Math.max(0, bases.size() - 10);
                    for (int i = from; i < bases.size(); i++) {
                        Base b = bases.get(i);
                        chat("\u00a77#" + (i + 1) + " \u00a7e" + b.x() + ", " + b.y() + ", " + b.z()
                            + " \u00a77(" + b.dim() + ", score " + b.score() + ")");
                    }
                    return 1;
                }))
                .then(ClientCommandManager.literal("clear").executes(c -> {
                    bases.clear();
                    chat("\u00a7a[BaseFinder] \u00a7flist cleared");
                    return 1;
                }))
                .then(ClientCommandManager.literal("threshold")
                    .then(ClientCommandManager.argument("n", IntegerArgumentType.integer(1, 200))
                        .executes(c -> {
                            threshold = IntegerArgumentType.getInteger(c, "n");
                            chat("\u00a7a[BaseFinder] \u00a7fthreshold = " + threshold);
                            return 1;
                        })))
            ));
    }

    private void onTick(Minecraft mc) {
        if (!enabled || mc.player == null || mc.level == null) return;
        if (++tick % SCAN_EVERY_TICKS != 0) return;
        try {
            scan(mc);
        } catch (Throwable t) {
            t.printStackTrace(); // never crash the game because of the scanner
        }
    }

    private void scan(Minecraft mc) {
        ClientLevel level = mc.level;
        BlockPos pp = mc.player.blockPosition();
        int pcx = pp.getX() >> 4;
        int pcz = pp.getZ() >> 4;

        Map<Long, double[]> data = new HashMap<>();
        Set<Long> natural = new HashSet<>();

        for (int dx = -RADIUS; dx <= RADIUS; dx++) {
            for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                int cx = pcx + dx;
                int cz = pcz + dz;
                if (!level.hasChunk(cx, cz)) continue;
                LevelChunk chunk = level.getChunk(cx, cz);
                long ck = pack(cx, cz);
                for (BlockEntity be : new ArrayList<>(chunk.getBlockEntities().values())) {
                    var key = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType());
                    if (key == null) continue;
                    String p = key.getPath();
                    if (isNatural(p)) {
                        natural.add(ck);
                        continue;
                    }
                    double w = weight(p);
                    if (w <= 0) continue;
                    BlockPos bp = be.getBlockPos();
                    double[] d = data.computeIfAbsent(ck, k -> new double[4]);
                    d[0] += w;
                    d[1] += bp.getX() * w;
                    d[2] += bp.getY() * w;
                    d[3] += bp.getZ() * w;
                }
            }
        }

        // Score each chunk together with its 8 neighbours.
        List<Cand> cands = new ArrayList<>();
        for (long k : data.keySet()) {
            int cx = unpackX(k);
            int cz = unpackZ(k);
            double s = 0, sx = 0, sy = 0, sz = 0;
            for (int a = -1; a <= 1; a++) {
                for (int b = -1; b <= 1; b++) {
                    double[] d = data.get(pack(cx + a, cz + b));
                    if (d == null) continue;
                    s += d[0];
                    sx += d[1];
                    sy += d[2];
                    sz += d[3];
                }
            }
            if (s >= threshold) cands.add(new Cand(k, s, sx / s, sy / s, sz / s));
        }
        cands.sort((a, b) -> Double.compare(b.score(), a.score()));

        String dim = dimName(level);
        for (Cand c : cands) {
            if (nearNatural(natural, unpackX(c.key()), unpackZ(c.key()))) continue; // village / spawner / vault nearby
            int bx = (int) Math.round(c.x());
            int by = (int) Math.round(c.y());
            int bz = (int) Math.round(c.z());
            boolean known = false;
            for (Base old : bases) {
                if (old.dim().equals(dim)) {
                    long ddx = old.x() - bx;
                    long ddz = old.z() - bz;
                    if (ddx * ddx + ddz * ddz < (long) MIN_BASE_DISTANCE * MIN_BASE_DISTANCE) {
                        known = true;
                        break;
                    }
                }
            }
            if (known) continue;
            Base b = new Base(dim, bx, by, bz, (int) Math.round(c.score()));
            bases.add(b);
            save(b);
            double dx = bx - mc.player.getX();
            double dz = bz - mc.player.getZ();
            int dist = (int) Math.sqrt(dx * dx + dz * dz);
            chat("\u00a7a[BaseFinder] \u00a7fBase likely at \u00a7e" + bx + ", " + by + ", " + bz
                + " \u00a77(" + dim + ", score " + b.score() + ", " + dist + " blocks away)");
            play(mc, SoundEvents.BELL_BLOCK, 1.0f);
            play(mc, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.3f);
        }

        if (playerAlerts) {
            long now = System.currentTimeMillis();
            for (Player p : level.players()) {
                if (p == mc.player) continue;
                UUID id = p.getUUID();
                Long last = playerSeen.get(id);
                if (last == null || now - last > 60_000L) {
                    chat("\u00a7c[BaseFinder] \u00a7fPlayer nearby: \u00a7e" + p.getName().getString()
                        + " \u00a77at " + (int) p.getX() + ", " + (int) p.getY() + ", " + (int) p.getZ());
                    play(mc, SoundEvents.ENDERMAN_TELEPORT, 0.8f);
                }
                playerSeen.put(id, now);
            }
        }
    }

    // Player-made block entities and how much each one says "someone lives here".
    private static double weight(String p) {
        switch (p) {
            case "chest":
            case "trapped_chest":
            case "barrel":
            case "furnace":
            case "blast_furnace":
            case "smoker":
            case "hopper":
            case "dispenser":
            case "dropper":
            case "brewing_stand":
            case "bed":
            case "enchanting_table":
                return 1.0;
            case "ender_chest":
                return 2.0;
            case "shulker_box":
                return 3.0;
            case "beacon":
                return 6.0;
            case "sign":
            case "hanging_sign":
            case "chiseled_bookshelf":
            case "decorated_pot":
            case "crafter":
            case "lectern":
            case "jukebox":
                return 0.5;
            default:
                return 0.0;
        }
    }

    // Block entities that mark naturally generated places (villages, dungeons, trial chambers).
    private static boolean isNatural(String p) {
        return p.contains("spawner") || p.equals("vault") || p.equals("bell");
    }

    private static boolean nearNatural(Set<Long> natural, int cx, int cz) {
        for (int a = -2; a <= 2; a++) {
            for (int b = -2; b <= 2; b++) {
                if (natural.contains(pack(cx + a, cz + b))) return true;
            }
        }
        return false;
    }

    private static String dimName(Level l) {
        if (l.dimension().equals(Level.NETHER)) return "Nether";
        if (l.dimension().equals(Level.END)) return "End";
        return "Overworld";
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

    private static void chat(String msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.displayClientMessage(Component.literal(msg), false);
    }

    private static void play(Minecraft mc, SoundEvent sound, float pitch) {
        mc.getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, 1.0f));
    }

    private static void save(Base b) {
        try {
            Path dir = FabricLoader.getInstance().getConfigDir().resolve("basefinder");
            Files.createDirectories(dir);
            String line = LocalDateTime.now() + " " + b.dim() + " " + b.x() + " " + b.y() + " " + b.z()
                + " score=" + b.score() + System.lineSeparator();
            Files.writeString(dir.resolve("bases.txt"), line, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {
        }
    }
}
