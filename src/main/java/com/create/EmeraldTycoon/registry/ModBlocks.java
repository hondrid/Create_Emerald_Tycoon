package com.create.EmeraldTycoon.registry;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.block.DiplomacyBlock;
import com.create.EmeraldTycoon.block.ExportBlock;
import com.create.EmeraldTycoon.block.GeneralMarketBlock;
import com.create.EmeraldTycoon.block.ImportBlock;
import com.create.EmeraldTycoon.block.ManagementBlock;
import com.create.EmeraldTycoon.block.MarkerBlock;
import com.create.EmeraldTycoon.block.ProjectBlock;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Function;

public final class ModBlocks {
    public static final DeferredRegister.Blocks BLOCKS =
            DeferredRegister.createBlocks(EmeraldTycoonMain.MODID);

    public static final DeferredRegister.Items BLOCK_ITEMS =
            DeferredRegister.createItems(EmeraldTycoonMain.MODID);

    public static final DeferredBlock<GeneralMarketBlock> GENERAL_MARKET_BLOCK = registerBlockWithItem(
            "general_market",
            props -> new GeneralMarketBlock(props
                    .mapColor(MapColor.WOOD)
                    .instrument(NoteBlockInstrument.BASS)
                    .strength(2.5f, 6.0f)
                    .sound(SoundType.WOOD))
    );

    public static final DeferredBlock<ImportBlock> IMPORT_BLOCK = registerBlockWithItem(
            "import_block",
            props -> new ImportBlock(props
                    .mapColor(MapColor.METAL)
                    .instrument(NoteBlockInstrument.IRON_XYLOPHONE)
                    .strength(3.0f, 6.0f)
                    .sound(SoundType.METAL))
    );

    public static final DeferredBlock<ExportBlock> EXPORT_BLOCK = registerBlockWithItem(
            "export_block",
            props -> new ExportBlock(props
                    .mapColor(MapColor.METAL)
                    .instrument(NoteBlockInstrument.IRON_XYLOPHONE)
                    .strength(3.0f, 6.0f)
                    .sound(SoundType.METAL))
    );

    public static final DeferredBlock<ManagementBlock> MANAGEMENT_BLOCK = registerBlockWithItem(
            "management_block",
            props -> new ManagementBlock(props
                    .mapColor(MapColor.WOOD)
                    .instrument(NoteBlockInstrument.BASS)
                    .strength(2.5f, 6.0f)
                    .sound(SoundType.WOOD))
    );

    public static final DeferredBlock<DiplomacyBlock> DIPLOMACY_BLOCK = registerBlockWithItem(
            "diplomacy_block",
            props -> new DiplomacyBlock(props
                    .mapColor(MapColor.WOOD)
                    .instrument(NoteBlockInstrument.BASS)
                    .strength(2.5f, 6.0f)
                    .sound(SoundType.WOOD))
    );

    public static final DeferredBlock<MarkerBlock> CARAVAN_WAYPOINT = registerBlockWithItem(
            "caravan_waypoint",
            props -> new MarkerBlock(MarkerBlock.Kind.WAYPOINT, props
                    .mapColor(MapColor.STONE)
                    .strength(2.0f, 6.0f)
                    .sound(SoundType.STONE))
    );

    public static final DeferredBlock<MarkerBlock> INN_MARKER = registerBlockWithItem(
            "inn_marker",
            props -> new MarkerBlock(MarkerBlock.Kind.INN, props
                    .mapColor(MapColor.WOOD)
                    .instrument(NoteBlockInstrument.BASS)
                    .strength(2.0f, 6.0f)
                    .sound(SoundType.WOOD))
    );

    public static final DeferredBlock<ProjectBlock> PROJECT_BLOCK = registerBlockWithItem(
            "project_block",
            props -> new ProjectBlock(props
                    .mapColor(MapColor.WOOD)
                    .instrument(NoteBlockInstrument.BASS)
                    .strength(2.5f, 6.0f)
                    .sound(SoundType.WOOD))
    );

    private ModBlocks() {}

    private static <T extends Block> DeferredBlock<T> registerBlockWithItem(
            String name,
            Function<BlockBehaviour.Properties, T> blockFactory
    ) {
        DeferredBlock<T> block = BLOCKS.registerBlock(name, blockFactory);
        DeferredItem<BlockItem> ignored = BLOCK_ITEMS.registerSimpleBlockItem(
                name,
                block,
                new Item.Properties()
        );
        return block;
    }

    public static void register(IEventBus modEventBus) {
        BLOCKS.register(modEventBus);
        BLOCK_ITEMS.register(modEventBus);
    }
}