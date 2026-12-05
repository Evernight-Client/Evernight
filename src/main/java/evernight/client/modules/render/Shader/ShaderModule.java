package evernight.client.modules.render.Shader;

import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.PoseStack;
import evernight.client.ClientAccess;
import evernight.client.ClientContext;
import evernight.client.events.core.EventHandler;
import evernight.client.events.player.LocalPlayerTickEvent;
import evernight.client.events.render.WorldRenderEvent;
import evernight.client.managers.registry.ModuleRegistry;
import evernight.client.managers.player.RotationManager;
import evernight.client.managers.registry.ShaderRegistry;
import evernight.client.modules.Module;
import evernight.client.modules.ModuleCategory;
import evernight.client.modules.player.Freecam.FreecamModule;
import evernight.client.render.color.ColorUtils;
import evernight.client.render.font.FontRenderer;
import evernight.client.render.util.RenderUtils;
import evernight.client.utils.entity.EntityUtils;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.CachedPerspectiveProjectionMatrixBuffer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.fish.AbstractFish;
import net.minecraft.world.entity.animal.squid.Squid;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownExperienceBottle;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

import java.awt.*;
import java.util.Comparator;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import evernight.client.modules.render.NameTags.NameTagsModule;
import evernight.client.modules.render.NoRender.NoRenderModule;
import evernight.client.settings.core.NamedEntry;
import evernight.client.settings.core.Setting;
import evernight.client.settings.core.SettingLabelCondition;
import evernight.client.settings.types.BooleanSetting;
import evernight.client.settings.types.ColorSetting;
import evernight.client.settings.types.EnumSetting;
import evernight.client.settings.types.NumberSetting;
import evernight.client.integrations.entityculling.EntityCullingOverrides;

public class ShaderModule extends Module {
    private static NameTagsModule nameTagsModule = ClientContext.getModule(NameTagsModule.class);
    private static FreecamModule freecamModule = ClientContext.getModule(FreecamModule.class);
    private static NoRenderModule noRenderModule = ClientContext.getModule(NoRenderModule.class);
    public final Setting<ShaderChoice> shaderSetting;
    public final Setting<Float> fadeSetting;
    public final Setting<Integer> lineWidthSetting;
    public final Setting<Boolean> fastLinesSetting;
    public final Setting<Float> stepSetting;
    public final Setting<Float> speedSetting;
    public final Setting<Float> rainbowSpeedSetting;
    public final Setting<Float> lineStrengthSetting;
    public final Setting<Float> fillStrengthSetting;
    public final Setting<Boolean> imageSetting;
    public final Setting<Float> overlayAlphaSetting;
    public final Setting<Boolean> glowSetting;
    public final Setting<Integer> qualitySetting;
    public final Setting<Float> weightSetting;
    public final Setting<Boolean> innerSetting;
    public final Setting<Boolean> decoratorSetting;
    public final Setting<TypeChoice> typeSetting;
    public final Setting<Integer> radiusSetting;
    public final Setting<Float> alphaSetting;
    public final Setting<Boolean> smoothSetting;
    public final Setting<Color> fillSetting;
    public final Setting<Color> fillSecondSetting;
    public final Setting<Color> outlineColorSetting;
    public final Setting<Color> outlineSecondSetting;
    public final Setting<Boolean> handsSetting;
    public final Setting<Boolean> handFillSetting;
    public final Setting<Boolean> outlineSetting;
    public final Setting<Boolean> optimizedSetting;
    private final Setting<Integer> rangeSetting;
    private final Setting<Boolean> crystalsSetting;
    private final Setting<Integer> crystalRangeSetting;
    private final Setting<Boolean> itemsSetting;
    private final Setting<Integer> itemRangeSetting;
    private final Setting<Boolean> animalsSetting;
    private final Setting<Boolean> hostilesSetting;
    private final Setting<Boolean> playersSetting;
    private final Setting<Boolean> selfSetting;
    private final Setting<Boolean> expSetting;
    private final Setting<Boolean> pearlsSetting;
    private final Setting<Boolean> minecartsSetting;
    private final Setting<Boolean> deadSetting;
    private final Setting<Boolean> nameTagsSetting;
    private final ObjectArrayList<RenderTargetEntry> renderTargets;
    private float minimumClusterAlpha;

