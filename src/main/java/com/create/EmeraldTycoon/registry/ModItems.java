package com.create.EmeraldTycoon.registry;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModItems {
    public static final DeferredRegister.Items ITEMS =
            DeferredRegister.createItems(EmeraldTycoonMain.MODID);

    // 1/9 of an Emerald (1 fragment)
    public static final DeferredItem<Item> EMERALD_FRAGMENT = ITEMS.registerSimpleItem(
            "emerald_fragment",
            new Item.Properties().rarity(Rarity.COMMON)
    );

    // 18 Emeralds = 9 * 2 (162 fragments)
    public static final DeferredItem<Item> ENCHANTED_EMERALD_BLOCK = ITEMS.registerSimpleItem(
            "enchanted_emerald_block",
            new Item.Properties().rarity(Rarity.UNCOMMON)
    );

    // 64 Emeralds = 9 * 7 + 1 (576 fragments)
    public static final DeferredItem<Item> COMPRESSED_EMERALD_BLOCK = ITEMS.registerSimpleItem(
            "compressed_emerald_block",
            new Item.Properties().rarity(Rarity.RARE)
    );

    // Enchanted Compressed Emerald Block: 128 Emeralds = 2 * 64 (1,152 fragments)
    public static final DeferredItem<Item> ECE_BLOCK = ITEMS.registerSimpleItem(
            "ece_block",
            new Item.Properties().rarity(Rarity.EPIC)
    );

    private ModItems() {}

    public static void register(IEventBus modEventBus) {
        ITEMS.register(modEventBus);
    }
}