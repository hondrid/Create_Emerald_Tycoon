package com.create.EmeraldTycoon.registry;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModBlockEntities {
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, EmeraldTycoonMain.MODID);

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<GeneralMarketBlockEntity>> GENERAL_MARKET =
            BLOCK_ENTITIES.register(
                    "general_market",
                    () -> BlockEntityType.Builder.of(
                            GeneralMarketBlockEntity::new,
                            ModBlocks.GENERAL_MARKET_BLOCK.get()
                    ).build(null)
            );

    private ModBlockEntities() {}

    public static void register(IEventBus modEventBus) {
        BLOCK_ENTITIES.register(modEventBus);
    }
}