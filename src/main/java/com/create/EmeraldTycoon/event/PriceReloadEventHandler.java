package com.create.EmeraldTycoon.event;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.economy.BiomePriceManager;
import com.create.EmeraldTycoon.economy.PriceCatalog;
import com.create.EmeraldTycoon.economy.ProfessionTables;
import com.create.EmeraldTycoon.economy.SpecialOffers;

import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;

@EventBusSubscriber(modid = EmeraldTycoonMain.MODID)
public final class PriceReloadEventHandler {
    private PriceReloadEventHandler() {}

    @SubscribeEvent
    public static void onServerAboutToStart(ServerAboutToStartEvent event) {
    	PriceCatalog.reload();
        BiomePriceManager.loadOrCreate();
        ProfessionTables.reload();
        SpecialOffers.reload();
    }

    @SubscribeEvent
    public static void onAddReloadListeners(AddReloadListenerEvent event) {
        event.addListener((ResourceManagerReloadListener) resourceManager -> {
            BiomePriceManager.loadOrCreate();
            PriceCatalog.reload();
            ProfessionTables.reload();
            SpecialOffers.reload();
        });
    }
    
    @SubscribeEvent
    public static void onTagsUpdated(TagsUpdatedEvent event) {
        PriceCatalog.clearCache();   // net.neoforged.neoforge.event.TagsUpdatedEvent
    }
}