    public ShaderModule() {
        super("Shader", ModuleCategory.RENDER);
        this.shaderSetting = this.add(new EnumSetting<>("Shader", ShaderModule.ShaderChoice.SOLID));
        String rangeKey = "Range";
        this.rangeSetting = this.add(new NumberSetting<>(rangeKey, 60, 1, 300).withUnit("m"));
        this.rangeSetting.setBoundaryLabel("Unlimited", SettingLabelCondition.MAX);
        this.fadeSetting = this.add(new NumberSetting<>("Fade", 100.0F, 25.0F, 100.0F).withUnit("%"));
        this.lineWidthSetting = this.add(new NumberSetting<>("LineWidth", 1, 0, 10));
        Predicate<Object> fastLinesVisibility = ignored -> this.lineWidthSetting.getValue() > 2;
        this.fastLinesSetting = this.add(new BooleanSetting("FastLines", false, fastLinesVisibility));
        Predicate<Object> stepVisibility = ignored -> this.shaderSetting.getValue() == ShaderModule.ShaderChoice.GRADIENT;
        this.stepSetting = this.add(new NumberSetting<>("Step", 0.5F, 0.1F, 2.0F, stepVisibility));
        Predicate<Object> speedVisibility = ignored -> this.shaderSetting.getValue() == ShaderModule.ShaderChoice.GRADIENT;
        this.speedSetting = this.add(new NumberSetting<>("Speed", 1.0F, 0.1F, 5.0F, speedVisibility));
        Predicate<Object> rainbowSpeedVisibility = ignored -> this.shaderSetting.getValue() == ShaderModule.ShaderChoice.RAINBOW;
        this.rainbowSpeedSetting = this.add(new NumberSetting<>("Speed", 1.0F, 0.0F, 5.0F, rainbowSpeedVisibility));
        Predicate<Object> lineStrengthVisibility = ignored -> this.shaderSetting.getValue() == ShaderModule.ShaderChoice.RAINBOW;
        this.lineStrengthSetting = this.add(new NumberSetting<>("LineStrength", 1.0F, 0.0F, 5.0F, lineStrengthVisibility));
        Predicate<Object> fillStrengthVisibility = ignored -> this.shaderSetting.getValue() == ShaderModule.ShaderChoice.RAINBOW;
        this.fillStrengthSetting = this.add(new NumberSetting<>("FillStrength", 1.0F, 0.0F, 5.0F, fillStrengthVisibility));
        Setting<Boolean> imageRegistered = this.add(new BooleanSetting("Image", false).markVisibilityDependency());
        this.imageSetting = imageRegistered;
        this.overlayAlphaSetting = this.add(new NumberSetting<>("OverlayAlpha", 1.0F, 0.0F, 1.0F).dependsOn(imageRegistered));
        Predicate<Object> glowVisibility = ignored -> this.lineWidthSetting.getValue() > 0;
        Setting<Boolean> glowRegistered = this.add(new BooleanSetting("Glow", false, glowVisibility).markAsGroup().markVisibilityDependency());
        this.glowSetting = glowRegistered;
        this.qualitySetting = this.add(new NumberSetting<>("Quality", 1, 1, 6).dependsOn(glowRegistered));
        this.weightSetting = this.add(new NumberSetting<>("Weight", 1.0F, 0.0F, 10.0F).dependsOn(glowRegistered));
        this.innerSetting = this.add(new BooleanSetting("Inner", true).dependsOn(glowRegistered));
        Setting<Boolean> decoratorRegistered = this.add(new BooleanSetting("Decorator", false).markAsGroup().markVisibilityDependency());
        this.decoratorSetting = decoratorRegistered;
        this.typeSetting = this.add(new EnumSetting<>("Type", ShaderModule.TypeChoice.NONE).dependsOn(decoratorRegistered));
        this.radiusSetting = this.add(new NumberSetting<>("Radius", 5, 2, 20).dependsOn(decoratorRegistered));
        this.alphaSetting = this.add(new NumberSetting<>("Alpha", 1.0F, 0.0F, 1.0F).dependsOn(decoratorRegistered));
        Setting<Boolean> colorsRegistered = this.add(new BooleanSetting("Colors", false).markAsGroup().markVisibilityDependency());
        this.smoothSetting = this.add(new BooleanSetting("Smooth", true).dependsOn(colorsRegistered));
        this.fillSetting = this.add(new ColorSetting("Fill", new Color(2025691647, true)).dependsOn(colorsRegistered));
        Predicate<Object> fillSecondVisibility = ignored -> this.shaderSetting.getValue() == ShaderModule.ShaderChoice.GRADIENT;
        this.fillSecondSetting = this.add(new ColorSetting("FillSecond", new Color(1936677274, true), fillSecondVisibility)
                .dependsOn(colorsRegistered));
        this.outlineColorSetting = this.add(new ColorSetting("Outline", new Color(-4351489, true)).dependsOn(colorsRegistered));
        Predicate<Object> outlineSecondVisibility = ignored -> this.shaderSetting.getValue() == ShaderModule.ShaderChoice.GRADIENT;
        this.outlineSecondSetting = this.add(new ColorSetting("OutlineSecond", new Color(-8625746, true), outlineSecondVisibility)
                .dependsOn(colorsRegistered));
        Setting<Boolean> targetsRegistered = this.add(new BooleanSetting("Targets", true).markAsGroup().markVisibilityDependency());
        Setting<Boolean> handsRegistered = this.add(new BooleanSetting("Hands", true).markVisibilityDependency().dependsOn(targetsRegistered));
        this.handsSetting = handsRegistered;
        this.handFillSetting = this.add(new BooleanSetting("Fill", true).dependsOn(targetsRegistered, handsRegistered));
        this.outlineSetting = this.add(new BooleanSetting("Outline", true).dependsOn(targetsRegistered, handsRegistered));
        this.optimizedSetting = this.add(new BooleanSetting("Optimized", true).dependsOn(targetsRegistered, handsRegistered));
        Setting<Boolean> crystalsRegistered = this.add(new BooleanSetting("Crystals", false).markVisibilityDependency().dependsOn(targetsRegistered));
        this.crystalsSetting = crystalsRegistered;
        this.crystalRangeSetting = this.add(new NumberSetting<>("Range", 60, 1, 300).withUnit("m")
                .dependsOn(targetsRegistered, crystalsRegistered));
        this.crystalRangeSetting.setBoundaryLabel("Unlimited", SettingLabelCondition.MAX);
        Setting<Boolean> itemsRegistered = this.add(new BooleanSetting("Items", false).markVisibilityDependency().dependsOn(targetsRegistered));
        this.itemsSetting = itemsRegistered;
        this.itemRangeSetting = this.add(new NumberSetting<>("Range", 60, 1, 300).withUnit("m")
                .dependsOn(targetsRegistered, itemsRegistered));
        this.itemRangeSetting.setBoundaryLabel("Unlimited", SettingLabelCondition.MAX);
        this.animalsSetting = this.add(new BooleanSetting("Animals", false).dependsOn(targetsRegistered));
        this.hostilesSetting = this.add(new BooleanSetting("Hostiles", false).dependsOn(targetsRegistered));
        Setting<Boolean> playersRegistered = this.add(new BooleanSetting("Players", false).markVisibilityDependency().dependsOn(targetsRegistered));
        this.playersSetting = playersRegistered;
        this.selfSetting = this.add(new BooleanSetting("Self", false).dependsOn(playersRegistered));
        this.expSetting = this.add(new BooleanSetting("Exp", false).dependsOn(targetsRegistered));
        this.pearlsSetting = this.add(new BooleanSetting("Pearls", false).dependsOn(targetsRegistered));
        this.minecartsSetting = this.add(new BooleanSetting("Minecarts", false).dependsOn(targetsRegistered));
        this.deadSetting = this.add(new BooleanSetting("Dead", false).dependsOn(targetsRegistered));
        this.nameTagsSetting = this.add(new BooleanSetting("NameTags", false).dependsOn(targetsRegistered));
        this.renderTargets = new ObjectArrayList<>(128);
        this.minimumClusterAlpha = 1.0F;
        this.radiusSetting.setConfigName("DecoratorRadius");
        this.alphaSetting.setConfigName("DecoratorAlpha");
        this.handFillSetting.setConfigName("HandsFill");
        this.outlineSetting.setConfigName("HandsOutline");
        this.speedSetting.setConfigName("GradientSpeed");
        this.itemRangeSetting.setConfigName("ItemRange");
        this.crystalRangeSetting.setConfigName("CrystalRange");
        this.fadeSetting.setBoundaryLabel("None", SettingLabelCondition.MAX);
        this.fadeSetting.addVisibilityPredicate(ignored -> this.shaderSetting.getValue() != ShaderModule.ShaderChoice.SOLID);
        this.handFillSetting.addVisibilityPredicate(ignored -> !this.optimizedSetting.getValue());
        this.outlineSetting.addVisibilityPredicate(ignored -> !this.optimizedSetting.getValue());
    }

