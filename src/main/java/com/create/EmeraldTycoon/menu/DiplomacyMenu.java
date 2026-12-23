package com.create.EmeraldTycoon.menu;

import com.create.EmeraldTycoon.diplomacy.MapArea;
import com.create.EmeraldTycoon.network.DiplomacyMapTilePayload;
import com.create.EmeraldTycoon.network.DiplomacySyncPayload;
import com.create.EmeraldTycoon.registry.ModBlocks;
import com.create.EmeraldTycoon.registry.ModMenuTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/** Menu of the Village Diplomacy Block. No item slots; the server pushes the data. */
public class DiplomacyMenu extends AbstractContainerMenu {
    private final BlockPos blockPos;
    private final BlockPos marketPos;

    // client side
    @Nullable
    private DiplomacySyncPayload data;
    private int departures = 0;
    private final List<DiplomacyMapTilePayload> newMapTiles = new ArrayList<>();

    // server side
    private String status = "";
    private boolean autoRoute = false;
    private List<BlockPos> routeStops = List.of();
    @Nullable
    private MapArea mapArea;

    public DiplomacyMenu(int containerId, Inventory playerInventory, FriendlyByteBuf buf) {
        this(containerId, playerInventory, buf.readBlockPos(), buf.readBlockPos());
    }

    public DiplomacyMenu(int containerId, Inventory playerInventory, BlockPos blockPos, BlockPos marketPos) {
        super(ModMenuTypes.DIPLOMACY_MENU.get(), containerId);
        this.blockPos = blockPos.immutable();
        this.marketPos = marketPos.immutable();
    }

    public void applyClientSync(DiplomacySyncPayload payload) {
        this.data = payload;
        if (payload.departed()) {
            departures++;
        }
    }

    public void addMapTile(DiplomacyMapTilePayload tile) {
        newMapTiles.add(tile);
    }

    /** Tiles that have arrived but aren't on the map yet. The map empties this list. */
    public List<DiplomacyMapTilePayload> getNewMapTiles() {
        return newMapTiles;
    }

    @Nullable
    public DiplomacySyncPayload getData() {
        return data;
    }

    /** Goes up each time the server accepts an order, so the screen can leave the wizard. */
    public int getDepartures() {
        return departures;
    }

    public BlockPos getBlockPos() {
        return blockPos;
    }

    public BlockPos getMarketPos() {
        return marketPos;
    }

    /** Whether the player is looking for an automatic route, and the waypoints it should pass. */
    public void setAutoRoute(boolean wanted, List<BlockPos> stops) {
        this.autoRoute = wanted;
        this.routeStops = List.copyOf(stops);
    }

    public boolean wantsAutoRoute() {
        return autoRoute;
    }

    public List<BlockPos> getRouteStops() {
        return routeStops;
    }

    /** The land the player may look at, or null before a destination has been picked. */
    @Nullable
    public MapArea getMapArea() {
        return mapArea;
    }

    public void setMapArea(MapArea area) {
        this.mapArea = area;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        return stillValid(ContainerLevelAccess.create(player.level(), blockPos), player, ModBlocks.DIPLOMACY_BLOCK.get());
    }
}
