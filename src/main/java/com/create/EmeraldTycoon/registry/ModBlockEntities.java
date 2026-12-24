package com.create.EmeraldTycoon.registry;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.block.entity.ExportBlockEntity;
import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;
import com.create.EmeraldTycoon.block.entity.ImportBlockEntity;
import com.create.EmeraldTycoon.block.entity.ProjectBlockEntity;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModBlockEntities {
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, EmeraldTycoonMain.MODID);

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<GeneralMarketBlockEntity>> GENERAL_MARKET_BLOCK =
            BLOCK_ENTITIES.register(
                    "general_market",
                    () -> BlockEntityType.Builder.of(
                            GeneralMarketBlockEntity::new,
                            ModBlocks.GENERAL_MARKET_BLOCK.get()
                    ).build(null)
            );
    
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ImportBlockEntity>> IMPORT_BLOCK =
            BLOCK_ENTITIES.register(
                    "import_block",
                    () -> BlockEntityType.Builder.of(
                            ImportBlockEntity::new,
                            ModBlocks.IMPORT_BLOCK.get()
                    ).build(null)
            );
    
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ExportBlockEntity>> EXPORT_BLOCK =
            BLOCK_ENTITIES.register(
                    "export_block",
                    () -> BlockEntityType.Builder.of(
                    		ExportBlockEntity::new,
                            ModBlocks.EXPORT_BLOCK.get()
                    ).build(null)
            );

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ProjectBlockEntity>> PROJECT_BLOCK =
            BLOCK_ENTITIES.register(
                    "project_block",
                    () -> BlockEntityType.Builder.of(
                            ProjectBlockEntity::new,
                            ModBlocks.PROJECT_BLOCK.get()
                    ).build(null)
            );

    private ModBlockEntities() {}

    public static void register(IEventBus modEventBus) {
        BLOCK_ENTITIES.register(modEventBus);
    }
}