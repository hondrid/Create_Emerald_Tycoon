package com.create.EmeraldTycoon.event;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;
import com.create.EmeraldTycoon.block.entity.MarketLinkHelper;
import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.diplomacy.Travellers;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillagerRoster;
import com.create.EmeraldTycoon.menu.VillagerMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

import java.util.UUID;

/**
 * Replaces the vanilla trade screen: right-clicking a villager that belongs to a village with a General Market
 * opens the villager menu instead. Villagers outside any village, babies, travellers and clicks made with a name
 * tag or a spawn egg are left to vanilla. Trading itself lives in the Management Block's Trades tab.
 */
@EventBusSubscriber(modid = EmeraldTycoonMain.MODID)
public final class VillagerInteractHandler {
    private VillagerInteractHandler() {}

    @SubscribeEvent
    public static void onInteract(PlayerInteractEvent.EntityInteract event) {
        if (event.getLevel().isClientSide()
                || !(event.getTarget() instanceof Villager villager)
                || !(event.getEntity() instanceof ServerPlayer player)
                || !(villager.level() instanceof ServerLevel level)
                || !EmeraldTycoonConfig.VILLAGER_MENU_ENABLED.get()) {
            return;
        }
        if (!villager.isAlive() || villager.isBaby() || Travellers.isTraveller(villager)) {
            return;
        }
        ItemStack held = event.getItemStack();
        if (held.is(Items.NAME_TAG) || held.getItem() instanceof SpawnEggItem) {
            return;     // these still work on villagers the way they always did
        }

        BlockPos market = MarketLinkHelper.findMarketForVillager(level, villager.blockPosition());
        if (market == null || !(level.getBlockEntity(market) instanceof GeneralMarketBlockEntity marketBE)) {
            return;     // not part of a managed village: vanilla trading
        }
        VillageEconomy economy = marketBE.syncAndGetEconomy(level);
        if (economy == null) {
            return;
        }

        // Stop vanilla from opening its trade screen. The client sends the off-hand interaction too when the
        // main hand passed, so only the main hand opens the menu.
        event.setCancellationResult(InteractionResult.SUCCESS);
        event.setCanceled(true);
        if (event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }

        UUID villagerId = villager.getUUID();
        String name = VillagerRoster.ensureNamed(villager);
        BlockPos marketPos = market.immutable();
        player.openMenu(
                new SimpleMenuProvider(
                        (id, inventory, p) -> new VillagerMenu(id, inventory, villagerId, marketPos),
                        Component.literal(name != null && !name.isBlank() ? name : "Villager")),
                buf -> {
                    buf.writeUUID(villagerId);
                    buf.writeBlockPos(marketPos);
                });

        // Sync after openMenu so the client's menu exists when the data arrives
        if (player.containerMenu instanceof VillagerMenu menu) {
            menu.syncToPlayer(player, economy, level, "");
        }
    }
}
