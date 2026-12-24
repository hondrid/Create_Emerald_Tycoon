package com.create.EmeraldTycoon.menu;

import com.create.EmeraldTycoon.economy.VillagerProfiler;
import com.create.EmeraldTycoon.network.ManagementSyncPayload;

import javax.annotation.Nullable;

/** A menu that shows the village summary and one villager's profile, both pushed by the server. */
public interface VillageDataHolder {
    void applyClientSync(ManagementSyncPayload payload);

    void setProfile(@Nullable VillagerProfiler.Profile profile);
}
