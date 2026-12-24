package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import net.minecraft.world.item.Item;

/**
 * How much of a product a villager makes on a working day:
 *
 *   base amount (the job file)
 *   x level bonus   : every level the villager has gained beyond the product's tier makes that product more efficient
 *   x biome factor  : the biome's scarcity for the product's category, 1 / scarcity ^ biomeProductionStrength
 *   x village comfort
 *
 * The daily simulation and the Jobs tab both use this, so what the screen shows is what the village makes.
 * The inputs a product uses up do not scale, which is what makes the higher levels "more efficient".
 */
public final class ProductionYield {
    private ProductionYield() {}

    /** One day's output split into its parts so the screen can explain it. */
    public record Breakdown(double base, double level, double biome, double comfort) {
        public double total() {
            return base * level * biome * comfort;
        }
    }

    public static Breakdown of(ProfessionTables.Entry product, int villagerLevel,
                               MarketCategory.BiomeMultipliers biome, double comfort) {
        return new Breakdown(product.amount(), levelMultiplier(villagerLevel, product.tier()),
                biomeMultiplier(biome, product.item()), comfort);
    }

    /** 1.0 for a product at or above the villager's level, then + levelProductionBonus for each level beyond its tier. */
    public static double levelMultiplier(int villagerLevel, int productTier) {
        int levelsBeyond = Math.max(0, villagerLevel - productTier);
        return 1.0 + EmeraldTycoonConfig.LEVEL_PRODUCTION_BONUS.get() * levelsBeyond;
    }

    /** Above 1 where the item's category is plentiful (scarcity under 1), below 1 where it is scarce. */
    public static double biomeMultiplier(MarketCategory.BiomeMultipliers biome, Item item) {
        double scarcity = biome.forCategory(PriceCatalog.resolve(item).category());
        double strength = EmeraldTycoonConfig.BIOME_PRODUCTION_STRENGTH.get();
        return strength == 1.0 ? 1.0 / scarcity : Math.pow(scarcity, -strength);
    }
}
