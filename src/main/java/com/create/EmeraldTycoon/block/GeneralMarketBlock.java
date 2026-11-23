package com.create.EmeraldTycoon.block;

import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;
import com.create.EmeraldTycoon.economy.CurrencyMath;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.mojang.serialization.MapCodec;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import javax.annotation.Nullable;

public class GeneralMarketBlock extends BaseEntityBlock {
    public static final MapCodec<GeneralMarketBlock> CODEC = simpleCodec(GeneralMarketBlock::new);

    public GeneralMarketBlock(Properties properties) {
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
        return new GeneralMarketBlockEntity(pos, state);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level instanceof ServerLevel serverLevel
                && level.getBlockEntity(pos) instanceof GeneralMarketBlockEntity marketBE) {
            boolean linked = marketBE.bindNearestBell(serverLevel);
            if (placer instanceof ServerPlayer player) {
                if (linked && marketBE.getLinkedBellPos() != null) {
                    BlockPos bell = marketBE.getLinkedBellPos();
                    player.displayClientMessage(
                            Component.literal("General Market linked to village bell at "
                                    + bell.getX() + ", " + bell.getY() + ", " + bell.getZ())
                                    .withStyle(ChatFormatting.GREEN),
                            true
                    );
                } else {
                    player.displayClientMessage(
                            Component.literal("Warning: No village bell within "
                                    + GeneralMarketBlockEntity.BELL_SEARCH_RADIUS
                                    + " blocks. Operating in standalone mode.")
                                    .withStyle(ChatFormatting.YELLOW),
                            true
                    );
                }
            }
        }
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level instanceof ServerLevel serverLevel
                && player instanceof ServerPlayer serverPlayer
                && level.getBlockEntity(pos) instanceof GeneralMarketBlockEntity marketBE) {
            // 1. Trigger lazy daily census, comfort, and market stock update
            VillageEconomy economy = marketBE.syncAndGetEconomy(serverLevel);

            // 2. Temporary status feedback until your MenuProvider is wired up
            if (economy != null) {
                serverPlayer.sendSystemMessage(Component.literal(
                        "Village Bank: " + CurrencyMath.formatEmeralds(economy.getEmeraldFragments())
                                + " | Villagers: " + economy.getVillagerCount()
                                + " | Comfort: " + String.format("%.2fx", economy.getComfortMultiplier())
                ));
            } else {
                serverPlayer.sendSystemMessage(Component.literal(
                        "Standalone Market (No Bell Linked) | Local Balance: "
                                + CurrencyMath.formatEmeralds(marketBE.getLocalFallbackFragments())
                ).withStyle(ChatFormatting.YELLOW));
            }

            // TODO: Open GeneralMarketMenu via serverPlayer.openMenu(menuProvider, buf -> buf.writeBlockPos(pos));
            return InteractionResult.CONSUME;
        }
        return InteractionResult.SUCCESS;
    }
}