package com.create.EmeraldTycoon.block;

import com.create.EmeraldTycoon.block.entity.ExportBlockEntity;
import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.economy.CurrencyMath;
import com.create.EmeraldTycoon.registry.ModBlockEntities;
import com.mojang.serialization.MapCodec;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;

import javax.annotation.Nullable;

public class ExportBlock extends BaseEntityBlock {
    public static final MapCodec<ExportBlock> CODEC = simpleCodec(ExportBlock::new);
    public static final DirectionProperty FACING = BlockStateProperties.FACING;

    public ExportBlock(Properties properties) {
        super(properties);
        this.registerDefaultState(this.stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction attachedDir = context.getClickedFace().getOpposite();
        return this.defaultBlockState().setValue(FACING, attachedDir);
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ExportBlockEntity(pos, state);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level instanceof ServerLevel serverLevel && level.getBlockEntity(pos) instanceof ExportBlockEntity exportBE) {
            boolean linked = exportBE.refreshMarketLink(serverLevel);
            if (!linked && placer instanceof ServerPlayer player) {
                int range = EmeraldTycoonConfig.MARKET_LINK_RADIUS.get();
                player.displayClientMessage(
                        Component.literal("Warning: Export Block is out of range of any General Market (" + range + " blocks). Operating with local emerald buffer.")
                                .withStyle(ChatFormatting.YELLOW),
                        true
                );
            }
        }
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hitResult) {
        if (level instanceof ServerLevel serverLevel && level.getBlockEntity(pos) instanceof ExportBlockEntity exportBE) {
            boolean linked = exportBE.refreshMarketLink(serverLevel);
            long availableFragments = exportBE.getAvailableFragments(serverLevel);
            if (player instanceof ServerPlayer serverPlayer) {
                if (!linked) {
                    int range = EmeraldTycoonConfig.MARKET_LINK_RADIUS.get();
                    serverPlayer.displayClientMessage(
                            Component.literal("Export Block [Standalone - Out of Market Range (" + range + "m)] | Local Balance: "
                                    + CurrencyMath.formatEmeralds(availableFragments))
                                    .withStyle(ChatFormatting.GOLD),
                            true
                    );
                } else if (exportBE.areExportsBlocked(serverLevel)) {
                    serverPlayer.displayClientMessage(
                            Component.literal("Export Block [HALTED - Village Riot!] | Village Bank: "
                                    + CurrencyMath.formatEmeralds(availableFragments))
                                    .withStyle(ChatFormatting.RED),
                            true
                    );
                } else {
                    serverPlayer.displayClientMessage(
                            Component.literal("Export Block [Linked] | Village Bank: "
                                    + CurrencyMath.formatEmeralds(availableFragments))
                                    .withStyle(ChatFormatting.GREEN),
                            true
                    );
                }
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return createTickerHelper(type, ModBlockEntities.EXPORT_BLOCK.get(), ExportBlockEntity::serverTick);
    }
}