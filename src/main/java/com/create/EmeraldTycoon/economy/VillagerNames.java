package com.create.EmeraldTycoon.economy;

import java.util.UUID;

/**
 * Stable "random" names for villagers. The name is derived from the villager's UUID, so it never
 * needs to be stored, it survives restarts, and the same villager shows the same name everywhere.
 * 40 first names x 30 surnames = 1,200 combinations; extend the arrays freely (changing them
 * renames every existing villager).
 */
public final class VillagerNames {
    private VillagerNames() {}

    private static final String[] FIRST = {
            "Alder", "Bram", "Cedric", "Dorrit", "Edda", "Fenn", "Gwen", "Hobb", "Isolde", "Jory",
            "Kelda", "Lorne", "Maud", "Nell", "Osric", "Petra", "Quill", "Rurik", "Sable", "Tamsin",
            "Ulric", "Vesper", "Wren", "Xander", "Yara", "Zeb", "Ada", "Brom", "Clover", "Dunstan",
            "Elspeth", "Finch", "Garrick", "Hester", "Ivo", "Juniper", "Kit", "Lark", "Mabel", "Nolan"
    };

    private static final String[] LAST = {
            "Ashford", "Brook", "Cobb", "Dale", "Eld", "Fletcher", "Grove", "Hollow", "Ingram", "Kettle",
            "Loam", "Marsh", "Nettle", "Oakes", "Pike", "Quarry", "Reed", "Stone", "Thatch", "Underhill",
            "Vale", "Weaver", "Yarrow", "Thorn", "Mill", "Bell", "Hart", "Fenwick", "Sedge", "Tanner"
    };

    public static String nameFor(UUID id) {
        // splitmix64-style scramble so neighbouring UUIDs don't get neighbouring names
        long z = id.getMostSignificantBits() * 0x9E3779B97F4A7C15L + id.getLeastSignificantBits();
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        z ^= (z >>> 31);

        int first = (int) Math.floorMod(z, (long) FIRST.length);
        int last = (int) Math.floorMod(z >>> 20, (long) LAST.length);
        return FIRST[first] + " " + LAST[last];
    }

}
