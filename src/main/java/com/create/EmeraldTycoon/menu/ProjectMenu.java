package com.create.EmeraldTycoon.menu;

import com.create.EmeraldTycoon.block.entity.ProjectBlockEntity;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillagerRoster;
import com.create.EmeraldTycoon.network.ProjectSyncPayload;
import com.create.EmeraldTycoon.project.BuilderJobs;
import com.create.EmeraldTycoon.project.Project;
import com.create.EmeraldTycoon.project.SchematicReader;
import com.create.EmeraldTycoon.registry.ModBlocks;
import com.create.EmeraldTycoon.registry.ModMenuTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Slot 0 takes a schematic to add to the queue; the rest is the player's inventory. */
public class ProjectMenu extends AbstractContainerMenu {
    public static final int TAB_QUEUE = 0;
    public static final int TAB_BUILDERS = 1;
    public static final int TAB_MATERIALS = 2;
    public static final int ADD_X = 224;
    public static final int ADD_Y = 140;
    public static final int INV_X = 44;
    public static final int INV_Y = 162;
    private static final int MAX_VILLAGERS = 64;

    private final BlockPos pos;
    private final Player player;
    private final SimpleContainer input = new SimpleContainer(1);
    private int tab = TAB_QUEUE;
    private int ticks = 0;
    private ItemStack rejected = ItemStack.EMPTY;
    private String message = "";
    /** Latest data from the server; only filled on the client. */
    private ProjectSyncPayload view;

    public ProjectMenu(int id, Inventory inv, FriendlyByteBuf buf) {
        this(id, inv, buf.readBlockPos());
    }