    public static void bindModules(ModuleRegistry registry) {
        nameTagsModule = registry.getModule(NameTagsModule.class);
        freecamModule = registry.getModule(FreecamModule.class);
        noRenderModule = registry.getModule(NoRenderModule.class);
    }

    public Color applyClusterAlpha(Color color) {
        float alphaMultiplier = this.minimumClusterAlpha;
        if (ClientContext.shaderRegistry.renderingHands) {
            alphaMultiplier = 1.0F;
        }
        return ColorUtils.withAlpha(color, (int) (alphaMultiplier * color.getAlpha()));
    }

    public float getOverlayAlpha() {
        if (ClientContext.shaderRegistry.renderingHands) {
            return this.overlayAlphaSetting.getValue();
        }
        return this.overlayAlphaSetting.getValue() * this.minimumClusterAlpha;
    }

    public boolean shouldSkipHandFill() {
        return ClientContext.shaderRegistry.renderingHands && !this.handFillSetting.getValue();
    }

    public boolean includesNameTags() {
        return this.isToggled() && this.nameTagsSetting.getValue();
    }

    public boolean shouldSkipHandOutline() {
        return ClientContext.shaderRegistry.renderingHands && !this.outlineSetting.getValue();
    }

    private GpuBufferSlice getHandProjectionBuffer() {
        DeltaTracker deltaTracker = ClientAccess.evernightMinecraft.getDeltaTracker();
        float partialTick = deltaTracker.getGameTimeDeltaPartialTick(true);
        Camera camera = ClientAccess.evernightMinecraft.gameRenderer.getMainCamera();
        CachedPerspectiveProjectionMatrixBuffer projectionBuffer = ClientAccess.evernightMinecraft.gameRenderer.hud3dProjectionMatrixBuffer;
        int width = (ClientAccess.evernightMinecraft.getWindow()).getWidth();
        int height = (ClientAccess.evernightMinecraft.getWindow()).getHeight();
        float fov = ClientAccess.evernightMinecraft.gameRenderer.getFov(camera, partialTick, false);
        return projectionBuffer.getBuffer(width, height, fov);
    }

