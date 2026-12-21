package com.create.EmeraldTycoon.menu;

import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillagerProfiler;
import com.create.EmeraldTycoon.economy.VillagerRoster;
import com.create.EmeraldTycoon.network.JobsPayload;
import com.create.EmeraldTycoon.network.ManagementSyncPayload;
import com.create.EmeraldTycoon.network.RequestQuotePayload;
import com.create.EmeraldTycoon.network.RequestsPayload;
import com.create.EmeraldTycoon.network.VillagerListPayload;
import com.create.EmeraldTycoon.network.VillagerProfilePayload;
import com.create.EmeraldTycoon.registry.ModBlocks;
import com.create.EmeraldTycoon.registry.ModMenuTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Menu of the Village Management Block. It has no item slots; everything is data pushed by the server.
 * Tabs: Chronicle (villager diary and comfort), Trades (moved here from the General Market), Jobs and Requests.
 */
public class ManagementMenu extends AbstractContainerMenu {
    public static final int TAB_LOG = 0;
    public static final int TAB_TRADES = 1;
    public static final int TAB_JOBS = 2;
    public static final int TAB_REQUESTS = 3;

    private final BlockPos blockPos;     // the Management Block
    private final BlockPos marketPos;    // the General Market it is linked to
    private int activeTab = TAB_LOG;
    private String statusMessage = "";

    // Village header (filled on the client by ManagementSyncPayload)
    private boolean linked = false;
    private String villageName = "";
    private String moodName = "NORMAL";
    private float comfort = 1.0f;
    private int villagerCount = 0;
    private int bedCount = 0;
    private long fragments = 0L;
    private boolean exportsBlocked = false;

    private List<VillagerRoster.VillagerInfo> roster = List.of();
    private Map<UUID, JobsPayload.VillagerJobs> jobs = Map.of();
    @Nullable
    private VillagerProfiler.Profile profile;
    @Nullable
    private RequestsPayload requests;
    @Nullable
    private RequestQuotePayload quote;

    public ManagementMenu(int containerId, Inventory playerInventory, FriendlyByteBuf buf) {
        this(containerId, playerInventory, buf.readBlockPos(), buf.readBlockPos());
    }

    public ManagementMenu(int containerId, Inventory playerInventory, BlockPos blockPos, BlockPos marketPos) {
        super(ModMenuTypes.MANAGEMENT_MENU.get(), containerId);
        this.blockPos = blockPos.immutable();
        this.marketPos = marketPos.immutable();
    }

    // ------------------------------------------------------------------ server side

    /** Pushes the header, the roster and (on the Jobs tab) the job options to the player. */
    public void syncToPlayer(ServerPlayer player, @Nullable VillageEconomy economy, ServerLevel level, String status) {
        this.statusMessage = status != null ? status : "";
        PacketDistributor.sendToPlayer(player, ManagementSyncPayload.create(economy, this.statusMessage));
        if (economy == null) {
            PacketDistributor.sendToPlayer(player, new VillagerListPayload(marketPos, List.of()));
            return;
        }
        PacketDistributor.sendToPlayer(player, new VillagerListPayload(marketPos, VillagerRoster.build(level, marketPos)));
        if (activeTab == TAB_JOBS) {
            PacketDistributor.sendToPlayer(player, JobsPayload.build(level, marketPos, economy));
        }
        if (activeTab == TAB_REQUESTS) {
            PacketDistributor.sendToPlayer(player, RequestsPayload.build(player, level, economy));
        }
    }

    public void sendProfile(ServerPlayer player, ServerLevel level, @Nullable VillageEconomy economy, UUID villagerId) {
        if (economy == null) {
            return;
        }
        VillagerProfiler.Profile built = VillagerProfiler.build(level, marketPos, economy, villagerId);
        if (built != null) {
            PacketDistributor.sendToPlayer(player, new VillagerProfilePayload(built));
        }
    }

    // ------------------------------------------------------------------ client side state

    public void applyClientSync(ManagementSyncPayload p) {
        this.linked = p.linked();
        this.villageName = p.villageName();
        this.moodName = p.moodName();
        this.comfort = p.comfort();
        this.villagerCount = p.villagerCount();
        this.bedCount = p.bedCount();
        this.fragments = p.fragments();
        this.exportsBlocked = p.exportsBlocked();
        this.statusMessage = p.status();
    }

    public void setRoster(List<VillagerRoster.VillagerInfo> roster) {
        this.roster = roster != null ? List.copyOf(roster) : List.of();
    }

    public void setJobs(List<JobsPayload.VillagerJobs> list) {
        Map<UUID, JobsPayload.VillagerJobs> map = new HashMap<>();
        for (JobsPayload.VillagerJobs v : list) {
            map.put(v.id(), v);
        }
        this.jobs = map;
    }

    public void setProfile(@Nullable VillagerProfiler.Profile profile) {
        this.profile = profile;
    }

    public void setRequests(@Nullable RequestsPayload requests) {
        this.requests = requests;
    }

    public void setQuote(@Nullable RequestQuotePayload quote) {
        this.quote = quote;
    }

    public void setActiveTab(int tab) {
        this.activeTab = Mth.clamp(tab, TAB_LOG, TAB_REQUESTS);
    }

    // ------------------------------------------------------------------ getters

    public BlockPos getBlockPos() {
        return blockPos;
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

    public boolean isExportsBlocked() {
        return exportsBlocked;
    }

    public List<VillagerRoster.VillagerInfo> getRoster() {
        return roster;
    }

    public Map<UUID, JobsPayload.VillagerJobs> getJobs() {
        return jobs;
    }

    @Nullable
    public VillagerProfiler.Profile getProfile() {
        return profile;
    }

    @Nullable
    public RequestsPayload getRequests() {
        return requests;
    }

    @Nullable
    public RequestQuotePayload getQuote() {
        return quote;
    }

    // ------------------------------------------------------------------ menu plumbing

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        return stillValid(ContainerLevelAccess.create(player.level(), blockPos), player, ModBlocks.MANAGEMENT_BLOCK.get());
    }
}
