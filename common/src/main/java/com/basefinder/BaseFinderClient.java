package com.basefinder;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

/**
 * BaseFinder: scans the chunks the server sends you, scores clusters of player-made things and
 * alerts you (sound + coordinates + direction arrow) when a cluster looks like a real base.
 */
public class BaseFinderClient implements ClientModInitializer {
    private static final int SCAN_EVERY = 40; // ticks (2 seconds)
    private static final int KNOWN_DIST = 64; // blocks: same base if closer than this

    private final Map<UUID, Long> seen = new HashMap<>();
    private int tick = 0;

    @Override
    public void onInitializeClient() {
        Config.load();
        ClientTickEvents.END_CLIENT_TICK.register(this::onTick);
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            ServerData sd = client.getCurrentServer();
            Store.switchServer(sd != null ? sd.ip : "singleplayer");
            Scanner.reset();
            seen.clear();
        });
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> Commands.register(dispatcher));
    }

    private void onTick(Minecraft mc) {
        if (mc.player == null || mc.level == null) return;
        Alerts.tick(mc);
        if (!Config.enabled) return;
        tick++;
        try {
            if (tick % SCAN_EVERY == 0) scan(mc);
            if (Config.hud && tick % 20 == 0) hud(mc);
        } catch (Throwable t) {
            t.printStackTrace(); // never crash the game because of the scanner
        }
    }

    private void scan(Minecraft mc) {
        ClientLevel level = mc.level;
        String dim = Scanner.dimName(level);

        for (Scanner.Cand c : Scanner.scan(mc)) {
            Store.Base known = null;
            for (Store.Base b : Store.bases) {
                if (!b.dim.equals(dim)) continue;
                long dx = b.x - c.x();
                long dz = b.z - c.z();
                if (dx * dx + dz * dz < (long) KNOWN_DIST * KNOWN_DIST) {
                    known = b;
                    break;
                }
            }
            int newScore = (int) Math.round(c.score());
            if (known == null) {
                Store.Base b = new Store.Base(dim, c.x(), c.y(), c.z(), newScore);
                Store.add(b);
                Alerts.base(mc, b, c.summary(), false, dim);
            } else if (newScore > known.score) {
                int oldLevel = Store.level(known.score);
                known.score = newScore;
                Store.save();
                if (Store.level(newScore) > oldLevel) Alerts.base(mc, known, c.summary(), true, dim);
            }
        }

        if (!Config.players) return;
        long now = System.currentTimeMillis();
        for (Player p : level.players()) {
            if (p == mc.player) continue;
            String name = p.getName().getString();
            if (Config.friends.contains(name.toLowerCase(java.util.Locale.ROOT))) continue;
            UUID id = p.getUUID();
            Long last = seen.get(id);
            if (last == null || now - last > 60_000L) {
                Alerts.player(mc, name, p.getX(), p.getY(), p.getZ(), Store.nearest(dim, p.getX(), p.getZ(), 80));
            }
            seen.put(id, now);
        }
    }

    /** Shows the nearest known base in the action bar with an arrow relative to where you look. */
    private void hud(Minecraft mc) {
        Store.Base b = Store.nearest(Scanner.dimName(mc.level), mc.player.getX(), mc.player.getZ(), Double.MAX_VALUE);
        if (b == null) return;
        double dx = b.x + 0.5 - mc.player.getX();
        double dz = b.z + 0.5 - mc.player.getZ();
        int dist = (int) Math.sqrt(dx * dx + dz * dz);
        float target = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float rel = Mth.wrapDegrees(target - mc.player.getYRot());
        String text = "\u00a7aBaseFinder \u00a7f" + arrow(rel) + " " + dist + "m \u00a7e" + b.x + " " + b.y + " "
            + b.z + " \u00a77" + Alerts.label(Store.level(b.score));
        mc.player.displayClientMessage(Component.literal(text), true);
    }

    private static String arrow(float rel) {
        int i = Math.round(rel / 45f);
        switch (i) {
            case 0:
                return "\u2191";
            case 1:
                return "\u2197";
            case 2:
                return "\u2192";
            case 3:
                return "\u2198";
            case -1:
                return "\u2196";
            case -2:
                return "\u2190";
            case -3:
                return "\u2199";
            default:
                return "\u2193";
        }
    }
}
