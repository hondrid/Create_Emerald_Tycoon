package com.create.EmeraldTycoon.client;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.menu.DenominationsMenu;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import com.create.EmeraldTycoon.registry.ModBlockEntities;
import com.create.EmeraldTycoon.registry.ModMenuTypes;
import com.create.EmeraldTycoon.client.renderer.GeneralMarketBlockEntityRenderer;
import com.create.EmeraldTycoon.client.screen.DenominationsScreen;
import com.create.EmeraldTycoon.client.screen.GeneralMarketScreen;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

@EventBusSubscriber(modid = EmeraldTycoonMain.MODID, value = Dist.CLIENT)
public final class ClientModEvents {

    private ClientModEvents() {
    }

    @SubscribeEvent
    @SuppressWarnings("unchecked")
    public static void onRegisterMenuScreens(RegisterMenuScreensEvent event) {
        event.register(
                (MenuType<GeneralMarketMenu>) ModMenuTypes.GENERAL_MARKET_MENU.get(),
                (GeneralMarketMenu menu, Inventory inv, Component title) -> new GeneralMarketScreen(menu, inv, title)
        );
        event.register(
                (MenuType<DenominationsMenu>) ModMenuTypes.DENOMINATIONS_MENU.get(),
                (DenominationsMenu menu, Inventory inv, Component title) -> new DenominationsScreen(menu, inv, title)
        );
        event.register(ModMenuTypes.IMPORT_BLOCK_MENU.get(), com.create.EmeraldTycoon.client.screen.ImportBlockScreen::new);
        event.register(ModMenuTypes.EXPORT_BLOCK_MENU.get(), com.create.EmeraldTycoon.client.screen.ExportBlockScreen::new);
        event.register(ModMenuTypes.MANAGEMENT_MENU.get(), com.create.EmeraldTycoon.client.screen.ManagementScreen::new);
        event.register(ModMenuTypes.DIPLOMACY_MENU.get(), com.create.EmeraldTycoon.client.screen.DiplomacyScreen::new);
        event.register(ModMenuTypes.PROJECT_MENU.get(), com.create.EmeraldTycoon.client.screen.ProjectScreen::new);
        event.register(ModMenuTypes.VILLAGER_MENU.get(), com.create.EmeraldTycoon.client.screen.VillagerScreen::new);
    }
    
    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(
                ModBlockEntities.GENERAL_MARKET_BLOCK.get(), // match your DeferredHolder name in ModBlockEntities
                GeneralMarketBlockEntityRenderer::new
        );
    }
}

