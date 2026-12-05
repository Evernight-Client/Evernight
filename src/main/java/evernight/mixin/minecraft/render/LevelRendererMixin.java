package evernight.mixin.minecraft.render;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.framegraph.FrameGraphBuilder;
import com.mojang.blaze3d.framegraph.FramePass;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.resource.ResourceHandle;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import evernight.client.ClientAccess;
import evernight.client.ClientContext;
import evernight.client.events.render.BlockOutlineRenderEvent;
import evernight.client.events.render.WorldRenderEvent;
import evernight.client.managers.registry.RenderTargetRegistry;
import evernight.client.managers.player.RotationManager;
import evernight.client.modules.player.Freecam.FreecamModule;
import evernight.client.render.util.EntityRenderStateAccess;
import evernight.client.render.shader.IrisShaderBridge;
import evernight.client.render.shader.LevelRendererFramebufferAccess;
import evernight.client.render.util.RenderUtils;
import it.unimi.dsi.fastutil.Stack;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.MultiBufferSource.BufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.fog.FogRenderer.FogMode;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.client.renderer.state.LevelRenderState;
import net.minecraft.client.renderer.state.WeatherRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.ARGB;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.At.Shift;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

import java.util.concurrent.atomic.AtomicBoolean;
import evernight.client.modules.render.Ambience.AmbienceModule;
import evernight.client.modules.render.CameraTweaks.CameraTweaksModule;
import evernight.client.modules.render.Chams.ChamsModule;
import evernight.client.modules.render.NoRender.NoRenderModule;
import evernight.client.modules.render.Skybox.SkyboxModule;

