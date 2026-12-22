package com.create.EmeraldTycoon.block;

import com.create.EmeraldTycoon.diplomacy.Markers;
import com.mojang.serialization.MapCodec;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * A caravan waypoint or an inn marker. The block only marks a spot: it is recorded in {@link Markers},
 * named from the item (anvil) or with a name tag.
 */
public class MarkerBlock extends Block {
    public enum Kind { WAYPOINT, INN }

    private final Kind kind;

    public MarkerBlock(Kind kind, Properties properties) {
        super(properties);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return simpleCodec(properties -> new MarkerBlock(kind, properties));
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        if (!state.is(oldState.getBlock()) && level instanceof ServerLevel serverLevel
                && serverLevel.dimension() == Level.OVERWORLD) {
            Markers.get(serverLevel).add(kind, pos);
        }
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        if (!(level instanceof ServerLevel serverLevel)) return;
        if (serverLevel.dimension() != Level.OVERWORLD) {
            if (placer instanceof Player player) {
                player.displayClientMessage(Component.literal("Caravans only use markers in the Overworld.")
                        .withStyle(ChatFormatting.YELLOW), true);
            }
            return;
        }
        Component custom = stack.get(DataComponents.CUSTOM_NAME);
        if (custom != null) {
            Markers.get(serverLevel).rename(kind, pos, custom.getString());
        }
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && level instanceof ServerLevel serverLevel
                && serverLevel.dimension() == Level.OVERWORLD) {
            Markers.get(serverLevel).remove(kind, pos);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hitResult) {
        Component custom = stack.get(DataComponents.CUSTOM_NAME);
        if (!stack.is(Items.NAME_TAG) || custom == null) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (level instanceof ServerLevel serverLevel && serverLevel.dimension() == Level.OVERWORLD) {
            Markers.get(serverLevel).rename(kind, pos, custom.getString());
            if (!player.hasInfiniteMaterials()) stack.shrink(1);
            player.displayClientMessage(Component.literal("Named " + custom.getString())
                    .withStyle(ChatFormatting.GREEN), true);
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                               BlockHitResult hitResult) {
        if (level instanceof ServerLevel serverLevel) {
            if (serverLevel.dimension() == Level.OVERWORLD) {
                Markers markers = Markers.get(serverLevel);
                markers.add(kind, pos);
                player.displayClientMessage(Component.literal(markers.name(kind, pos) + " (" + pos.getX() + ", "
                        + pos.getY() + ", " + pos.getZ() + ")").withStyle(ChatFormatting.GREEN), true);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
