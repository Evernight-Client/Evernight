package evernight.mixin.minecraft.render;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import evernight.client.ClientContext;
import evernight.client.modules.render.NoRender.NoRenderModule;
import evernight.client.modules.render.Xray.XrayModule;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.model.BlockModelPart;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

import java.util.List;

@Mixin(ModelBlockRenderer.class)
public class ModelBlockRendererMixin {
    private static final XrayModule xrayModule = ClientContext.getModule(XrayModule.class);
    private static final NoRenderModule noRenderModule = ClientContext.getModule(NoRenderModule.class);

    @Inject(method = {"tesselateWithAO", "tesselateWithoutAO"}, at = @At("HEAD"), cancellable = true)
    private void suppressHiddenBlockEntityMesh(
            BlockAndTintGetter level, List<BlockModelPart> parts, BlockState blockState, BlockPos blockPos, PoseStack poses, VertexConsumer vertices, boolean checkSides, int packedOverlay, CallbackInfo callback
    ) {
        if (XrayModule.getInstance().isToggled() && !XrayModule.getInstance().shouldRenderBlock(blockPos,
                blockState.getBlock()) && XrayModule.getInstance().shouldHideUnselectedBlocks()) {
            callback.cancel();
        } else {
            if (noRenderModule.shouldHideBlockEntity(blockState)) {
                callback.cancel();
            }
        }
    }

    @ModifyArgs(
            method = "putQuadData",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/VertexConsumer;putBulkData(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lnet/minecraft/client/renderer/block/model/BakedQuad;[FFFFF[II)V")
    )
    private void applyXrayQuadAlpha(
            Args arguments, @Local(argsOnly = true) BlockPos blockPos, @Local(argsOnly = true) BlockState blockState
    ) {
        if (xrayModule.isToggled() && !xrayModule.alphaSetting.isAtMinimum() && !xrayModule.alphaSetting
                .isAtMaximum() && !xrayModule.shouldRenderBlock(blockPos, blockState.getBlock())) {
            arguments.set(6, (xrayModule.alphaSetting.getValue()).intValue() / 100.0F);
        }
    }
}