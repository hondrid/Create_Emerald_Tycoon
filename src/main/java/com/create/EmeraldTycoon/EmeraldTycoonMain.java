package com.create.EmeraldTycoon;

import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.registry.ModBlockEntities;
import com.create.EmeraldTycoon.registry.ModBlocks;
import com.create.EmeraldTycoon.registry.ModItemTags;
import com.create.EmeraldTycoon.registry.ModItems;
import com.create.EmeraldTycoon.registry.ModMenuTypes;
import com.mojang.logging.LogUtils;
import net.minecraft.world.item.CreativeModeTabs;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import org.slf4j.Logger;

@Mod(EmeraldTycoonMain.MODID)
public class EmeraldTycoonMain {
	public static final String MODID = "emeraldtycoon";
    public static final Logger LOGGER = LogUtils.getLogger();

    public EmeraldTycoonMain(IEventBus modEventBus, ModContainer modContainer) {
        // 1. Register server configuration
        modContainer.registerConfig(ModConfig.Type.SERVER, EmeraldTycoonConfig.SPEC);

        // 2. Register items, blocks/block-items, and block entities in dependency order
        ModItems.register(modEventBus);
		ModBlocks.register(modEventBus);
        ModBlockEntities.register(modEventBus);
        ModMenuTypes.register(modEventBus);
        modEventBus.addListener((net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent event) -> {
            event.registerBlockEntity(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK,
                ModBlockEntities.IMPORT_BLOCK.get(), (input, side) -> input.getAutomationHandler());
            event.registerBlockEntity(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK,
                ModBlockEntities.EXPORT_BLOCK.get(), (export, side) -> export.getAutomationHandler());
        });

        // 3. Populate creative tabs
        modEventBus.addListener(this::addCreativeTabContents);

        LOGGER.info("Initialized {} mod.", MODID);
    }

    private void addCreativeTabContents(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) {
            event.accept(ModBlocks.GENERAL_MARKET_BLOCK);
            event.accept(ModBlocks.IMPORT_BLOCK);
            event.accept(ModBlocks.EXPORT_BLOCK);
            event.accept(ModBlocks.MANAGEMENT_BLOCK);
            event.accept(ModBlocks.DIPLOMACY_BLOCK);
            event.accept(ModBlocks.PROJECT_BLOCK);
            event.accept(ModBlocks.CARAVAN_WAYPOINT);
            event.accept(ModBlocks.INN_MARKER);
        } else if (event.getTabKey() == CreativeModeTabs.INGREDIENTS) {
            event.accept(ModItems.EMERALD_FRAGMENT);
            event.accept(ModItems.ENCHANTED_EMERALD_BLOCK);
            event.accept(ModItems.COMPRESSED_EMERALD_BLOCK);
            event.accept(ModItems.ECE_BLOCK);
        }
    }
}