    @Override
    public String getInfo() {
        Setting<ShaderChoice> shaderOption = this.shaderSetting;
        return FontRenderer.capitalize(shaderOption.getValue());
    }

    private void renderEntity(WorldRenderEvent event, Entity entity) {
        if (!entity.isAlive()) {
            Boolean renderDead = this.deadSetting.getValue();
            if (!renderDead && entity instanceof LivingEntity) {
                return;
            }
        }
        PoseStack poseStack = event.getPoseStack();
        CameraRenderState cameraState = ClientAccess.evernightMinecraft.gameRenderer.getLevelRenderState().cameraRenderState;
        Vec3 cameraPosition = (ClientAccess.evernightMinecraft.gameRenderer.getMainCamera()).position();
        float partialTick = event.getPartialTick();
        double xPartialTick = partialTick;
        double previousX = entity.xOld;
        double currentX = entity.getX();
        double relativeX = Mth.lerp(xPartialTick, previousX, currentX) - cameraPosition.x;
        double yPartialTick = partialTick;
        double previousY = entity.yOld;
        double currentY = entity.getY();
        double relativeY = Mth.lerp(yPartialTick, previousY, currentY) - cameraPosition.y;
        double zPartialTick = partialTick;
        double previousZ = entity.zOld;
        double currentZ = entity.getZ();
        double relativeZ = Mth.lerp(zPartialTick, previousZ, currentZ) - cameraPosition.z;
        float rawFadePercent = (this.fadeSetting.getValue());
        float fadeStart = rawFadePercent / 1e+02F;
        float positionPartialTick = partialTick;
        Vec3 interpolatedPosition = entity.getPosition(positionPartialTick);
        double distanceToCamera = cameraPosition.distanceTo(interpolatedPosition);
        float distanceAlpha = (float) (distanceToCamera / this.getEntityRange(entity));
        if (distanceAlpha >= fadeStart) {
            float distanceBeyondFade = distanceAlpha - fadeStart;
            float fadeProgressValue = distanceBeyondFade / (1.0F - fadeStart);
            float fadeProgress = fadeProgressValue;
            distanceAlpha = 1.0F - Mth.clamp(fadeProgress, 0.0F, 1.0F);
        } else {
            distanceAlpha = 1.0F;
        }
        double alphaForVisibility = distanceAlpha;
        if (alphaForVisibility <= 0.01D) {
            return;
        }
        byte renderColorArgb = -1;
        ShaderRegistry.setRenderColor(renderColorArgb);
        RenderUtils.setColorAlpha(distanceAlpha);
        EntityRenderDispatcher dispatcherForExtraction = ClientAccess.evernightMinecraft.getEntityRenderDispatcher();
        float extractPartialTick = partialTick;
        EntityRenderState renderState = dispatcherForExtraction.extractEntity(entity, extractPartialTick);
        EntityRenderDispatcher dispatcherForRenderer = ClientAccess.evernightMinecraft.getEntityRenderDispatcher();
        EntityRenderer<?, ? super EntityRenderState> entityRenderer = dispatcherForRenderer.getRenderer(renderState);
        Vec3 renderOffset = entityRenderer.getRenderOffset(renderState);
        poseStack.pushPose();
        double translatedX = relativeX + renderOffset.x;
        double translatedY = relativeY + renderOffset.y;
        double translatedZ = relativeZ + renderOffset.z;
        poseStack.translate(translatedX, translatedY, translatedZ);
        SubmitNodeCollector submitNodes = ShaderRegistry.getSubmitNodes();
        entityRenderer.submit(renderState, poseStack, submitNodes, cameraState);
        ShaderRegistry.finishFeatureRendering();
        poseStack.popPose();
        RenderUtils.setColorAlpha(1.0F);
    }

