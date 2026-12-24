package com.create.EmeraldTycoon.block;

import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;
import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.economy.BiomePriceManager;
import com.create.EmeraldTycoon.economy.CurrencyMath;
import com.create.EmeraldTycoon.economy.MarketCategory;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillageEconomySaveData;
import com.create.EmeraldTycoon.economy.VillageMarketUpdater;
import com.create.EmeraldTycoon.economy.VillagerRoster;
import com.create.EmeraldTycoon.economy.db.EconomyDatabaseManager;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import com.create.EmeraldTycoon.registry.ModBlockEntities;
import com.mojang.serialization.MapCodec;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Map;

import javax.annotation.Nullable;

public class GeneralMarketBlock extends BaseEntityBlock {
    public static final MapCodec<GeneralMarketBlock> CODEC = simpleCodec(GeneralMarketBlock::new);

    /** Matches the model: 12 pixels tall, with the book floating in the space above. */
    private static final VoxelShape SHAPE = Block.box(0.0, 0.0, 0.0, 16.0, 12.0, 16.0);

    public GeneralMarketBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    protected boolean useShapeForLightOcclusion(BlockState state) {
        return true;
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new GeneralMarketBlockEntity(pos, state);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!(level instanceof ServerLevel serverLevel)) {
        	return;
        }
        if(level.getBlockEntity(pos) instanceof GeneralMarketBlockEntity marketBE) 
        {
            VillageEconomySaveData.get(serverLevel).registerMarketPos(pos);
            BlockPos linked = marketBE.linkNearestBell(serverLevel);
            VillagerRoster.nearby(serverLevel, pos).forEach(VillagerRoster::ensureNamed);
            if (placer instanceof ServerPlayer player) {
                if (linked != null) {
                	
                	VillageEconomy created = VillageEconomySaveData.get(serverLevel).getEconomy(marketBE.getVillageId());
                	if(created != null)
                	{
                		seedStarterStockIfEmpty(created);
                	}
                	
                	VillageEconomy economy = marketBE.syncAndGetEconomy(serverLevel);
                	if(economy != null)
                	{
                		EconomyDatabaseManager.syncVillageToDatabase(economy);
                	}
                	
                    player.displayClientMessage(
                            Component.literal("General Market linked to village bell at "
                                    + linked.getX() + ", " + linked.getY() + ", " + linked.getZ())
                                    .withStyle(ChatFormatting.GREEN),
                            true
                    );
                } else {
                    player.displayClientMessage(
                            Component.literal("Warning: No village bell within "
                                    + EmeraldTycoonConfig.MARKET_LINK_RADIUS.get()
                                    + " blocks. Operating in standalone mode.")
                                    .withStyle(ChatFormatting.YELLOW),
                            true
                    );
                }
            }
        }
    }
    
    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && level instanceof ServerLevel serverLevel) {
            VillageEconomySaveData.get(serverLevel).unregisterMarketPos(pos);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    private static void seedStarterStockIfEmpty(VillageEconomy economy) {
        if (!economy.getAllItemStock().isEmpty() || !economy.getVariantStock().isEmpty()) {
            return;
        }
        // Starter goods villagers can sell right away
        economy.addItemStock(ResourceLocation.withDefaultNamespace("bread"), 16);
        economy.addItemStock(ResourceLocation.withDefaultNamespace("wheat"), 32);
        economy.addItemStock(ResourceLocation.withDefaultNamespace("apple"), 12);
        economy.addItemStock(ResourceLocation.withDefaultNamespace("coal"), 16);
        economy.addItemStock(ResourceLocation.withDefaultNamespace("iron_ingot"), 8);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hitResult) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (!(level instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer serverPlayer)) {
            return InteractionResult.PASS;
        }
        if (!(serverLevel.getBlockEntity(pos) instanceof GeneralMarketBlockEntity marketBE)) {
            return InteractionResult.PASS;
        }
        
        
        
        BlockPos immutablePos = pos.immutable();
        VillageEconomy economy = marketBE.syncAndGetEconomy(serverLevel);
        Map<VillagerProfession, Integer> census = economy != null
                ? VillageMarketUpdater.scanVillageCensus(serverLevel, immutablePos)
                : Map.of();
        MarketCategory.BiomeMultipliers biomeMults = BiomePriceManager.resolve(serverLevel.getBiome(immutablePos));
        String initialStatus = economy == null ? "No linked village within range." : "";

        serverPlayer.openMenu(
                new SimpleMenuProvider(
                        (containerId, playerInv, p) -> new GeneralMarketMenu(containerId, playerInv, immutablePos),
                        Component.literal("General Market")
                ),
                buf -> buf.writeBlockPos(immutablePos)
        );
        
        if (serverPlayer.containerMenu instanceof GeneralMarketMenu openedMenu
                && openedMenu.getMarketPos().equals(immutablePos)) {
            openedMenu.populateVillageGoods(serverLevel, economy);
            openedMenu.syncToPlayer(serverPlayer, economy, census, biomeMults, initialStatus);
        }

        return InteractionResult.CONSUME;
    }
    
    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) {
        	return createTickerHelper(type, ModBlockEntities.GENERAL_MARKET_BLOCK.get(), GeneralMarketBlockEntity::bookAnimationTick);
        }
        return createTickerHelper(type, ModBlockEntities.GENERAL_MARKET_BLOCK.get(), GeneralMarketBlockEntity::serverTick);
    }

}