@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin implements ClientAccess, LevelRendererFramebufferAccess {
    private static final CameraTweaksModule cameraTweaks = ClientContext.getModule(CameraTweaksModule.class);
    private static final AmbienceModule ambienceModule = ClientContext.getModule(AmbienceModule.class);
    private static final NoRenderModule noRenderModule = ClientContext.getModule(NoRenderModule.class);
    private static final FreecamModule freecam = ClientContext.getModule(FreecamModule.class);
    private static final SkyboxModule skyboxModule = ClientContext.getModule(SkyboxModule.class);
    private static final ChamsModule chamsModule = ClientContext.getModule(ChamsModule.class);
    @Unique
    private PoseStack worldPoseStack;
    @Unique
    private AtomicBoolean savedHideGui;
    @Shadow
    @Nullable
    private ClientLevel level;
    @Shadow
    @Nullable
    private RenderTarget entityOutlineTarget;
    @Shadow
    @Final
    private LevelTargetBundle targets;
    @Unique
    private Stack<RenderTarget> entityOutlineTargetStack;
    @Unique
    private Stack<ResourceHandle<RenderTarget>> entityOutlineHandleStack;

    // Mojang leaves the sky render pass lambda unnamed.
    @ModifyArgs(
            method = "method_62215(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;Lnet/minecraft/client/renderer/state/SkyRenderState;Lnet/minecraft/client/renderer/SkyRenderer;)V",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;setShaderFog(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V")
    )
    private static void applySkyFogSlice(Args arguments) {
        if (skyboxModule.isToggled() && skyboxModule.splitFogSetting.getValue()
                && skyboxModule.isCurrentDimensionEnabled()) {
            arguments.set(0, skyboxModule.getSkySlice());
        }
    }

    // Mojang leaves the weather render pass lambda unnamed.
    @WrapWithCondition(
            method = "method_62216(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;IF)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/WeatherEffectRenderer;render(Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/client/renderer/state/WeatherRenderState;)V"
            ))
    private boolean shouldRenderWeather(
            WeatherEffectRenderer weatherRenderer, MultiBufferSource buffers, Vec3 cameraPosition, WeatherRenderState weatherState
    ) {
        return !ambienceModule.isToggled() || !ambienceModule.worldWeatherSetting.getValue()
                || ambienceModule.weatherSetting.getValue() != AmbienceModule.WeatherChoice.CLEAR;
    }

    @Inject(method = "renderLevel", at = @At("RETURN"))
    private void renderWorldEvents(GraphicsResourceAllocator allocator, DeltaTracker deltaTracker,
                                   boolean renderFlag1, Camera camera, Matrix4f inputMatrix1, Matrix4f inputMatrix2, Matrix4f inputMatrix3,
                                   GpuBufferSlice inputBuffer, Vector4f inputColor, boolean renderFlag2, CallbackInfo callback) {
        PoseStack poses = new PoseStack();
        float partialTick = RenderUtils.getPartialTick();
        GpuBufferSlice previousFog = RenderSystem.getShaderFog();
        RenderSystem.setShaderFog(ClientAccess.evernightMinecraft.gameRenderer.fogRenderer
                .getBuffer(FogMode.NONE));
        poses.pushPose();
        RenderUtils.applyCameraRotation(poses);
        // renderLevel receives the exact view matrix and the bob-inclusive world projection, which
        // the depth-based motion blur needs to reconstruct camera-relative positions from depth.
        RenderUtils.WORLD_VIEW_MATRIX.set(inputMatrix1);
        RenderUtils.WORLD_RENDER_PROJECTION_MATRIX.set(inputMatrix2);
        WorldRenderEvent.BeforeDepthClear beforeDepthEvent = WorldRenderEvent.BeforeDepthClear.create(
                poses, partialTick);
        ClientAccess.eventBus.post(beforeDepthEvent);
        RenderUtils.clearDepth(ClientAccess.evernightMinecraft.getMainRenderTarget());
        RenderUtils.setRenderColor(1.0F, 1.0F, 1.0F, 1.0F);
        WorldRenderEvent.Main mainEvent = WorldRenderEvent.Main.create(poses, partialTick);
        ClientAccess.eventBus.post(mainEvent);
        RenderUtils.clearDepth(ClientAccess.evernightMinecraft.getMainRenderTarget());
        WorldRenderEvent.Overlay overlayEvent = WorldRenderEvent.Overlay.create(poses, partialTick);
        ClientAccess.eventBus.post(overlayEvent);
        poses.popPose();
        RenderSystem.setShaderFog(previousFog);
    }

    // Mojang leaves the world render pass lambda unnamed.
    @Inject(
            method = "method_62214(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;Lnet/minecraft/client/renderer/state/LevelRenderState;Lnet/minecraft/util/profiling/ProfilerFiller;Lorg/joml/Matrix4f;Lcom/mojang/blaze3d/resource/ResourceHandle;Lcom/mojang/blaze3d/resource/ResourceHandle;ZLcom/mojang/blaze3d/resource/ResourceHandle;Lcom/mojang/blaze3d/resource/ResourceHandle;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/RenderBuffers;bufferSource()Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;", shift = Shift.BEFORE)
    )
    private void postBeforeBufferSourceEvent(GpuBufferSlice inputBuffer, LevelRenderState renderState,
                                             ProfilerFiller profiler, Matrix4f inputMatrix, ResourceHandle<RenderTarget> firstTarget, ResourceHandle<RenderTarget> secondTarget,
                                             boolean renderFlag, ResourceHandle<RenderTarget> thirdTarget, ResourceHandle<RenderTarget> fourthTarget, CallbackInfo callback,
                                             @Local PoseStack poses) {
        WorldRenderEvent.BeforeBufferSource event = WorldRenderEvent.BeforeBufferSource.create(
                poses, RenderUtils.getPartialTick());
        ClientAccess.eventBus.post(event);
    }

    // Depth-tested world overlays must run after entities and block entities: vanilla renders their
    // models (beds, chests, signs ...) in the main pass, so an overlay drawn before them is painted
    // over and a highlighted block looks like a bare outline. The translucent chunk layer is the
    // first thing that must be drawn after the overlay, hence the second renderGroup call.
    @Inject(
            method = "method_62214(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;Lnet/minecraft/client/renderer/state/LevelRenderState;Lnet/minecraft/util/profiling/ProfilerFiller;Lorg/joml/Matrix4f;Lcom/mojang/blaze3d/resource/ResourceHandle;Lcom/mojang/blaze3d/resource/ResourceHandle;ZLcom/mojang/blaze3d/resource/ResourceHandle;Lcom/mojang/blaze3d/resource/ResourceHandle;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;renderGroup(Lnet/minecraft/client/renderer/chunk/ChunkSectionLayerGroup;Lcom/mojang/blaze3d/textures/GpuSampler;)V",
                    ordinal = 1,
                    shift = Shift.BEFORE)
    )
    private void postBeforeTranslucentTerrainEvent(GpuBufferSlice inputBuffer, LevelRenderState renderState,
                                                   ProfilerFiller profiler, Matrix4f inputMatrix, ResourceHandle<RenderTarget> firstTarget,
                                                   ResourceHandle<RenderTarget> secondTarget, boolean renderFlag, ResourceHandle<RenderTarget> thirdTarget,
                                                   ResourceHandle<RenderTarget> fourthTarget, CallbackInfo callback,
                                                   @Local PoseStack poses) {
        WorldRenderEvent.BeforeTranslucentTerrain event = WorldRenderEvent.BeforeTranslucentTerrain.create(
                poses, RenderUtils.getPartialTick());
        ClientAccess.eventBus.post(event);
    }

    @Inject(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;addMainPass(Lcom/mojang/blaze3d/framegraph/FrameGraphBuilder;Lnet/minecraft/client/renderer/culling/Frustum;Lorg/joml/Matrix4f;Lcom/mojang/blaze3d/buffers/GpuBufferSlice;ZLnet/minecraft/client/renderer/state/LevelRenderState;Lnet/minecraft/client/DeltaTracker;Lnet/minecraft/util/profiling/ProfilerFiller;)V",
                    shift = Shift.BEFORE))
    private void addSkyShaderPass(GraphicsResourceAllocator allocator, DeltaTracker deltaTracker,
                                  boolean renderFlag1, Camera camera, Matrix4f inputMatrix1, Matrix4f inputMatrix2, Matrix4f inputMatrix3,
                                  GpuBufferSlice inputBuffer, Vector4f inputColor, boolean renderFlag2, CallbackInfo callback,
                                  @Local FrameGraphBuilder frameGraph) {
        if (skyboxModule.isToggled() && skyboxModule.shaderSetting.getValue()) {
            FramePass skyFramePass = frameGraph.addPass("sky_evernight");
            this.targets.main = skyFramePass.readsAndWrites(this.targets.main);
            skyFramePass.executes(() -> {
                        ClientContext.shaderRegistry.render("sky", skyboxModule::drawShaderQuad);
                        RenderUtils.INSTANCE.fillRect(this.worldPoseStack, 0.0F, 0.0F, 1.0F, 1.0F, 0);
                    }
            );
        }
    }

    // Mojang leaves the world render pass lambda unnamed.
    @WrapWithCondition(
            method = "method_62214(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;Lnet/minecraft/client/renderer/state/LevelRenderState;Lnet/minecraft/util/profiling/ProfilerFiller;Lorg/joml/Matrix4f;Lcom/mojang/blaze3d/resource/ResourceHandle;Lcom/mojang/blaze3d/resource/ResourceHandle;ZLcom/mojang/blaze3d/resource/ResourceHandle;Lcom/mojang/blaze3d/resource/ResourceHandle;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;renderBlockOutline(Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;Lcom/mojang/blaze3d/vertex/PoseStack;ZLnet/minecraft/client/renderer/state/LevelRenderState;)V"
            ))
    private boolean shouldRenderBlockOutline(
            LevelRenderer renderer, BufferSource bufferSource, PoseStack poseStack, boolean translucent, LevelRenderState renderState
    ) {
        if (!(ClientAccess.evernightMinecraft.hitResult instanceof BlockHitResult)) {
            return true;
        }
        BlockPos blockPos = ((BlockHitResult) ClientAccess.evernightMinecraft.hitResult).getBlockPos();
        BlockOutlineRenderEvent event = new BlockOutlineRenderEvent(
                poseStack, null, blockPos, ClientAccess.evernightMinecraft.level.getBlockState(blockPos));
        ClientAccess.eventBus.post(event);
        return !event.isCancelled();
    }

    @Inject(method = "doesMobEffectBlockSky", at = @At("HEAD"), cancellable = true)
    private void suppressSkyBlindness(Camera camera, CallbackInfoReturnable<Boolean> callback) {
        if (noRenderModule.isToggled() && noRenderModule.blindnessSetting.getValue()) {
            callback.setReturnValue(null);
        }
    }

    @ModifyExpressionValue(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;isSpectator()Z"))
    private boolean applyCameraSpectatorOverride(boolean originalSpectator) {
        return freecam.isToggled()
                || (cameraTweaks.isClipEnabled() && ClientAccess.evernightMinecraft.gameRenderer.getMainCamera().isDetached())
                || originalSpectator;
    }

    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void captureWorldRenderState(GraphicsResourceAllocator allocator, DeltaTracker deltaTracker,
                                         boolean renderFlag1, Camera camera, Matrix4f inputMatrix1, Matrix4f inputMatrix2, Matrix4f inputMatrix3,
                                         GpuBufferSlice inputBuffer, Vector4f inputColor, boolean renderFlag2, CallbackInfo callback) {
        RenderUtils.setPartialTick(deltaTracker.getGameTimeDeltaPartialTick(false));
        this.worldPoseStack = new PoseStack();
    }

    // Mojang leaves the background color render pass lambda unnamed.
    @ModifyExpressionValue(method = "method_62218(Lorg/joml/Vector4f;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/ARGB;colorFromFloat(FFFF)I"))
    private int applySkyboxBackgroundColor(int originalColor) {
        return skyboxModule.isToggled() && skyboxModule.isCurrentDimensionEnabled()
                ? ARGB.color(0, (skyboxModule.backgroundSetting.getValue()).hashCode()) : originalColor;
    }

    @WrapWithCondition(
            method = "submitEntities",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;submit(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lnet/minecraft/client/renderer/state/CameraRenderState;DDDLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;)V"
            ))
    private boolean shouldSubmitVisibleEntity(
            EntityRenderDispatcher dispatcher, EntityRenderState renderState, CameraRenderState cameraState, double x, double y, double z, PoseStack poses, SubmitNodeCollector collector
    ) {
        Entity entity = EntityRenderStateAccess.getEntity(renderState);
        return (!noRenderModule.entitiesSetting.getValue() || entity == null
                || !noRenderModule.shouldHideEntity(entity)) && !chamsModule.shouldRenderThroughWalls(entity);
    }

    @Inject(method = "resize", at = @At("HEAD"))
    private void resizeClientRenderTargets(int width, int height, CallbackInfo callback) {
        RenderTargetRegistry.resizeRenderTargets(width, height);
    }

    @ModifyExpressionValue(method = "extractVisibleEntities", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;isDetached()Z"))
    private boolean applyFreecamDetachedCamera(boolean originalDetached) {
        return freecam.isToggled() || originalDetached;
    }

    @Inject(method = "addWeatherPass", at = @At("HEAD"))
    private void beginWeatherPassColor(
            FrameGraphBuilder frameGraph, GpuBufferSlice fogBuffer, CallbackInfo callback) {
        RenderUtils.setRenderColor(1.0F, 1.0F, 1.0F, 0.25F);
    }

    @Inject(method = "addWeatherPass", at = @At("TAIL"))
    private void resetWeatherPassColor(
            FrameGraphBuilder frameGraph, GpuBufferSlice fogBuffer, CallbackInfo callback) {
        RenderUtils.setRenderColor(1.0F, 1.0F, 1.0F, 1.0F);
    }

    @ModifyExpressionValue(
            method = "renderLevel",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/attribute/EnvironmentAttributeProbe;getValue(Lnet/minecraft/world/attribute/EnvironmentAttribute;F)Ljava/lang/Object;", ordinal = 1)
    )
    private Object applyCloudHeight(Object originalHeight) {
        return skyboxModule.getCloudHeight((Float) originalHeight);
    }

    @ModifyExpressionValue(
            method = "renderLevel",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/attribute/EnvironmentAttributeProbe;getValue(Lnet/minecraft/world/attribute/EnvironmentAttribute;F)Ljava/lang/Object;", ordinal = 0)
    )
    private Object applyCloudColor(Object originalColor) {
        return skyboxModule.isToggled() && skyboxModule.cloudsSetting.getValue()
                ? (skyboxModule.cloudsColorSetting.getValue()).hashCode() : originalColor;
    }

    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void hideGuiForFreecamHands(GraphicsResourceAllocator allocator, DeltaTracker deltaTracker,
                                        boolean renderFlag1, Camera camera, Matrix4f inputMatrix1, Matrix4f inputMatrix2, Matrix4f inputMatrix3,
                                        GpuBufferSlice inputBuffer, Vector4f inputColor, boolean renderFlag2, CallbackInfo callback) {
        if (freecam.shouldHideHands() && IrisShaderBridge.isHandRendererAvailable()) {
            this.savedHideGui = new AtomicBoolean();
            this.savedHideGui.setPlain(ClientAccess.evernightMinecraft.options.hideGui);
            ClientAccess.evernightMinecraft.options.hideGui = true;
        }
    }

    @Inject(method = "renderLevel", at = @At("RETURN"))
    private void restoreGuiAfterFreecamHands(GraphicsResourceAllocator allocator, DeltaTracker deltaTracker,
                                             boolean renderFlag1, Camera camera, Matrix4f inputMatrix1, Matrix4f inputMatrix2, Matrix4f inputMatrix3,
                                             GpuBufferSlice inputBuffer, Vector4f inputColor, boolean renderFlag2, CallbackInfo callback) {
        if (freecam.shouldHideHands() && this.savedHideGui != null) {
            ClientAccess.evernightMinecraft.options.hideGui = this.savedHideGui.getPlain();
            this.savedHideGui = null;
        }
    }

    @Inject(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE_ASSIGN",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;prepareCullFrustum(Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/client/renderer/culling/Frustum;"
            ))
    private void captureCullFrustum(GraphicsResourceAllocator allocator, DeltaTracker deltaTracker,
                                    boolean renderFlag1, Camera camera, Matrix4f inputMatrix1, Matrix4f inputMatrix2, Matrix4f inputMatrix3,
                                    GpuBufferSlice inputBuffer, Vector4f inputColor, boolean renderFlag2, CallbackInfo callback,
                                    @Local Frustum frustum) {
        RotationManager.setFrustum(frustum);
    }

    @Inject(method = "<init>", at = @At("TAIL"))
    private void initializeFramebufferStacks(CallbackInfo callback) {
        this.entityOutlineTargetStack = new ObjectArrayList<>();
        this.entityOutlineHandleStack = new ObjectArrayList<>();
    }

    @Override
    public void evernight$pushFramebuffer(RenderTarget renderTarget) {
        this.entityOutlineTargetStack.push(this.entityOutlineTarget);
        this.entityOutlineTarget = renderTarget;
        this.entityOutlineHandleStack.push(this.targets.entityOutline);
        this.targets.entityOutline = () -> renderTarget;
    }

    @Override
    public void evernight$popFramebuffer() {
        this.entityOutlineTarget = this.entityOutlineTargetStack.pop();
        this.targets.entityOutline = this.entityOutlineHandleStack.pop();
    }
}