    @EventHandler
    private void onLocalPlayerTickEvent(LocalPlayerTickEvent event) {
        Optional<Float> minimumAlphaCandidate = this.renderTargets.stream().map(this::getTargetClusterAlpha)
                .min(Comparator.naturalOrder());
        this.minimumClusterAlpha = minimumAlphaCandidate.orElse(1.0F);
    }

    @EventHandler(priority = -1000)
    private void onWorldRender(WorldRenderEvent.Overlay event) {
        EntityCullingOverrides.disableCulling();
        (event.getPoseStack()).pushPose();
        Supplier<RenderTarget> nameTagTargetSupplier = NameTagsModule.NAME_TAG_RENDER_TARGET;
        RenderTarget nameTagTarget = nameTagTargetSupplier.get();
        ShaderModule.ShaderChoice shader = this.shaderSetting.getValue();
        String shaderId = shader.getId();
        ObjectArrayList<RenderTargetEntry> targetsToClear = this.renderTargets;
        targetsToClear.clear();
        ClientLevel level = ClientAccess.evernightMinecraft.level;
        for (Entity entity : level.entitiesForRendering()) {
            if (this.isShaderTarget(entity)) {
                Vec3 cameraPosition = (ClientAccess.evernightMinecraft.gameRenderer.getMainCamera()).position();
                Vec3 entityPosition = entity.position();
                double negativeDistanceSquared = -cameraPosition.distanceToSqr(entityPosition);
                ObjectArrayList<RenderTargetEntry> targetsForAdd = this.renderTargets;
                ShaderModule.RenderTargetEntry target = new ShaderModule.RenderTargetEntry(entity, negativeDistanceSquared);
                targetsForAdd.add(target);
            }
        }
        this.renderTargets.sort(Comparator.comparingDouble(RenderTargetEntry::negativeDistanceSquared));
        Boolean handsEnabled = this.handsSetting.getValue();
        if (handsEnabled) {
            Boolean optimizedHands = this.optimizedSetting.getValue();
            if (optimizedHands) {
                this.renderHands(event);
            }
        }
        Boolean nameTagsEnabled = this.nameTagsSetting.getValue();
        if (nameTagsEnabled) {
            NameTagsModule nameTagsForBlit = nameTagsModule;
            if (nameTagsForBlit.isToggled()) {
                GpuTextureView mainColorTexture = (ClientAccess.evernightMinecraft.getMainRenderTarget()).getColorTextureView();
                nameTagTarget.blitAndBlendToTexture(mainColorTexture);
            }
        }
        ShaderRegistry registryForMainPass = ClientContext.shaderRegistry;
        Runnable mainPass = () -> {
            Boolean callbackNameTagsEnabled = this.nameTagsSetting.getValue();
            if (callbackNameTagsEnabled) {
                NameTagsModule callbackNameTagsModule = nameTagsModule;
                if (callbackNameTagsModule.isToggled()) {
                    ShaderRegistry.getBufferSource().setColorArgb(-1);
                    RenderUtils.blitToMain(nameTagTarget);
                }
            }
            ObjectArrayList<RenderTargetEntry> targetsForRender = this.renderTargets;
            Consumer<ShaderModule.RenderTargetEntry> renderTarget = targetToRender -> {
                Entity entityToRender = targetToRender.entity();
                this.renderEntity(event, entityToRender);
            };
            targetsForRender.forEach(renderTarget);
            ShaderRegistry.getBufferSource().setColorArgb(-1);
            Boolean callbackOptimizedEnabled = this.optimizedSetting.getValue();
            if (callbackOptimizedEnabled) {
                Boolean callbackHandsEnabled = this.handsSetting.getValue();
                if (callbackHandsEnabled) {
                    ClientContext.shaderRegistry.renderingHands = true;
                    this.renderHands(event);
                    ClientContext.shaderRegistry.renderingHands = false;
                }
            }
        };
        registryForMainPass.render(shaderId, mainPass);
        Setting<Boolean> separatePassOption = this.optimizedSetting;
        Boolean optimizedPassEnabled = separatePassOption.getValue();
        if (!optimizedPassEnabled) {
            Setting<Boolean> separateHandsOption = this.handsSetting;
            Boolean separateHandsEnabled = separateHandsOption.getValue();
            if (separateHandsEnabled) {
                this.renderHands(event);
                ClientContext.shaderRegistry.renderingHands = true;
                ShaderRegistry registryForHandsPass = ClientContext.shaderRegistry;
                Runnable handsPass = () -> {
                    ShaderRegistry.getBufferSource().setColorArgb(-1);
                    this.renderHands(event);
                };
                registryForHandsPass.render(shaderId, handsPass);
                ClientContext.shaderRegistry.renderingHands = false;
            }
        }
        PoseStack poseForPop = event.getPoseStack();
        poseForPop.popPose();
        EntityCullingOverrides.restoreCulling();
    }