    public ProjectMenu(int id, Inventory inv, BlockPos pos) {
        super(ModMenuTypes.PROJECT_MENU.get(), id);
        this.pos = pos;
        this.player = inv.player;

        addSlot(new Slot(input, 0, ADD_X, ADD_Y) {
            @Override
            public boolean mayPlace(ItemStack stack) {
                return SchematicReader.isSchematic(stack);
            }

            @Override
            public boolean isActive() {
                return tab == TAB_QUEUE;
            }
        });
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(playerSlot(inv, col + row * 9 + 9, INV_X + col * 18, INV_Y + row * 18));
            }
        }
        for (int col = 0; col < 9; col++) {
            addSlot(playerSlot(inv, col, INV_X + col * 18, INV_Y + 58));
        }
    }

    private Slot playerSlot(Inventory inv, int index, int x, int y) {
        return new Slot(inv, index, x, y) {
            @Override
            public boolean isActive() {
                return tab == TAB_QUEUE;
            }
        };
    }

    /** Client only: hides the slots on the Builders tab. */
    public void setTab(int tab) {
        this.tab = tab;
    }

    public ProjectSyncPayload view() {
        return view;
    }

    public void accept(ProjectSyncPayload payload) {
        this.view = payload;
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (!(player instanceof ServerPlayer serverPlayer)
                || !(serverPlayer.level().getBlockEntity(pos) instanceof ProjectBlockEntity block)) {
            return;
        }
        ServerLevel level = serverPlayer.serverLevel();
        boolean changed = false;

        ItemStack waiting = input.getItem(0);
        if (waiting.isEmpty()) {
            rejected = ItemStack.EMPTY;
        } else if (waiting != rejected) {
            UUID id = UUID.randomUUID();
            message = block.add(level, waiting, id);
            if (block.contains(id)) {
                input.removeItem(0, 1);
            } else {
                rejected = input.getItem(0); // don't retry until it is taken out and put back
            }
            changed = true;
        }

        if (ticks++ % 40 == 0 || changed) {
            sync(serverPlayer, block);
        }
    }

    public void handle(ServerPlayer serverPlayer, int action, UUID subject) {
        ServerLevel level = serverPlayer.serverLevel();
        if (!(level.getBlockEntity(pos) instanceof ProjectBlockEntity block)) return;

        switch (action) {
            case 0 -> block.move(subject, -1);
            case 1 -> block.move(subject, 1);
            case 2 -> {
                ItemStack back = block.remove(subject);
                if (!back.isEmpty()) serverPlayer.getInventory().placeItemBackInInventory(back);
            }
            case 3 -> toggleBuilder(level, block, subject);
            default -> { return; }
        }
        sync(serverPlayer, block);
    }

    private void toggleBuilder(ServerLevel level, ProjectBlockEntity block, UUID villagerId) {
        ProjectBlockEntity.Link link = block.link(level);
        if (link == null) return;
        Villager villager = VillagerRoster.find(level, link.market(), villagerId);
        if (villager == null || villager.isBaby()) {
            message = "That villager isn't nearby any more.";
            return;
        }
        VillageEconomy economy = link.economy();
        boolean here = BuilderJobs.id(pos).equals(economy.getJobAssignment(villagerId));
        if (!here && block.crew(level, link).size() >= ProjectBlockEntity.MAX_BUILDERS) {
            message = "A project can have at most " + ProjectBlockEntity.MAX_BUILDERS + " builders.";
            return;
        }
        economy.setJobAssignment(villagerId, here ? null : BuilderJobs.id(pos));
        message = here ? "Back to their usual job." : "Builds from the next village day, and won't produce meanwhile.";
    }

    private void sync(ServerPlayer serverPlayer, ProjectBlockEntity block) {
        ServerLevel level = serverPlayer.serverLevel();
        ProjectBlockEntity.Link link = block.link(level);
        List<ProjectSyncPayload.ProjectView> projects = new ArrayList<>();
        List<ProjectSyncPayload.VillagerView> villagers = new ArrayList<>();
        String header = "Paused: no market in range";

        if (link != null) {
            VillageEconomy economy = link.economy();
            ResourceLocation mine = BuilderJobs.id(pos);
            int builders = 0;
            for (Villager villager : VillagerRoster.nearby(level, link.market())) {
                if (villagers.size() >= MAX_VILLAGERS) break;
                ResourceLocation job = economy.getJobAssignment(villager.getUUID());
                int assigned = mine.equals(job) ? 1 : BuilderJobs.isBuilder(job) ? 2 : 0;
                if (assigned == 1) builders++;
                villagers.add(new ProjectSyncPayload.VillagerView(villager.getUUID(),
                        VillagerRoster.ensureNamed(villager),
                        BuiltInRegistries.VILLAGER_PROFESSION.getKey(villager.getVillagerData().getProfession()),
                        assigned));
            }
            for (Project project : block.projects()) {
                Project.Summary summary = project.summarize(level, economy);
                projects.add(new ProjectSyncPayload.ProjectView(project.id(), project.name(), summary.placed(),
                        summary.total(), summary.obstructed(), project.complete(),
                        summary.materials().stream()
                                .map(mat -> new ProjectSyncPayload.MaterialView(
                                        BuiltInRegistries.ITEM.getKey(mat.item()), mat.need(), mat.have()))
                                .toList()));
            }
            header = economy.getMoodState().areExportsBlocked() ? "Halted: the village is rioting"
                    : builders + "/" + ProjectBlockEntity.MAX_BUILDERS + " builders, " + block.blocksLeft() + " blocks left today";
        } else {
            for (Project project : block.projects()) {
                projects.add(new ProjectSyncPayload.ProjectView(project.id(), project.name(), 0, 0, 0,
                        project.complete(), List.of()));
            }
        }
        PacketDistributor.sendToPlayer(serverPlayer,
                new ProjectSyncPayload(containerId, header, message, projects, villagers));
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        ItemStack copy = stack.copy();
        boolean moved = index == 0
                ? moveItemStackTo(stack, 1, slots.size(), true)
                : SchematicReader.isSchematic(stack) && moveItemStackTo(stack, 0, 1, false);
        if (!moved) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        return copy;
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        clearContainer(player, input);
    }

    @Override
    public boolean stillValid(Player player) {
        return stillValid(ContainerLevelAccess.create(player.level(), pos), player, ModBlocks.PROJECT_BLOCK.get());
    }
}
