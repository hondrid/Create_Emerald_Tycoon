package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.diplomacy.Travellers;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Server-side snapshot of the villagers around a market. Used by the People tab and by VillageNeeds.
 *
 * Note: Villager#getOffers() rolls a villager's trades the first time it is called (vanilla does this on the
 * first right-click). Listing the roster therefore "locks in" trades for villagers nobody has opened yet.
 */
public final class VillagerRoster {
    private VillagerRoster() {}

    /** XP needed to REACH each level (index = level, 1..5). Matches vanilla villager thresholds. */
    private static final int[] LEVEL_FLOORS = {0, 0, 10, 70, 150, 250};
    public static final int MAX_LEVEL = 5;

    public record OfferInfo(
            int index,
            ItemStack costA,
            ItemStack costB,
            ItemStack result,
            int uses,
            int maxUses,
            int xp,
            boolean outOfStock
    ) {}

    public record VillagerInfo(
            UUID id,
            String name,
            ResourceLocation professionId,
            int level,
            int xp,
            List<OfferInfo> offers
    ) {
        /** XP at which the current level started. */
        public int levelFloorXp() {
            return VillagerRoster.levelFloorXp(level);
        }

        /** XP needed for the next level, or -1 when the villager is already at max level. */
        public int nextLevelXp() {
            return VillagerRoster.nextLevelXp(level);
        }
    }

    /** XP at which the given level starts. */
    public static int levelFloorXp(int level) {
        return LEVEL_FLOORS[Math.max(1, Math.min(MAX_LEVEL, level))];
    }

    public static int nextLevelXp(int level) {
        return level >= MAX_LEVEL ? -1 : LEVEL_FLOORS[Math.max(1, level) + 1];
    }

    public static List<Villager> nearby(ServerLevel level, BlockPos center) {
        double radius = EmeraldTycoonConfig.CENSUS_RADIUS.get();
        AABB box = new AABB(center).inflate(radius);
        return level.getEntitiesOfClass(Villager.class, box,
                v -> v.isAlive() && !v.isBaby() && !Travellers.isTraveller(v));
    }

    public static List<VillagerInfo> build(ServerLevel level, BlockPos center) {
        List<VillagerInfo> out = new ArrayList<>();
        for (Villager villager : nearby(level, center)) {
            out.add(describe(villager));
        }
        out.sort(Comparator.comparing((VillagerInfo v) -> v.professionId().toString())
                .thenComparing(VillagerInfo::name));
        return out;
    }
    
    public static String ensureNamed(Villager villager) {
        if (villager.hasCustomName() && villager.getCustomName() != null) {
            return villager.getCustomName().getString();
        }
        String generatedName = VillagerNames.nameFor(villager.getUUID());
        if (generatedName != null && !generatedName.isBlank()) {
            villager.setCustomName(Component.literal(generatedName));
            // Matches vanilla Name Tag behavior (shows nameplate when looking at/near the villager).
            // Change to true if you want the nameplate visible through walls at all times.
            villager.setCustomNameVisible(false);
        }
        return generatedName;
    }

    private static VillagerInfo describe(Villager villager) {
    	String name = ensureNamed(villager);
    	
        VillagerData data = villager.getVillagerData();
        ResourceLocation professionId = BuiltInRegistries.VILLAGER_PROFESSION.getKey(data.getProfession());

        MerchantOffers all = villager.getOffers();
        List<OfferInfo> offers = new ArrayList<>(all.size());
        for (int i = 0; i < all.size(); i++) {
            MerchantOffer o = all.get(i);
            offers.add(new OfferInfo(
                    i,
                    o.getCostA().copy(),
                    o.getCostB().copy(),
                    o.getResult().copy(),
                    o.getUses(),
                    o.getMaxUses(),
                    o.getXp(),
                    o.isOutOfStock()
            ));
        }

        return new VillagerInfo(
                villager.getUUID(),
                name,
                professionId,
                data.getLevel(),
                villager.getVillagerXp(),
                offers
        );
    }

    /** Looks a villager up by UUID and checks it is alive and still within the market's census radius. */
    @Nullable
    public static Villager find(ServerLevel level, BlockPos center, UUID id) {
        if (level.getEntity(id) instanceof Villager villager && villager.isAlive() && !villager.isBaby()
                && !Travellers.isTraveller(villager)) {
            double radius = EmeraldTycoonConfig.CENSUS_RADIUS.get();
            if (villager.blockPosition().distSqr(center) <= radius * radius) {
            	ensureNamed(villager);
                return villager;
            }
        }
        return null;
    }
}