    public Color blendSettingColors(Setting<Color> firstSetting, Setting<Color> secondSetting) {
        Color firstColorValue = firstSetting.getValue();
        Color secondColor = secondSetting.getValue();
        return this.blendColorsHsb(firstColorValue, secondColor);
    }

    private float getTargetClusterAlpha(ShaderModule.RenderTargetEntry target) {
        Entity entity = target.entity();
        if (entity != null) {
            NoRenderModule noRenderForToggle = noRenderModule;
            if (noRenderForToggle.isToggled()) {
                Boolean noClusterEnabled = noRenderModule.noClusterSetting.getValue();
                if (noClusterEnabled) {
                    Vec3 playerPositionValue = ClientAccess.evernightMinecraft.player.position();
                    Vec3 entityPosition = entity.position();
                    double distance = playerPositionValue.distanceTo(entityPosition);
                    float entityWidth = entity.getBbWidth();
                    if (distance <= entityWidth && entity != ClientAccess.evernightMinecraft.player) {
                        float distanceFraction = (float) (distance / entityWidth);
                        float rawClusterAlphaPercent = (noRenderModule.clusterAlphaSetting.getValue()).intValue();
                        float clusterAlpha = rawClusterAlphaPercent / 255.0F;
                        return clusterAlpha + distanceFraction * (1.0F - clusterAlpha);
                    }
                }
            }
        }
        return 1.0F;
    }

