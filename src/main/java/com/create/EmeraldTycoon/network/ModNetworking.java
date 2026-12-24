package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

@EventBusSubscriber(modid = EmeraldTycoonMain.MODID)
public final class ModNetworking {
    // Bump whenever a payload's wire format changes
    private static final String PROTOCOL_VERSION = "14";

    private ModNetworking() {}

    @SubscribeEvent
    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(EmeraldTycoonMain.MODID).versioned(PROTOCOL_VERSION);

        // ---- client -> server
        registrar.playToServer(
        		GeneralMarketActionPayload.TYPE,
        		GeneralMarketActionPayload.STREAM_CODEC,
                GeneralMarketActionPayload::handleServer
        		);
        
        registrar.playToServer(
        		MarketScrollPayload.TYPE,
        		MarketScrollPayload.STREAM_CODEC,
                MarketScrollPayload::handleServer
                );
        
        registrar.playToServer(
        		FulfillTradePayload.TYPE,
        		FulfillTradePayload.STREAM_CODEC,
                FulfillTradePayload::handleServer
                );
        
        registrar.playToServer(
                ExportAmountPayload.TYPE,
                ExportAmountPayload.STREAM_CODEC,
                ExportAmountPayload::handleServer
        );

        registrar.playToServer(
        		OpenDenominationsPayload.TYPE,
        		OpenDenominationsPayload.STREAM_CODEC,
                OpenDenominationsPayload::handleOnServer
                );
        
        registrar.playToServer(
        		DenominationTransactionPayload.TYPE,
        		DenominationTransactionPayload.STREAM_CODEC,
                DenominationTransactionPayload::handleServer
                );

        registrar.playToServer(
                ManagementActionPayload.TYPE,
                ManagementActionPayload.STREAM_CODEC,
                ManagementActionPayload::handleServer
        );

        registrar.playToServer(
                SetJobPayload.TYPE,
                SetJobPayload.STREAM_CODEC,
                SetJobPayload::handleServer
        );

        registrar.playToServer(
                RequestActionPayload.TYPE,
                RequestActionPayload.STREAM_CODEC,
                RequestActionPayload::handleServer
        );

        registrar.playToServer(
                DiplomacyActionPayload.TYPE,
                DiplomacyActionPayload.STREAM_CODEC,
                DiplomacyActionPayload::handleServer
        );

        registrar.playToServer(
                DiplomacySendPayload.TYPE,
                DiplomacySendPayload.STREAM_CODEC,
                DiplomacySendPayload::handleServer
        );

        registrar.playToServer(
                DiplomacyMapRequestPayload.TYPE,
                DiplomacyMapRequestPayload.STREAM_CODEC,
                DiplomacyMapRequestPayload::handleServer
        );

        registrar.playToServer(
                ProjectActionPayload.TYPE,
                ProjectActionPayload.STREAM_CODEC,
                ProjectActionPayload::handleServer
        );

        // ---- server -> client
        registrar.playToClient(
                ProjectSyncPayload.TYPE,
                ProjectSyncPayload.STREAM_CODEC,
                ProjectSyncPayload::handleClient
        );

        registrar.playToClient(
                DiplomacySyncPayload.TYPE,
                DiplomacySyncPayload.STREAM_CODEC,
                DiplomacySyncPayload::handleClient
        );

        registrar.playToClient(
                DiplomacyMapTilePayload.TYPE,
                DiplomacyMapTilePayload.STREAM_CODEC,
                DiplomacyMapTilePayload::handleClient
        );

        registrar.playToClient(
        		GeneralMarketSyncPayload.TYPE,
        		GeneralMarketSyncPayload.STREAM_CODEC,
                GeneralMarketSyncPayload::handleClient
                );
        
        registrar.playToClient(
        		VillagerListPayload.TYPE,
        		VillagerListPayload.STREAM_CODEC,
                VillagerListPayload::handleClient
                );
        
        registrar.playToClient(
        		BalanceSyncPayload.TYPE,
        		BalanceSyncPayload.STREAM_CODEC,
                BalanceSyncPayload::handleClient
                );

        registrar.playToClient(
                ManagementSyncPayload.TYPE,
                ManagementSyncPayload.STREAM_CODEC,
                ManagementSyncPayload::handleClient
        );

        registrar.playToClient(
                VillagerProfilePayload.TYPE,
                VillagerProfilePayload.STREAM_CODEC,
                VillagerProfilePayload::handleClient
        );

        registrar.playToClient(
                JobsPayload.TYPE,
                JobsPayload.STREAM_CODEC,
                JobsPayload::handleClient
        );

        registrar.playToClient(
                RequestsPayload.TYPE,
                RequestsPayload.STREAM_CODEC,
                RequestsPayload::handleClient
        );

        registrar.playToClient(
                RequestQuotePayload.TYPE,
                RequestQuotePayload.STREAM_CODEC,
                RequestQuotePayload::handleClient
        );
    }
}