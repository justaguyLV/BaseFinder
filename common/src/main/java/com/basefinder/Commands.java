package com.basefinder;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.Locale;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;

/** /basefinder ... */
final class Commands {
    private Commands() {}

    private static void say(String s) {
        Alerts.chat("\u00a7a[BaseFinder] \u00a7f" + s);
    }

    private static String onOff(boolean b) {
        return b ? "\u00a7aON" : "\u00a7cOFF";
    }

    static void register(CommandDispatcher<FabricClientCommandSource> d) {
        d.register(ClientCommandManager.literal("basefinder")
            .then(ClientCommandManager.literal("toggle").executes(c -> {
                Config.enabled = !Config.enabled;
                Config.save();
                say("scanner " + onOff(Config.enabled));
                return 1;
            }))
            .then(ClientCommandManager.literal("status").executes(c -> {
                say("scanner " + onOff(Config.enabled) + " \u00a77| player alerts " + onOff(Config.players)
                    + " \u00a77| direction hud " + onOff(Config.hud));
                say("threshold " + Config.threshold + ", radius " + Config.radius + " chunks, volume "
                    + Config.volume + "%, chunks loaded " + Scanner.loadedChunks + ", bases " + Store.bases.size()
                    + ", friends " + Config.friends.size());
                return 1;
            }))
            .then(ClientCommandManager.literal("players").executes(c -> {
                Config.players = !Config.players;
                Config.save();
                say("player alerts " + onOff(Config.players));
                return 1;
            }))
            .then(ClientCommandManager.literal("hud").executes(c -> {
                Config.hud = !Config.hud;
                Config.save();
                say("direction hud " + onOff(Config.hud));
                return 1;
            }))
            .then(ClientCommandManager.literal("list").executes(c -> {
                if (Store.bases.isEmpty()) {
                    say("no bases found yet on this server");
                    return 1;
                }
                int from = Math.max(0, Store.bases.size() - 15);
                for (int i = from; i < Store.bases.size(); i++) {
                    Store.Base b = Store.bases.get(i);
                    Alerts.chat("\u00a77#" + (i + 1) + " \u00a7e" + b.x + ", " + b.y + ", " + b.z
                        + " \u00a77(" + b.dim + ", score " + b.score + ", " + Alerts.label(Store.level(b.score))
                        + "\u00a77)");
                }
                return 1;
            }))
            .then(ClientCommandManager.literal("map").executes(c -> {
                say("signal map (chunks around you, north = up) \u00a77\u00b7 none \u00a7a\u25a0 weak \u00a7e\u25a0 some \u00a76\u25a0 strong \u00a7c\u25a0 base");
                for (String line : Scanner.heatMap()) Alerts.chat(line);
                return 1;
            }))
            .then(ClientCommandManager.literal("top").executes(c -> {
                if (Store.bases.isEmpty()) {
                    say("no bases found yet on this server");
                    return 1;
                }
                java.util.List<Store.Base> sorted = new java.util.ArrayList<>(Store.bases);
                sorted.sort((a, b) -> b.score - a.score);
                for (int i = 0; i < Math.min(10, sorted.size()); i++) {
                    Store.Base b = sorted.get(i);
                    Alerts.chat("\u00a77#" + (i + 1) + " \u00a7e" + b.x + ", " + b.y + ", " + b.z
                        + " \u00a77(" + b.dim + ", score " + b.score + ", " + Alerts.label(Store.level(b.score))
                        + "\u00a77)");
                }
                return 1;
            }))
            .then(ClientCommandManager.literal("nearest").executes(c -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc.player == null || mc.level == null) return 0;
                Store.Base b = Store.nearest(Scanner.dimName(mc.level), mc.player.getX(), mc.player.getZ(),
                    Double.MAX_VALUE);
                if (b == null) {
                    say("no base known in this dimension");
                } else {
                    say("nearest base: \u00a7e" + b.x + ", " + b.y + ", " + b.z);
                }
                return 1;
            }))
            .then(ClientCommandManager.literal("copy").executes(c -> copy(-1))
                .then(ClientCommandManager.argument("n", IntegerArgumentType.integer(1, 1000))
                    .executes(c -> copy(IntegerArgumentType.getInteger(c, "n") - 1))))
            .then(ClientCommandManager.literal("remove")
                .then(ClientCommandManager.argument("n", IntegerArgumentType.integer(1, 1000))
                    .executes(c -> {
                        int i = IntegerArgumentType.getInteger(c, "n") - 1;
                        if (i >= Store.bases.size()) {
                            say("no base with that number");
                        } else {
                            Store.remove(i);
                            say("removed");
                        }
                        return 1;
                    })))
            .then(ClientCommandManager.literal("clear").executes(c -> {
                Store.clear();
                say("list cleared");
                return 1;
            }))
            .then(ClientCommandManager.literal("threshold")
                .then(ClientCommandManager.argument("n", IntegerArgumentType.integer(1, 200)).executes(c -> {
                    Config.threshold = IntegerArgumentType.getInteger(c, "n");
                    Config.save();
                    say("threshold = " + Config.threshold + " (lower = more sensitive)");
                    return 1;
                })))
            .then(ClientCommandManager.literal("radius")
                .then(ClientCommandManager.argument("n", IntegerArgumentType.integer(4, 32)).executes(c -> {
                    Config.radius = IntegerArgumentType.getInteger(c, "n");
                    Config.save();
                    say("radius = " + Config.radius + " chunks");
                    return 1;
                })))
            .then(ClientCommandManager.literal("volume")
                .then(ClientCommandManager.argument("n", IntegerArgumentType.integer(0, 100)).executes(c -> {
                    Config.volume = IntegerArgumentType.getInteger(c, "n");
                    Config.save();
                    say("volume = " + Config.volume + "%");
                    return 1;
                })))
            .then(ClientCommandManager.literal("friend")
                .then(ClientCommandManager.literal("add")
                    .then(ClientCommandManager.argument("name", StringArgumentType.word()).executes(c -> {
                        Config.friends.add(StringArgumentType.getString(c, "name").toLowerCase(Locale.ROOT));
                        Config.save();
                        say("friend added");
                        return 1;
                    })))
                .then(ClientCommandManager.literal("remove")
                    .then(ClientCommandManager.argument("name", StringArgumentType.word()).executes(c -> {
                        Config.friends.remove(StringArgumentType.getString(c, "name").toLowerCase(Locale.ROOT));
                        Config.save();
                        say("friend removed");
                        return 1;
                    })))
                .then(ClientCommandManager.literal("list").executes(c -> {
                    say("friends: " + (Config.friends.isEmpty() ? "none" : String.join(", ", Config.friends)));
                    return 1;
                })))
        );
    }

    private static int copy(int index) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return 0;
        Store.Base b;
        if (index < 0) {
            b = Store.nearest(Scanner.dimName(mc.level), mc.player.getX(), mc.player.getZ(), Double.MAX_VALUE);
        } else {
            b = index < Store.bases.size() ? Store.bases.get(index) : null;
        }
        if (b == null) {
            say("no base to copy");
            return 0;
        }
        mc.keyboardHandler.setClipboard(b.x + " " + b.y + " " + b.z);
        say("copied \u00a7e" + b.x + " " + b.y + " " + b.z);
        return 1;
    }
}