    public Color blendColorsHsb(Color firstColor, Color secondColor) {
        int firstRed = firstColor.getRed();
        int firstGreen = firstColor.getGreen();
        int firstBlue = firstColor.getBlue();
        float[] firstHsb = Color.RGBtoHSB(firstRed, firstGreen, firstBlue, null);
        int secondRed = secondColor.getRed();
        int secondGreen = secondColor.getGreen();
        int secondBlue = secondColor.getBlue();
        float[] secondHsb = Color.RGBtoHSB(secondRed, secondGreen, secondBlue, null);
        float hueDifference = secondHsb[0] - firstHsb[0];
        if (hueDifference > 0.5F) {
            float firstHueToWrap = firstHsb[0];
            firstHsb[0] = firstHueToWrap + 1.0F;
        } else {
            if (hueDifference < -0.5F) {
                float secondHueToWrap = secondHsb[0];
                secondHsb[0] = secondHueToWrap + 1.0F;
            }
        }
        float[] hsbComponents = new float[3];
        float firstHue = firstHsb[0];
        float weightedFirstHue = firstHue * 0.5F;
        float secondHue = secondHsb[0];
        hsbComponents[0] = weightedFirstHue + secondHue * 0.5F;
        float firstSaturation = firstHsb[1];
        float weightedFirstSaturation = firstSaturation * 0.5F;
        float secondSaturation = secondHsb[1];
        hsbComponents[1] = weightedFirstSaturation + secondSaturation * 0.5F;
        float firstBrightness = firstHsb[2];
        float weightedFirstBrightness = firstBrightness * 0.5F;
        float secondBrightness = secondHsb[2];
        hsbComponents[2] = weightedFirstBrightness + secondBrightness * 0.5F;
        float[] blendedHsb = hsbComponents;
        float hueBeforeWrap = blendedHsb[0];
        float offsetHue = hueBeforeWrap + 1.0F;
        blendedHsb[0] = offsetHue % 1.0F;
        float hueForColor = blendedHsb[0];
        float saturationForColor = blendedHsb[1];
        float blendedBrightness = blendedHsb[2];
        float blendedSaturation = saturationForColor;
        float blendedHue = hueForColor;
        Color blendedColor = Color.getHSBColor(blendedHue, blendedSaturation, blendedBrightness);
        float firstAlpha = firstColor.getAlpha();
        float normalizedFirstAlpha = firstAlpha / 255.0F;
        float weightedFirstAlpha = normalizedFirstAlpha * 0.5F;
        float secondAlpha = secondColor.getAlpha();
        float normalizedSecondAlpha = secondAlpha / 255.0F;
        return ColorUtils.withAlpha(blendedColor, weightedFirstAlpha + normalizedSecondAlpha * 0.5F);
    }

