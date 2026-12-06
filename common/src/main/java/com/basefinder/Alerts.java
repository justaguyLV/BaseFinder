package com.basefinder;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

/** Chat messages and sound patterns. */
final class Alerts {
    private static final class Ping {
        int delay;
        final SoundEvent sound;
        final float pitch;

        Ping(int delay, SoundEvent sound, float pitch) {
            this.delay = delay;
            this.sound = sound;
            this.pitch = pitch;
        }
    }

    private static final List<Ping> pending = new ArrayList<>();

    private Alerts() {}

    static void chat(String msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.displayClientMessage(Component.literal(msg), false);
    }

    static void tick(Minecraft mc) {
        if (pending.isEmpty()) return;
        Iterator<Ping> it = pending.iterator();
        while (it.hasNext()) {
            Ping p = it.next();
            if (--p.delay <= 0) {
                play(mc, p.sound, p.pitch);
                it.remove();
            }
        }
    }

    private static void play(Minecraft mc, SoundEvent sound, float pitch) {
        float vol = Config.volume / 100f;
        if (vol <= 0f) return;
        mc.getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, vol));
    }

    private static void queue(int delay, SoundEvent sound, float pitch) {
        pending.add(new Ping(delay, sound, pitch));
    }

    static String label(int level) {
        return level >= 3 ? "\u00a7cHIGH" : (level == 2 ? "\u00a76MEDIUM" : "\u00a7eLOW");
    }

    static void base(Minecraft mc, Store.Base b, String summary, boolean upgrade, String dim) {
        int lvl = Store.level(b.score);
        double dx = b.x - mc.player.getX();
        double dz = b.z - mc.player.getZ();
        int dist = (int) Math.sqrt(dx * dx + dz * dz);
        chat("\u00a7a[BaseFinder] \u00a7f" + (upgrade ? "Base upgraded" : "Base found")
            + " \u00a77[" + label(lvl) + "\u00a77] \u00a7e" + b.x + ", " + b.y + ", " + b.z
            + " \u00a77(" + dim + ", " + dist + " blocks)");
        if (summary != null && !summary.isEmpty()) chat("\u00a77   " + summary);
        queue(0, SoundEvents.BELL_BLOCK, 1.0f);
        if (lvl >= 2) queue(6, SoundEvents.BELL_BLOCK, 1.25f);
        if (lvl >= 3) {
            queue(12, SoundEvents.BELL_BLOCK, 1.5f);
            queue(18, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.5f);
        }
    }

    static void player(Minecraft mc, String name, double x, double y, double z, Store.Base nearBase) {
        double dx = x - mc.player.getX();
        double dz = z - mc.player.getZ();
        int dist = (int) Math.sqrt(dx * dx + dz * dz);
        String extra = nearBase == null ? ""
            : " \u00a7c- near base " + nearBase.x + ", " + nearBase.y + ", " + nearBase.z;
        chat("\u00a7c[BaseFinder] \u00a7fPlayer nearby: \u00a7e" + name + " \u00a77at "
            + (int) x + ", " + (int) y + ", " + (int) z + " (" + dist + " blocks)" + extra);
        queue(0, SoundEvents.ENDERMAN_TELEPORT, 0.8f);
        queue(5, SoundEvents.ENDERMAN_TELEPORT, 0.6f);
    }
}
