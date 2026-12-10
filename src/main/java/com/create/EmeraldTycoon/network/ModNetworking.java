package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

@EventBusSubscriber(modid = EmeraldTycoonMain.MODID)
public final class ModNetworking {
    private static final String PROTOCOL_VERSION = "1";

    private ModNetworking() {}

    @SubscribeEvent
    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(EmeraldTycoonMain.MODID).versioned(PROTOCOL_VERSION);

        registrar.playToServer(
                DenominationTransactionPayload.TYPE,
                DenominationTransactionPayload.STREAM_CODEC,
                DenominationTransactionPayload::handleServer
        );

        registrar.playToServer(
                OpenDenominationsPayload.TYPE,
                OpenDenominationsPayload.STREAM_CODEC,
                OpenDenominationsPayload::handleOnServer
        );

        registrar.playToClient(
                BalanceSyncPayload.TYPE,
                BalanceSyncPayload.STREAM_CODEC,
                BalanceSyncPayload::handleClient
        );
        
        registrar.playToClient(
                GeneralMarketSyncPayload.TYPE,
                GeneralMarketSyncPayload.STREAM_CODEC,
                GeneralMarketSyncPayload::handleClient
        );
        
        registrar.playToServer(
                GeneralMarketActionPayload.TYPE,
                GeneralMarketActionPayload.STREAM_CODEC,
                GeneralMarketActionPayload::handleServer
        );
        
        registrar.playToClient(
                VillagerListPayload.TYPE,
                VillagerListPayload.STREAM_CODEC,
                VillagerListPayload::handleClient
        );

        registrar.playToServer(
                FulfillTradePayload.TYPE,
                FulfillTradePayload.STREAM_CODEC,
                FulfillTradePayload::handleServer
        );
        
        registrar.playToServer(
                MarketScrollPayload.TYPE,
                MarketScrollPayload.STREAM_CODEC,
                MarketScrollPayload::handleMarketScroll
            );
    }
}