    private void renderHands(WorldRenderEvent event) {
        boolean cameraSleeping;
        Minecraft clientForCameraEntity = ClientAccess.evernightMinecraft;
        if (clientForCameraEntity.getCameraEntity() instanceof LivingEntity cameraEntity) {
            cameraSleeping = cameraEntity.isSleeping();
        } else {
            cameraSleeping = false;
        }
        RenderSystem.backupProjectionMatrix();
        GpuBufferSlice projectionBuffer = this.getHandProjectionBuffer();
        ProjectionType projectionType = ProjectionType.PERSPECTIVE;
        RenderSystem.setProjectionMatrix(projectionBuffer, projectionType);
        Quaternionf cameraRotation = (ClientAccess.evernightMinecraft.gameRenderer.getMainCamera()).rotation();
        Quaternionf inverseRotationDestination = new Quaternionf();
        Quaternionf inverseCameraRotation = cameraRotation.conjugate(inverseRotationDestination);
        Matrix4f viewMatrix = new Matrix4f();
        viewMatrix.rotation(inverseCameraRotation);
        ClientAccess.evernightMinecraft.gameRenderer.renderItemInHand(event.getPartialTick(), cameraSleeping, viewMatrix);
        RenderSystem.restoreProjectionMatrix();
    }

    public boolean isShaderTarget(Entity entity) {
        float range = this.getEntityRange(entity);
        AABB entityBoundsValue = entity.getBoundingBox();
        boolean outsideViewOrRange;
        if (RotationManager.isVisible(entityBoundsValue)) {
            outsideViewOrRange = ClientAccess.evernightMinecraft.player.distanceTo(entity) > range;
        } else {
            outsideViewOrRange = true;
        }
        if (entity instanceof Player player) {
            if (player.isDeadOrDying()) {
                return false;
            }
        }
        if (outsideViewOrRange) {
            return false;
        }
        if (EntityUtils.isFirstPersonCameraEntity(entity)) {
            return false;
        }
        boolean detachedView = (ClientAccess.evernightMinecraft.gameRenderer.getMainCamera()).isDetached();
        if (!detachedView) {
            FreecamModule freecamForToggle = freecamModule;
            detachedView = freecamForToggle.isToggled();
        }
        if (entity instanceof Player) {
            if (detachedView && this.selfSetting.getValue() && entity == ClientAccess.evernightMinecraft.player) {
                return this.playersSetting.getValue();
            }
            return this.playersSetting.getValue() && entity != ClientAccess.evernightMinecraft.player;
        }
        return (entity instanceof ItemEntity && this.itemsSetting.getValue())
                || (entity instanceof ThrownExperienceBottle && this.expSetting.getValue())
                || ((entity instanceof AgeableMob || entity instanceof AbstractFish || entity instanceof Squid)
                && this.animalsSetting.getValue()) || (entity instanceof Enemy && this.hostilesSetting.getValue())
                || (entity instanceof ThrownEnderpearl && this.pearlsSetting.getValue())
                || (entity instanceof EndCrystal && this.crystalsSetting.getValue())
                || (entity instanceof AbstractMinecart && this.minecartsSetting.getValue());
    }

    private float getEntityRange(Entity entity) {
        Setting<Integer> rangeSetting;
        if (entity instanceof EndCrystal) {
            rangeSetting = this.crystalRangeSetting;
        } else if (entity instanceof ItemEntity) {
            rangeSetting = this.itemRangeSetting;
        } else {
            rangeSetting = this.rangeSetting;
        }
        // The maximum step doubles as "Unlimited": no culling and no distance fade.
        return rangeSetting.isAtMaximum() ? Float.MAX_VALUE : rangeSetting.getValue().intValue();
    }

    public enum ShaderChoice implements NamedEntry {
        SOLID("Solid"),
        RAINBOW("Rainbow"),
        GRADIENT("Gradient"),
        BLOOM("Bloom"),
        CUSTOM("Custom");
        private final String displayName;

        ShaderChoice(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String getName() {
            return this.displayName;
        }

        public String getId() {
            Locale locale = Locale.ROOT;
            return this.displayName.toLowerCase(locale);
        }
    }

    public enum TypeChoice implements NamedEntry {
        NONE("None"),
        DOTS("Dots"),
        GRID("Grid");
        private final String displayName;

        TypeChoice(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String getName() {
            return this.displayName;
        }
    }

    private record RenderTargetEntry(Entity entity, double negativeDistanceSquared) {
    }
}