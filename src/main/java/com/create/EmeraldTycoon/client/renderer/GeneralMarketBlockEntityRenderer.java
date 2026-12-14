package com.create.EmeraldTycoon.client.renderer;

import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.model.BookModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.Material;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

public class GeneralMarketBlockEntityRenderer implements BlockEntityRenderer<GeneralMarketBlockEntity> {

    // Uses vanilla's enchanting table book texture out of the box (no extra PNG required!).
    // To use a custom green/gold ledger book texture instead, swap this ResourceLocation to:
    // ResourceLocation.fromNamespaceAndPath("emeraldtycoon", "entity/general_market_book")
    // and place a 64x32 texture at assets/emeraldtycoon/textures/entity/general_market_book.png
    public static final Material BOOK_LOCATION = new Material(
            TextureAtlas.LOCATION_BLOCKS,
            ResourceLocation.withDefaultNamespace("entity/enchanting_table_book")
    );

    private final BookModel bookModel;

    public GeneralMarketBlockEntityRenderer(BlockEntityRendererProvider.Context context) {
        this.bookModel = new BookModel(context.bakeLayer(ModelLayers.BOOK));
    }

    @Override
    public void render(GeneralMarketBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        poseStack.pushPose();
        // Position floating 0.75 blocks above the base (right above the 12px pedestal)
        poseStack.translate(0.5F, 0.75F, 0.5F);

        float elapsed = (float) be.time + partialTick;
        poseStack.translate(0.0F, 0.1F + Mth.sin(elapsed * 0.1F) * 0.01F, 0.0F);

        float rotDelta = be.rot - be.oRot;
        while (rotDelta >= (float) Math.PI) rotDelta -= ((float) Math.PI * 2F);
        while (rotDelta < -(float) Math.PI) rotDelta += ((float) Math.PI * 2F);

        float interpolatedRot = be.oRot + rotDelta * partialTick;
        poseStack.mulPose(Axis.YP.rotation(-interpolatedRot));
        poseStack.mulPose(Axis.ZP.rotationDegrees(80.0F));

        float flip = Mth.lerp(partialTick, be.oFlip, be.flip);
        float leftPage = Mth.frac(flip + 0.25F) * 1.6F - 0.3F;
        float rightPage = Mth.frac(flip + 0.75F) * 1.6F - 0.3F;
        float openAmount = Mth.lerp(partialTick, be.oOpen, be.open);

        this.bookModel.setupAnim(
                elapsed,
                Mth.clamp(leftPage, 0.0F, 1.0F),
                Mth.clamp(rightPage, 0.0F, 1.0F),
                openAmount
        );

        // Sample light from the air block above the pedestal so partial-block occlusion doesn't force packedLight to 0
        int effectiveLight = be.getLevel() != null
                ? LevelRenderer.getLightColor(be.getLevel(), be.getBlockPos().above())
                : packedLight;

        VertexConsumer vertexConsumer = BOOK_LOCATION.buffer(bufferSource, RenderType::entitySolid);
        this.bookModel.render(poseStack, vertexConsumer, effectiveLight, packedOverlay, -1);
        poseStack.popPose();
    }
}