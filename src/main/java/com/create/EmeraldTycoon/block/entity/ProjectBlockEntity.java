package com.create.EmeraldTycoon.block.entity;

import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillageEconomySaveData;
import com.create.EmeraldTycoon.economy.VillagerRoster;
import com.create.EmeraldTycoon.project.BuildSite;
import com.create.EmeraldTycoon.project.BuilderJobs;
import com.create.EmeraldTycoon.project.Project;
import com.create.EmeraldTycoon.project.SchematicReader;
import com.create.EmeraldTycoon.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Containers;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class ProjectBlockEntity extends BlockEntity {
    public static final int MAX_PROJECTS = 9;
    public static final int MAX_BUILDERS = 10;
    private static final int THINK_TICKS = 10;
    /** If nobody can reach the site for this long, work goes on anyway. */
    private static final int ARRIVAL_PATIENCE = 600;

    /** The market this block is linked to and its village, up to date. */
    public record Link(BlockPos market, VillageEconomy economy) {}

    /** The queue, highest priority first. */
    private final List<Project> projects = new ArrayList<>();
    @Nullable
    private BlockPos marketPos;
    private int budgetDay = -1;
    private int blocksLeft = 0;
    private boolean workToday = false;
    private int delay = 0;
    private int progress = 0;
    private int waited = 0;
    private final BuildSite site = new BuildSite();

    public ProjectBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.PROJECT_BLOCK.get(), pos, state);
    }

    public List<Project> projects() {
        return projects;
    }

    public int blocksLeft() {
        return blocksLeft;
    }

    @Nullable
    public Link link(ServerLevel level) {
        GeneralMarketBlockEntity market = MarketLinkHelper.resolveMarket(level, marketPos, worldPosition);
        VillageEconomy economy = MarketLinkHelper.resolveLinkedEconomy(level, market);
        if (market == null || economy == null) {
            return null;
        }
        marketPos = market.getBlockPos().immutable();
        return new Link(marketPos, economy);
    }

    public List<Villager> crew(ServerLevel level, Link link) {
        return VillagerRoster.nearby(level, link.market()).stream()
                .filter(v -> BuilderJobs.id(worldPosition).equals(link.economy().getJobAssignment(v.getUUID())))
                .toList();
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, ProjectBlockEntity be) {
        if (!(level instanceof ServerLevel serverLevel) || --be.delay > 0) {
            return;
        }
        be.delay = THINK_TICKS;
        be.work(serverLevel);
    }

    private void work(ServerLevel level) {
        Link link = link(level);
        if (link == null) {
            site.release(level);
            return;
        }
        List<Villager> crew = crew(level, link).stream().limit(MAX_BUILDERS).toList();
        grantBudget(link.economy(), crew.size());

        boolean working = workToday && !crew.isEmpty() && level.isDay()
                && !link.economy().getMoodState().areExportsBlocked();
        Project project = null;
        BlockPos next = null;
        if (working) {
            // The highest project that can go on; ones short of materials or blocked are passed over
            for (Project candidate : projects) {
                if (candidate.complete()) continue;
                Project.Step step = candidate.placeNext(level, link.economy(), true);
                if (step.outcome() == Project.Outcome.PLACED) {
                    project = candidate;
                    next = step.pos();
                    break;
                }
            }
        }
        if (project == null) {
            site.release(level);
            progress = 0;
            waited = 0;
            return;
        }

        // The crew stays on site all day, even once today's blocks are in
        int atWork = site.gather(level, crew, project, next);
        if (blocksLeft <= 0) return;

        if (atWork == 0) {
            waited = Math.min(ARRIVAL_PATIENCE, waited + THINK_TICKS);
            if (waited < ARRIVAL_PATIENCE) return;
            atWork = 1;
        } else {
            waited = 0;
        }

        // Every builder on site adds the same amount of work, so more of them build faster
        int perBlock = EmeraldTycoonConfig.PROJECT_TICKS_PER_BLOCK.get();
        progress += THINK_TICKS * atWork;
        boolean placed = false;
        while (progress >= perBlock && blocksLeft > 0) {
            Project.Step step = project.placeNext(level, link.economy(), false);
            if (step.outcome() != Project.Outcome.PLACED) break;
            progress -= perBlock;
            blocksLeft--;
            placed = true;
            show(level, step);
        }
        progress = Math.min(progress, perBlock);
        if (placed) {
            link.economy().syncToDatabase();
            VillageEconomySaveData.get(level).markEconomyDirty();
            setChanged();
        }
    }

    /** A new village day gives each builder a fresh allowance. It follows the market's daily simulation. */
    private void grantBudget(VillageEconomy economy, int builders) {
        int day = economy.getLastUpdatedDay();
        if (budgetDay < 0 || day < budgetDay) {
            budgetDay = day;
            setChanged();
        } else if (day > budgetDay) {
            int days = Math.min(day - budgetDay, EmeraldTycoonConfig.MAX_CATCHUP_DAYS.get());
            blocksLeft = Math.round(days * builders * EmeraldTycoonConfig.PROJECT_BLOCKS_PER_BUILDER.get()
                    * economy.getComfortMultiplier());
            workToday = blocksLeft > 0;
            budgetDay = day;
            setChanged();
        }
    }

    private void show(ServerLevel level, Project.Step step) {
        BlockPos pos = step.pos();
        BlockState placed = step.state();
        if (pos == null || placed == null) return;
        SoundType sound = placed.getSoundType(level, pos, null);
        level.playSound(null, pos, sound.getPlaceSound(), SoundSource.BLOCKS,
                (sound.getVolume() + 1.0f) / 2.0f, sound.getPitch() * 0.8f);
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER,
                pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 4, 0.4, 0.4, 0.4, 0.0);
    }

    /** Returns a message for the player. The stack is only used up when {@link #contains} is true afterwards. */
    public String add(ServerLevel level, ItemStack stack, UUID id) {
        if (projects.size() >= MAX_PROJECTS) {
            return "The queue is full.";
        }
        Link link = link(level);
        if (link == null) {
            return "No village is linked. Put a General Market in range.";
        }
        SchematicReader.Result result = SchematicReader.read(level, stack, EmeraldTycoonConfig.PROJECT_MAX_BLOCKS.get());
        if (result.error() != null) {
            return result.error();
        }
        double radius = EmeraldTycoonConfig.CENSUS_RADIUS.get();
        if (!Project.fitsVillage(result.plan(), level, link.market(), radius)) {
            return "Part of it is outside the village (" + (int) radius + " blocks from the market).";
        }
        projects.add(new Project(id, stack.copyWithCount(1), result.name(), result.plan(), result.skipped()));
        setChanged();
        return result.skipped() == 0 ? "Added " + result.name() + "."
                : "Added " + result.name() + ". " + result.skipped() + " blocks can't be built by villagers.";
    }

    public boolean contains(UUID id) {
        return projects.stream().anyMatch(p -> p.id().equals(id));
    }

    public void move(UUID id, int step) {
        for (int i = 0; i < projects.size(); i++) {
            if (projects.get(i).id().equals(id)) {
                int to = i + step;
                if (to >= 0 && to < projects.size()) {
                    projects.add(to, projects.remove(i));
                    setChanged();
                }
                return;
            }
        }
    }

    /** Takes a project out of the queue and hands back its schematic. Blocks already built stay. */
    public ItemStack remove(UUID id) {
        for (int i = 0; i < projects.size(); i++) {
            if (projects.get(i).id().equals(id)) {
                ItemStack stack = projects.remove(i).schematic();
                setChanged();
                return stack;
            }
        }
        return ItemStack.EMPTY;
    }

    /** Drops the schematics and sends the builders back to their usual jobs. */
    public void onBroken(ServerLevel level) {
        for (Project project : projects) {
            Containers.dropItemStack(level, worldPosition.getX(), worldPosition.getY(), worldPosition.getZ(),
                    project.schematic().copy());
        }
        projects.clear();
        site.release(level);
        Link link = link(level);
        if (link != null) {
            crew(level, link).forEach(v -> link.economy().setJobAssignment(v.getUUID(), null));
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        ListTag list = new ListTag();
        projects.forEach(p -> list.add(p.save(registries)));
        tag.put("Projects", list);
        tag.putInt("BudgetDay", budgetDay);
        tag.putInt("BlocksLeft", blocksLeft);
        tag.putBoolean("WorkToday", workToday);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        projects.clear();
        ListTag list = tag.getList("Projects", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            projects.add(Project.load(list.getCompound(i), registries));
        }
        budgetDay = tag.contains("BudgetDay") ? tag.getInt("BudgetDay") : -1;
        blocksLeft = tag.getInt("BlocksLeft");
        workToday = tag.getBoolean("WorkToday");
    }
}
