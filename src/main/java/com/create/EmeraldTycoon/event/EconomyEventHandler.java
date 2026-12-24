package com.create.EmeraldTycoon.event;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;
import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillageEconomySaveData;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.BlockEvent;

import java.util.UUID;

@EventBusSubscriber(modid = EmeraldTycoonMain.MODID)
public final class EconomyEventHandler {
    private EconomyEventHandler() {}

    @SubscribeEvent
    public static void onBellBroken(BlockEvent.BreakEvent event) {
        if (event.isCanceled()) {
            return;
        }
        LevelAccessor levelAccessor = event.getLevel();
        if (!(levelAccessor instanceof ServerLevel serverLevel)) {
            return;
        }

        BlockState state = event.getState();
        if (!state.is(Blocks.BELL)) {
            return;
        }

        BlockPos pos = event.getPos().immutable();
        int currentDay = (int) (serverLevel.getDayTime() / 24000L);
        VillageEconomySaveData saveData = VillageEconomySaveData.get(serverLevel);

        UUID priorVillageId = saveData.getVillageIdForBell(pos);
        saveData.recordBellBroken(pos, currentDay);

        if (priorVillageId != null && event.getPlayer() instanceof ServerPlayer player) {
            int graceDays = EmeraldTycoonConfig.BELL_GRACE_DAYS.get();
            int radius = EmeraldTycoonConfig.BELL_RELOCATION_RADIUS.get();
            player.displayClientMessage(
                    Component.literal("Village bell broken! Place a new bell within "
                            + radius + " blocks within " + graceDays
                            + " in-game days to keep this market's bank.")
                            .withStyle(ChatFormatting.GOLD),
                    true
            );
        }
    }

    @SubscribeEvent
    public static void onBellPlaced(BlockEvent.EntityPlaceEvent event) {
        if (event.isCanceled()) {
            return;
        }
        LevelAccessor levelAccessor = event.getLevel();
        if (!(levelAccessor instanceof ServerLevel serverLevel)) {
            return;
        }

        BlockState placedState = event.getPlacedBlock();
        if (!placedState.is(Blocks.BELL)) {
            return;
        }

        BlockPos pos = event.getPos().immutable();
        int currentDay = (int) (serverLevel.getDayTime() / 24000L);
        VillageEconomySaveData saveData = VillageEconomySaveData.get(serverLevel);

        boolean hadPendingRebind = !saveData.getPendingRebinds().isEmpty();
        VillageEconomy economy = saveData.getOrCreateForBell(pos, currentDay);

        int searchRadius = EmeraldTycoonConfig.BELL_SEARCH_RADIUS.get();
        double searchRadiusSq = (double) searchRadius * (double) searchRadius;

        for (BlockPos marketPos : saveData.getMarketPositions()) {
            if (marketPos.distSqr(pos) <= searchRadiusSq && serverLevel.isLoaded(marketPos)) {
                BlockEntity be = serverLevel.getBlockEntity(marketPos);
                if (be instanceof GeneralMarketBlockEntity marketBE) {
                    marketBE.syncAndGetEconomy(serverLevel);
                }
            }
        }

        if (economy != null && event.getEntity() instanceof ServerPlayer player) {
            player.displayClientMessage(
                    Component.literal((hadPendingRebind ? "Rebound village bell" : "Registered village bell")
                            + " for economy " + economy.getVillageId().toString().substring(0, 8))
                            .withStyle(ChatFormatting.GREEN),
                    true
            );
        }
    }
}