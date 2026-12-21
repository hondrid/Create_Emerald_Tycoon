package com.create.EmeraldTycoon.block;

import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;
import com.create.EmeraldTycoon.block.entity.MarketLinkHelper;
import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.diplomacy.DiplomacyService;
import com.create.EmeraldTycoon.menu.DiplomacyMenu;
import com.create.EmeraldTycoon.network.DiplomacyActionPayload;
import com.mojang.serialization.MapCodec;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/** Village Diplomacy Block: caravans and migrations for the village of the nearest General Market. */
public class DiplomacyBlock extends Block {
    public static final MapCodec<DiplomacyBlock> CODEC = simpleCodec(DiplomacyBlock::new);

    public DiplomacyBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return CODEC;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hitResult) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (!(level instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer serverPlayer)) {
            return InteractionResult.PASS;
        }
        if (serverLevel.dimension() != Level.OVERWORLD) {
            return refuse(serverPlayer, "Caravans and migrations only work in the Overworld.");
        }

        BlockPos marketPos = MarketLinkHelper.findNearestMarketPos(serverLevel, pos);
        if (marketPos == null
                || !serverLevel.isLoaded(marketPos)
                || !(serverLevel.getBlockEntity(marketPos) instanceof GeneralMarketBlockEntity)) {
            return refuse(serverPlayer, "No General Market within " + EmeraldTycoonConfig.MARKET_LINK_RADIUS.get()
                    + " blocks of this Diplomacy Block.");
        }

        BlockPos at = pos.immutable();
        BlockPos market = marketPos.immutable();
        serverPlayer.openMenu(
                new SimpleMenuProvider(
                        (id, inventory, p) -> new DiplomacyMenu(id, inventory, at, market),
                        Component.translatable("block.emeraldtycoon.diplomacy_block")),
                buf -> {
                    buf.writeBlockPos(at);
                    buf.writeBlockPos(market);
                });

        // Sync after openMenu so the client's menu exists when the data arrives
        if (serverPlayer.containerMenu instanceof DiplomacyMenu menu) {
            DiplomacyService.sync(serverPlayer, menu, DiplomacyActionPayload.NONE, "", false);
        }
        return InteractionResult.CONSUME;
    }

    private static InteractionResult refuse(ServerPlayer player, String message) {
        player.displayClientMessage(Component.literal(message).withStyle(ChatFormatting.YELLOW), true);
        return InteractionResult.CONSUME;
    }
}
