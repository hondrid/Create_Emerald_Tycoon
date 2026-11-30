package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;
import com.create.EmeraldTycoon.economy.BiomePriceManager;
import com.create.EmeraldTycoon.economy.MarketCategory;
import com.create.EmeraldTycoon.economy.MarketPricingEngine;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillageEconomySaveData;
import com.create.EmeraldTycoon.economy.VillageMarketUpdater;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.Map;

public record GeneralMarketActionPayload(
        BlockPos marketPos,
        ActionType action,
        int tabIndex,
        int slotOrQty,
        ResourceLocation targetItemId,
        long offerFragments
) implements CustomPacketPayload {

    public enum ActionType {
        SELECT_TAB,
        SELL_INVENTORY_SLOT,
        BUY_STOCK_ITEM,
        PERSONAL_SELL_SLOT,
        PERSONAL_BUY_ITEM,
        REFRESH_SYNC
    }

    public static final Type<GeneralMarketActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "general_market_action"));

    public static final StreamCodec<FriendlyByteBuf, GeneralMarketActionPayload> STREAM_CODEC =
            StreamCodec.of(GeneralMarketActionPayload::write, GeneralMarketActionPayload::read);

    private static void write(FriendlyByteBuf buf, GeneralMarketActionPayload payload) {
        buf.writeBlockPos(payload.marketPos);
        buf.writeEnum(payload.action);
        buf.writeVarInt(payload.tabIndex);
        buf.writeVarInt(payload.slotOrQty);
        buf.writeBoolean(payload.targetItemId != null);
        if (payload.targetItemId != null) {
            buf.writeResourceLocation(payload.targetItemId);
        }
        buf.writeLong(payload.offerFragments);
    }

    private static GeneralMarketActionPayload read(FriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        ActionType action = buf.readEnum(ActionType.class);
        int tab = buf.readVarInt();
        int slotOrQty = buf.readVarInt();
        ResourceLocation itemId = buf.readBoolean() ? buf.readResourceLocation() : null;
        long offer = buf.readLong();
        return new GeneralMarketActionPayload(pos, action, tab, slotOrQty, itemId, offer);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleServer(GeneralMarketActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            if (!(player.containerMenu instanceof GeneralMarketMenu menu) || !menu.getMarketPos().equals(payload.marketPos)) {
                return;
            }
            if (!(player.level() instanceof ServerLevel serverLevel)) {
                return;
            }
            BlockPos pos = payload.marketPos.immutable();
            if (!serverLevel.isLoaded(pos) || player.blockPosition().distSqr(pos) > 64.0) {
                return;
            }
            if (!(serverLevel.getBlockEntity(pos) instanceof GeneralMarketBlockEntity marketBE)) {
                return;
            }

            VillageEconomy economy = marketBE.syncAndGetEconomy(serverLevel);
            if (economy == null) {
                menu.syncToPlayer(player, null, Map.of(), null, "No linked village.");
                return;
            }

            VillageEconomySaveData saveData = VillageEconomySaveData.get(serverLevel);
            Map<VillagerProfession, Integer> census = VillageMarketUpdater.scanVillageCensus(serverLevel, pos);
            MarketCategory.BiomeMultipliers biomeMults = BiomePriceManager.resolve(serverLevel.getBiome(pos));
            String statusMessage = "";

            switch (payload.action) {
                case SELECT_TAB -> {
                    menu.setActiveTab(payload.tabIndex);
                }
                case SELL_INVENTORY_SLOT -> {
                    int invSlot = payload.slotOrQty;
                    if (invSlot >= 0 && invSlot < player.getInventory().getContainerSize()) {
                        ItemStack stack = player.getInventory().getItem(invSlot);
                        if (!stack.isEmpty()) {
                            int sellCount = Math.min(stack.getCount(), 64);
                            ItemStack sample = stack.copyWithCount(1);
                            long unitPrice = MarketPricingEngine.calculateInputPriceFragments(economy, sample, biomeMults, census);
                            long payout = unitPrice * (long) sellCount;

                            stack.shrink(sellCount);
                            ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(sample.getItem());
                            economy.addItemStock(itemId, sellCount);
                            economy.addEmeraldFragments(payout);
                            saveData.markEconomyDirty();
                            player.inventoryMenu.broadcastChanges();
                            statusMessage = "Sold " + sellCount + "x " + sample.getHoverName().getString() + " for " + payout + " fr.";
                        }
                    }
                }
                case BUY_STOCK_ITEM -> {
                    if (economy.areExportsBlocked()) {
                        statusMessage = "Exports locked during " + economy.getMoodState().name() + "!";
                        break;
                    }
                    if (payload.targetItemId != null && BuiltInRegistries.ITEM.containsKey(payload.targetItemId)) {
                        Item item = BuiltInRegistries.ITEM.get(payload.targetItemId);
                        if (item != Items.AIR) {
                            int available = economy.getItemStock(payload.targetItemId);
                            int desired = Math.max(1, Math.min(64, payload.slotOrQty));
                            int buyCount = Math.min(desired, available);
                            if (buyCount > 0) {
                                ItemStack sample = new ItemStack(item);
                                long unitPrice = MarketPricingEngine.calculateExportPriceFragments(economy, sample, biomeMults, census);
                                long totalCost = unitPrice * (long) buyCount;

                                if (economy.getEmeraldFragments() >= totalCost && economy.removeItemStock(payload.targetItemId, buyCount)) {
                                    economy.removeEmeraldFragments(totalCost);
                                    ItemStack delivered = new ItemStack(item, buyCount);
                                    if (!player.getInventory().add(delivered)) {
                                        player.drop(delivered, false);
                                    }
                                    saveData.markEconomyDirty();
                                    player.inventoryMenu.broadcastChanges();
                                    statusMessage = "Bought " + buyCount + "x " + sample.getHoverName().getString() + " for " + totalCost + " fr.";
                                } else {
                                    statusMessage = "Not enough village fragments (" + totalCost + " fr needed).";
                                }
                            } else {
                                statusMessage = "Out of stock.";
                            }
                        }
                    }
                }
                case PERSONAL_SELL_SLOT -> {
                    int invSlot = payload.slotOrQty;
                    long askingFragments = Math.max(1L, payload.offerFragments);
                    if (invSlot >= 0 && invSlot < player.getInventory().getContainerSize()) {
                        ItemStack stack = player.getInventory().getItem(invSlot);
                        if (!stack.isEmpty()) {
                            int qty = Math.min(stack.getCount(), 64);
                            long totalAsk = askingFragments * (long) qty;
                            if (economy.getEmeraldFragments() >= totalAsk) {
                                ItemStack sample = stack.copyWithCount(1);
                                stack.shrink(qty);
                                economy.removeEmeraldFragments(totalAsk);
                                economy.addItemStock(BuiltInRegistries.ITEM.getKey(sample.getItem()), qty);
                                saveData.markEconomyDirty();
                                player.inventoryMenu.broadcastChanges();
                                statusMessage = "Personal trade sold " + qty + "x for " + totalAsk + " fr.";
                            } else {
                                statusMessage = "Village lacks " + totalAsk + " fr for personal trade.";
                            }
                        }
                    }
                }
                case PERSONAL_BUY_ITEM -> {
                    if (economy.areExportsBlocked()) {
                        statusMessage = "Exports locked during " + economy.getMoodState().name() + "!";
                        break;
                    }
                    if (payload.targetItemId != null && BuiltInRegistries.ITEM.containsKey(payload.targetItemId)) {
                        Item item = BuiltInRegistries.ITEM.get(payload.targetItemId);
                        if (item != Items.AIR) {
                            int available = economy.getItemStock(payload.targetItemId);
                            int qty = Math.max(1, Math.min(64, payload.slotOrQty));
                            int actualQty = Math.min(qty, available);
                            long unitPrice = Math.max(1L, payload.offerFragments);
                            long totalCost = unitPrice * (long) actualQty;
                            if (actualQty > 0) {
                                economy.removeItemStock(payload.targetItemId, actualQty);
                                economy.addEmeraldFragments(totalCost);
                                ItemStack delivered = new ItemStack(item, actualQty);
                                if (!player.getInventory().add(delivered)) {
                                    player.drop(delivered, false);
                                }
                                saveData.markEconomyDirty();
                                player.inventoryMenu.broadcastChanges();
                                statusMessage = "Personal trade bought " + actualQty + "x for " + totalCost + " fr.";
                            }
                        }
                    }
                }
                case REFRESH_SYNC -> {
                    // Syncs latest state below
                }
            }

            menu.syncToPlayer(player, economy, census, biomeMults, statusMessage);
        });
    }
}