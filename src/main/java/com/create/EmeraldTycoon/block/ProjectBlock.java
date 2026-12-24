package com.create.EmeraldTycoon.block;

import com.create.EmeraldTycoon.block.entity.MarketLinkHelper;
import com.create.EmeraldTycoon.block.entity.ProjectBlockEntity;
import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.menu.ProjectMenu;
import com.create.EmeraldTycoon.registry.ModBlockEntities;
import com.mojang.serialization.MapCodec;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import javax.annotation.Nullable;

/** Village Project Block: a priority queue of Create schematics that assigned villagers build from village stock. */
public class ProjectBlock extends BaseEntityBlock {
    public static final MapCodec<ProjectBlock> CODEC = simpleCodec(ProjectBlock::new);

    public ProjectBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ProjectBlockEntity(pos, state);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level instanceof ServerLevel serverLevel && placer instanceof ServerPlayer player
                && MarketLinkHelper.findNearestMarketPos(serverLevel, pos) == null) {
            player.displayClientMessage(Component.literal("Warning: Project Block is out of range of any General Market ("
                    + EmeraldTycoonConfig.MARKET_LINK_RADIUS.get() + " blocks). It stays paused until one is in range.")
                    .withStyle(ChatFormatting.YELLOW), true);
        }
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hitResult) {
        if (player instanceof ServerPlayer serverPlayer && level.getBlockEntity(pos) instanceof ProjectBlockEntity) {
            BlockPos at = pos.immutable();
            serverPlayer.openMenu(
                    new SimpleMenuProvider(
                            (id, inventory, p) -> new ProjectMenu(id, inventory, at),
                            Component.translatable("block.emeraldtycoon.project_block")),
                    buf -> buf.writeBlockPos(at));
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && level instanceof ServerLevel serverLevel
                && level.getBlockEntity(pos) instanceof ProjectBlockEntity project) {
            project.onBroken(serverLevel);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return createTickerHelper(type, ModBlockEntities.PROJECT_BLOCK.get(), ProjectBlockEntity::serverTick);
    }
}
