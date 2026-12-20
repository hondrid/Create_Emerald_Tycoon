package com.create.EmeraldTycoon.block;

import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;
import com.create.EmeraldTycoon.block.entity.MarketLinkHelper;
import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.menu.ManagementMenu;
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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import javax.annotation.Nullable;

/**
 * Village Management Block. It has no block entity: when used it finds the nearest General Market
 * (same link radius as Import/Export blocks) and opens the management screen for that village.
 */
public class ManagementBlock extends Block {
    public static final MapCodec<ManagementBlock> CODEC = simpleCodec(ManagementBlock::new);

    public ManagementBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return CODEC;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level instanceof ServerLevel serverLevel
                && placer instanceof ServerPlayer player
                && MarketLinkHelper.findNearestMarketPos(serverLevel, pos) == null) {
            int range = EmeraldTycoonConfig.MARKET_LINK_RADIUS.get();
            player.displayClientMessage(
                    Component.literal("Warning: Management Block is out of range of any General Market (" + range
                            + " blocks). It will not open until one is in range.")
                            .withStyle(ChatFormatting.YELLOW),
                    true
            );
        }
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hitResult) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (!(level instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer serverPlayer)) {
            return InteractionResult.PASS;
        }

        BlockPos marketPos = MarketLinkHelper.findNearestMarketPos(serverLevel, pos);
        if (marketPos == null
                || !serverLevel.isLoaded(marketPos)
                || !(serverLevel.getBlockEntity(marketPos) instanceof GeneralMarketBlockEntity marketBE)) {
            serverPlayer.displayClientMessage(
                    Component.literal("No General Market within " + EmeraldTycoonConfig.MARKET_LINK_RADIUS.get()
                            + " blocks of this Management Block.")
                            .withStyle(ChatFormatting.YELLOW),
                    true
            );
            return InteractionResult.CONSUME;
        }

        BlockPos at = pos.immutable();
        BlockPos market = marketPos.immutable();
        serverPlayer.openMenu(
                new SimpleMenuProvider(
                        (id, inventory, p) -> new ManagementMenu(id, inventory, at, market),
                        Component.translatable("block.emeraldtycoon.management_block")),
                buf -> {
                    buf.writeBlockPos(at);
                    buf.writeBlockPos(market);
                });

        // Sync after openMenu so the client's menu exists when the data arrives
        if (serverPlayer.containerMenu instanceof ManagementMenu menu) {
            VillageEconomy economy = marketBE.syncAndGetEconomy(serverLevel);
            menu.syncToPlayer(serverPlayer, economy, serverLevel,
                    economy == null ? "No linked village within range." : "");
        }
        return InteractionResult.CONSUME;
    }
}
