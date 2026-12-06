package com.basefinder;

/** How much each kind of block entity / entity says "a player lives here". */
final class Weights {
    private Weights() {}

    static double blockEntity(String p) {
        switch (p) {
            case "chest":
            case "trapped_chest":
            case "barrel":
            case "furnace":
            case "blast_furnace":
            case "smoker":
            case "brewing_stand":
            case "bed":
            case "enchanting_table":
                return 1.0;
            case "hopper":
                return 0.7;
            case "dispenser":
            case "dropper":
                return 0.5;
            case "ender_chest":
                return 2.0;
            case "shulker_box":
                return 3.0;
            case "beacon":
                return 6.0;
            case "conduit":
                return 2.0;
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

    static double entity(String p) {
        switch (p) {
            case "item_frame":
            case "glow_item_frame":
                return 0.6;
            case "armor_stand":
                return 0.8;
            case "painting":
                return 0.3;
            case "chest_minecart":
                return 0.3;
            case "hopper_minecart":
                return 0.5;
            default:
                if (p.endsWith("chest_boat") || p.endsWith("chest_raft")) return 1.0;
                return 0.0;
        }
    }

    /** Block entities that only exist in naturally generated places (villages, dungeons, vaults, ancient cities). */
    static boolean isNatural(String p) {
        return p.contains("spawner") || p.equals("vault") || p.equals("bell") || p.contains("sculk");
    }

    /** Loot chests and frames are common in Nether/End structures, so they count for less there. */
    static boolean isLoot(String p) {
        return p.equals("chest") || p.equals("trapped_chest") || p.equals("item_frame") || p.equals("glow_item_frame");
    }
}
