package com.create.EmeraldTycoon.config;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class EmeraldTycoonConfig 
{
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    public static final ModConfigSpec.IntValue BELL_SEARCH_RADIUS = BUILDER
            .comment("Radius in blocks around a General Market to search for the nearest Bell.")
            .defineInRange("bellSearchRadius", 48, 8, 256);
    
    public static final ModConfigSpec.IntValue BELL_RELOCATION_RADIUS = BUILDER
            .comment("Maximum distance in blocks from a broken Bell where placing a new Bell reclaims the old village UUID.")
            .defineInRange("bellRelocationRadius", 24, 1, 128);

    public static final ModConfigSpec.IntValue BELL_GRACE_DAYS = BUILDER
            .comment("Number of in-game days after a Bell is broken during which a replacement Bell can rebind the original village UUID.")
            .defineInRange("bellGraceDays", 7, 0, 365);

    public static final ModConfigSpec.IntValue MARKET_LINK_RADIUS = BUILDER
            .comment("Maximum block distance Input and Export blocks can link to a General Market.")
            .defineInRange("marketLinkRadius", 24, 4, 128);

    public static final ModConfigSpec.DoubleValue CENSUS_RADIUS = BUILDER
            .comment("Radius in blocks around a General Market used to count villagers and professions.")
            .defineInRange("censusRadius", 64.0, 16.0, 256.0);

    public static final ModConfigSpec.IntValue MAX_CATCHUP_DAYS = BUILDER
            .comment("Maximum number of in-game days simulated during a single lazy daily market check.")
            .defineInRange("maxCatchupDays", 30, 1, 365);

    public static final ModConfigSpec.DoubleValue EMPTY_STOCK_DEMAND_MULTIPLIER = BUILDER
            .comment("Price demand multiplier when a village has 0 stock of an item (dead economy baseline).")
            .defineInRange("emptyStockDemandMultiplier", 2.0, 1.0, 10.0);

    public static final ModConfigSpec.DoubleValue OVERSUPPLY_FLOOR_MULTIPLIER = BUILDER
            .comment("Minimum price multiplier when an item is heavily oversupplied.")
            .defineInRange("oversupplyFloorMultiplier", 0.35, 0.05, 1.0);

    public static final ModConfigSpec.DoubleValue EXPORT_SPREAD = BUILDER
            .comment("Multiplier applied when exporting/buying items out of the village market.")
            .defineInRange("exportSpread", 1.15, 0.5, 5.0);

    public static final ModConfigSpec.DoubleValue INPUT_SPREAD = BUILDER
            .comment("Multiplier applied when inputting/selling items into the village market.")
            .defineInRange("inputSpread", 0.85, 0.1, 3.0);

    public static final ModConfigSpec.DoubleValue ENCHANT_LEVEL_BONUS = BUILDER
            .comment("Extra value per enchantment level on an item, as a share of its base price (0.25 = +25% per level). Curses don't count.")
            .defineInRange("enchantLevelBonus", 0.25, 0.0, 5.0);

    public static final ModConfigSpec.DoubleValue UNWANTED_ITEM_MULTIPLIER = BUILDER
            .comment("Price multiplier for items no villager trade or recipe currently needs. Selling is still allowed; it just pays less.")
            .defineInRange("unwantedItemMultiplier", 0.6, 0.05, 1.0);
    
    
    
    public static final ModConfigSpec.BooleanValue VIOLENT_RIOT_EFFECTS = BUILDER
            .comment("If true, violent riots turn villagers into pillagers and spawn raiders. This cannot be undone.")
            .define("violentRiotEffects", false);

    public static final ModConfigSpec.IntValue STOCK_BUFFER_DAYS = BUILDER
            .comment("Days of consumption a village tries to keep in stock (sets the price threshold).")
            .defineInRange("stockBufferDays", 8, 1, 64);

    public static final ModConfigSpec.DoubleValue SUBSISTENCE_OUTPUT = BUILDER
            .comment("Chance a villager with none of their needs met still produces something each day.")
            .defineInRange("subsistenceOutput", 0.25, 0.0, 1.0);

    public static final ModConfigSpec.IntValue PRODUCTION_STOCK_CAP = BUILDER
            .comment("Villagers stop adding an item once the village holds this many.")
            .defineInRange("productionStockCap", 256, 0, 100000);

    public static final ModConfigSpec.IntValue DAILY_INCOME_PER_TIER = BUILDER
            .comment("Fragments added to the village bank per villager tier per fully supplied day (9 = 1 emerald).")
            .defineInRange("dailyIncomeFragmentsPerTier", 3, 0, 1000);

    public static final ModConfigSpec.IntValue DAILY_VILLAGER_XP = BUILDER
            .comment("Profession XP a fully supplied villager gains per day. 0 disables.")
            .defineInRange("dailyVillagerXp", 2, 0, 100);

    public static final ModConfigSpec.DoubleValue LEVEL_PRODUCTION_BONUS = BUILDER
            .comment("Each level a villager has gained beyond a product's tier adds this much to that product's daily output,",
                    "so earlier recipes keep getting better as they level up. 0.25 = +25% per level (a level 3 villager makes a tier 1 product at x1.5).",
                    "What the product uses up does not change. 0 turns the bonus off.")
            .defineInRange("levelProductionBonus", 0.25, 0.0, 2.0);

    public static final ModConfigSpec.DoubleValue BIOME_PRODUCTION_STRENGTH = BUILDER
            .comment("How strongly the biome changes how much a villager makes. Output is divided by the biome's scarcity for the product's",
                    "category (biome_multipliers.json) raised to this power: 1.0 = full effect (scarcity 1.25 makes 20% less, 0.8 makes 25% more),",
                    "0.5 = about half the effect, 0 = the biome is ignored. Prices and stock targets are not affected.")
            .defineInRange("biomeProductionStrength", 1.0, 0.0, 2.0);

    public static final ModConfigSpec.BooleanValue REQUESTS_ENABLED = BUILDER
            .comment("Special orders: players pay a fee and a villager makes a special item (enchanted gear and the like) from the village stock.",
                    "False turns special orders off. Villager wishes are separate (see wishChancePerDay).")
            .define("requestsEnabled", true);

    public static final ModConfigSpec.DoubleValue REQUEST_FEE_MULTIPLIER = BUILDER
            .comment("Fee for a special order = the finished item's value (enchantments included) x this. 0 makes orders free (otherwise at least 1 fragment).")
            .defineInRange("requestFeeMultiplier", 0.25, 0.0, 100.0);

    public static final ModConfigSpec.IntValue REQUEST_MAX_QUEUE = BUILDER
            .comment("Most open special orders a single villager can have at once.")
            .defineInRange("requestMaxQueue", 3, 1, 64);

    public static final ModConfigSpec.DoubleValue WISH_CHANCE_PER_DAY = BUILDER
            .comment("Chance each day that a villager with no open wish asks for an item their profession values. 0 turns wishes off.")
            .defineInRange("wishChancePerDay", 0.15, 0.0, 1.0);

    public static final ModConfigSpec.IntValue WISH_LIFETIME_DAYS = BUILDER
            .comment("Days a villager keeps hoping for an item before they give up on it.")
            .defineInRange("wishLifetimeDays", 7, 1, 60);

    public static final ModConfigSpec.IntValue WISH_BONUS_DAYS = BUILDER
            .comment("Days a villager stays delighted after a player gives them what they wished for.")
            .defineInRange("wishBonusDays", 7, 1, 60);

    public static final ModConfigSpec.DoubleValue WISH_COMFORT_BONUS = BUILDER
            .comment("Comfort a delighted villager gains for as long as the bonus lasts (shown on their Chronicle page).",
                    "It also raises the village's comfort by this amount shared across all villagers.")
            .defineInRange("wishComfortBonus", 0.30, 0.0, 1.0);

    public static final ModConfigSpec.BooleanValue VILLAGER_MENU_ENABLED = BUILDER
            .comment("Right-clicking a villager of a village with a General Market opens the villager menu (comfort details",
                    "and requests) instead of the vanilla trade screen. False restores vanilla trading everywhere.")
            .define("villagerMenuEnabled", true);

    public static final ModConfigSpec.IntValue CARAVAN_BLOCKS_PER_DAY = BUILDER
            .comment("Distance a caravan or migration covers in one in-game day. Sets the travel time.")
            .defineInRange("caravanBlocksPerDay", 1000, 50, 100000);

    public static final ModConfigSpec.IntValue TRAIN_BLOCKS_PER_DAY = BUILDER
            .comment("Track covered in one in-game day by villagers travelling with a Create train. Trips up to this",
                    "long are planned as one day each way; longer ones are rounded up to whole days.")
            .defineInRange("trainBlocksPerDay", 15000, 100, 1000000);

    public static final ModConfigSpec.IntValue CARAVAN_MIN_VILLAGERS = BUILDER
            .comment("Villagers needed to form a trading caravan.")
            .defineInRange("caravanMinVillagers", 3, 1, 16);

    public static final ModConfigSpec.BooleanValue CARAVAN_NEEDS_TAMED_ANIMALS = BUILDER
            .comment("Only tamed horses, mules and other transport animals can join a caravan or migration.")
            .define("caravanNeedsTamedAnimals", true);

    public static final ModConfigSpec.DoubleValue HEALTH_COMFORT_PENALTY = BUILDER
            .comment("Comfort lost each day if every villager were at 0 health. Scales with the health they are missing.")
            .defineInRange("healthComfortPenalty", 0.40, 0.0, 1.0);

    public static final ModConfigSpec.DoubleValue FOOD_TIER2_COMFORT = BUILDER
            .comment("Comfort added when every villager ate a tier 2 food today.")
            .defineInRange("foodTier2Comfort", 0.07, 0.0, 1.0);

    public static final ModConfigSpec.DoubleValue FOOD_TIER3_COMFORT = BUILDER
            .comment("Comfort added when every villager ate a tier 3 food today.")
            .defineInRange("foodTier3Comfort", 0.15, 0.0, 1.0);

    public static final ModConfigSpec.IntValue REJUVENATION_SECONDS = BUILDER
            .comment("Length of the daily Regeneration a fed, hurt villager gets. The food tier sets its level (I to III).",
                    "At 10 seconds that heals about 4, 8 or 16 health. 0 disables.")
            .defineInRange("rejuvenationSeconds", 10, 0, 120);

    public static final ModConfigSpec.DoubleValue LITTER_COMFORT_THRESHOLD = BUILDER
            .comment("Villagers whose personal comfort (Chronicle page) is below this may litter.")
            .defineInRange("litterComfortThreshold", 0.90, 0.0, 2.0);

    public static final ModConfigSpec.DoubleValue LITTER_PER_DAY = BUILDER
            .comment("Average times per day an unhappy villager drops litter. 0 disables.")
            .defineInRange("litterPerDay", 2.0, 0.0, 100.0);

    public static final ModConfigSpec.IntValue LITTER_MAX_ITEMS = BUILDER
            .comment("No more litter appears while this many litter stacks are lying around the village.")
            .defineInRange("litterMaxStacks", 32, 1, 512);

    public static final ModConfigSpec.IntValue PROJECT_BLOCKS_PER_BUILDER = BUILDER
            .comment("Blocks one assigned builder adds to a village project per day, before comfort.")
            .defineInRange("projectBlocksPerBuilder", 8, 1, 512);

    public static final ModConfigSpec.IntValue PROJECT_MAX_BLOCKS = BUILDER
            .comment("Largest schematic, in blocks, that a Project Block accepts.")
            .defineInRange("projectMaxBlocks", 20000, 16, 100000);

    public static final ModConfigSpec.IntValue PROJECT_TICKS_PER_BLOCK = BUILDER
            .comment("Ticks one builder on site takes to add a block (20 = 1 second). Two builders take half as long.")
            .defineInRange("projectTicksPerBlock", 100, 10, 12000);

    //must be last
    public static final ModConfigSpec SPEC = BUILDER.build();

    private EmeraldTycoonConfig() {}
}