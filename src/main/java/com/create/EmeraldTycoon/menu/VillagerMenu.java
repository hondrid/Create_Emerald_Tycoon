package com.create.EmeraldTycoon.menu;

import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillagerProfiler;
import com.create.EmeraldTycoon.network.ManagementSyncPayload;
import com.create.EmeraldTycoon.network.RequestsPayload;
import com.create.EmeraldTycoon.network.VillagerProfilePayload;
import com.create.EmeraldTycoon.registry.ModMenuTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * Menu that opens when a player right-clicks a villager of a managed village. It has no item slots; the server
 * pushes the village summary, the villager's profile and (on the Requests tab) what they can be asked for.
 * Tabs: Comfort (a detailed comfort breakdown) and Requests (wishes and special orders).
 */
public class VillagerMenu extends AbstractContainerMenu implements VillageDataHolder {
    public static final int TAB_COMFORT = 0;
    public static final int TAB_REQUESTS = 1;

    /** How far the player may wander from the villager before the menu closes (squared). */
    private static final double MAX_DISTANCE_SQR = 64.0;

    private final UUID villagerId;
    private final BlockPos marketPos;
    private int activeTab = TAB_COMFORT;
    private String statusMessage = "";

    // Village summary (filled on the client by ManagementSyncPayload)
    private boolean linked = false;
    private String villageName = "";
    private String moodName = "NORMAL";
    private float comfort = 1.0f;
    private int villagerCount = 0;
    private int bedCount = 0;
    private long fragments = 0L;

    @Nullable
    private VillagerProfiler.Profile profile;
    @Nullable
    private RequestsPayload requests;

    public VillagerMenu(int containerId, Inventory playerInventory, FriendlyByteBuf buf) {
        this(containerId, playerInventory, buf.readUUID(), buf.readBlockPos());
    }

    public VillagerMenu(int containerId, Inventory playerInventory, UUID villagerId, BlockPos marketPos) {
        super(ModMenuTypes.VILLAGER_MENU.get(), containerId);
        this.villagerId = villagerId;
        this.marketPos = marketPos.immutable();
    }

    // ------------------------------------------------------------------ server side

    /** Pushes the village summary, the villager's profile and, on the Requests tab, their requests. */
    public void syncToPlayer(ServerPlayer player, @Nullable VillageEconomy economy, ServerLevel level, String status) {
        this.statusMessage = status != null ? status : "";
        PacketDistributor.sendToPlayer(player, ManagementSyncPayload.create(economy, this.statusMessage));
        if (economy == null) {
            return;
        }
        VillagerProfiler.Profile built = VillagerProfiler.build(level, marketPos, economy, villagerId);
        if (built == null) {
            player.closeContainer();    // the villager left the village or died
            return;
        }
        PacketDistributor.sendToPlayer(player, new VillagerProfilePayload(built));
        if (activeTab == TAB_REQUESTS) {
            PacketDistributor.sendToPlayer(player, RequestsPayload.build(player, level, marketPos, economy, villagerId));
        }
    }

    // ------------------------------------------------------------------ client side state

    @Override
    public void applyClientSync(ManagementSyncPayload p) {
        this.linked = p.linked();
        this.villageName = p.villageName();
        this.moodName = p.moodName();
        this.comfort = p.comfort();
        this.villagerCount = p.villagerCount();
        this.bedCount = p.bedCount();
        this.fragments = p.fragments();
        this.statusMessage = p.status();
    }

    @Override
    public void setProfile(@Nullable VillagerProfiler.Profile profile) {
        this.profile = profile;
    }

    public void setRequests(@Nullable RequestsPayload requests) {
        this.requests = requests;
    }

    public void setActiveTab(int tab) {
        this.activeTab = Mth.clamp(tab, TAB_COMFORT, TAB_REQUESTS);
    }

    // ------------------------------------------------------------------ getters

    public UUID getVillagerId() {
        return villagerId;
    }

    public BlockPos getMarketPos() {
        return marketPos;
    }

    public int getActiveTab() {
        return activeTab;
    }

    public String getStatusMessage() {
        return statusMessage;
    }

    public boolean isLinked() {
        return linked;
    }

    public String getVillageName() {
        return villageName;
    }

    public String getMoodName() {
        return moodName;
    }

    public float getComfort() {
        return comfort;
    }

    public int getVillagerCount() {
        return villagerCount;
    }

    public int getBedCount() {
        return bedCount;
    }

    public long getFragments() {
        return fragments;
    }

    @Nullable
    public VillagerProfiler.Profile getProfile() {
        return profile;
    }

    @Nullable
    public RequestsPayload getRequests() {
        return requests;
    }

    /** This villager's wish and delight, or null until the Requests tab has been loaded (or nothing applies). */
    @Nullable
    public RequestsPayload.VillagerRequests getVillagerRequests() {
        if (requests != null) {
            for (RequestsPayload.VillagerRequests v : requests.villagers()) {
                if (v.id().equals(villagerId)) {
                    return v;
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ menu plumbing

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    /** Valid while the villager is alive and close; the client has nothing to check. */
    @Override
    public boolean stillValid(Player player) {
        if (player.level().isClientSide) {
            return true;
        }
        if (!(player.level() instanceof ServerLevel serverLevel)
                || !(serverLevel.getEntity(villagerId) instanceof Villager villager)) {
            return false;
        }
        return villager.isAlive() && villager.distanceToSqr(player) <= MAX_DISTANCE_SQR;
    }
}
