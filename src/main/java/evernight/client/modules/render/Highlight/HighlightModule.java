package evernight.client.modules.render.Highlight;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.PoseStack.Pose;
import com.mojang.blaze3d.vertex.VertexFormat.Mode;
import evernight.client.ClientAccess;
import evernight.client.ClientContext;
import evernight.client.events.render.BlockOutlineRenderEvent;
import evernight.client.events.core.EventHandler;
import evernight.client.events.render.WorldRenderEvent;
import evernight.client.managers.registry.ModuleRegistry;
import evernight.client.modules.Module;
import evernight.client.modules.ModuleCategory;
import evernight.client.modules.exploit.Reach.ReachModule;
import evernight.client.render.util.ClientRenderTypes;
import evernight.client.render.mesh.MeshBuffer;
import evernight.client.render.mesh.VertexGeometry;
import evernight.client.render.mesh.WorldBoxRenderer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult.Type;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4f;

import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import evernight.client.settings.core.NamedEntry;
import evernight.client.settings.core.Setting;
import evernight.client.settings.types.BooleanSetting;
import evernight.client.settings.types.ColorSetting;
import evernight.client.settings.types.EnumSetting;
import evernight.client.settings.types.NumberSetting;

public class HighlightModule extends Module {
    private static final Set<Block> EXCLUDED_AIR_PLACE_BLOCKS;
    private static final MeshBuffer FILL_BUFFER;
    private static final MeshBuffer OUTLINE_BUFFER;
    private static ReachModule reach;

    static {
        Block cactus = Blocks.CACTUS;
        Block chorusFlower = Blocks.CHORUS_FLOWER;
        Block snow = Blocks.SNOW;
        Block mossCarpet = Blocks.MOSS_CARPET;
        Block pointedDripstone = Blocks.POINTED_DRIPSTONE;
        Block bamboo = Blocks.BAMBOO;
        EXCLUDED_AIR_PLACE_BLOCKS = Set.of(cactus, chorusFlower, snow, mossCarpet, pointedDripstone, bamboo);
        FILL_BUFFER = MeshBuffer.create(8192);
        OUTLINE_BUFFER = MeshBuffer.create(8192);
        reach = ClientContext.getModule(ReachModule.class);
    }

    private final Setting<HighlightMode> modeSetting;
    private final Setting<Boolean> slideSetting;
    private final Setting<Integer> slideTimeSetting;
    private final Setting<Double> maxDistanceSetting;
    private final Setting<Boolean> depthSetting;
    private final Setting<Boolean> unreachableSetting;
    private final Setting<Float> lineWidthSetting;
    private final Setting<Color> colorSetting;
    private final Setting<Color> fillColorSetting;

    private List<AABB> slideFromBoxes;
    private List<AABB> slideTargetBoxes;
    private Vec3 slideFromAnchor = Vec3.ZERO;
    private Vec3 slideTargetAnchor = Vec3.ZERO;
    private long slideStartedAtMillis;
    private ClientLevel slideLevel;

    public HighlightModule() {
        super("Highlight", ModuleCategory.RENDER, "blockhighlight");
        this.modeSetting = this.add(new EnumSetting<>("Mode", HighlightMode.SIMPLE));
        Setting<Boolean> slide = this.add(new BooleanSetting("Slide", true).markVisibilityDependency());
        this.slideSetting = slide;
        this.slideTimeSetting = this.add(new NumberSetting<Integer>("SlideTime", 50, 1, 1000)
                .withUnit("ms").dependsOn(slide));
        this.maxDistanceSetting = this.add(new NumberSetting<Double>("MaxDistance", 8.0D, 1.0D, 32.0D)
                .withUnit("m").dependsOn(slide));
        this.depthSetting = this.add(new BooleanSetting("Depth", false));
        this.unreachableSetting = this.add(new BooleanSetting("Unreachable", false));
        this.lineWidthSetting = this.add(new NumberSetting<>("LineWidth", 1.0F, 0.1F, 3.0F));
        this.colorSetting = this.add(new ColorSetting("Color", new Color(1992137215, true)));
        this.fillColorSetting = this.add(new ColorSetting("FillColor", new Color(12425727, true)));
        this.setDrawn(false);
        this.unreachableSetting.addVisibilityPredicate(ignoredValue -> {
            ReachModule reachModule = reach;
            if (reachModule.isToggled()) {
                Setting<Boolean> liquidPlaceSetting = reach.liquidPlaceSetting;
                Boolean liquidPlaceEnabled = liquidPlaceSetting.getValue();
                if (liquidPlaceEnabled) {
                    return true;
                }
                Setting<Boolean> airPlaceSetting = reach.airPlaceSetting;
                Boolean airPlaceEnabled = airPlaceSetting.getValue();
                return airPlaceEnabled;
            }
            return false;
        });
    }

    public static void bindModuleDependencies(ModuleRegistry registry) {
        reach = registry.getModule(ReachModule.class);
    }

    @Override
    public void onDisable() {
        this.resetSlide();
    }

    private BlockHitResult getHighlightHitResult() {
        ReachModule reachModule = reach;
        if (reachModule.isToggled()) {
            Setting<Boolean> ghostHandSetting = reach.ghostHandSetting;
            Boolean ghostHandEnabled = ghostHandSetting.getValue();
            if (ghostHandEnabled) {
                ReachModule ghostHandReceiver = reach;
                BlockHitResult ghostHandHit = ghostHandReceiver.getGhostHandHitResult();
                if (ghostHandHit != null) {
                    if (ghostHandHit.getType() != Type.MISS) {
                        if (ghostHandHit.getBlockPos() != null) {
                            ghostHandReceiver = reach;
                            return ghostHandReceiver.getGhostHandHitResult();
                        }
                    }
                }
            }
        }
        if (!this.isAirPlaceHighlight()) {
            if (ClientAccess.evernightMinecraft.hitResult instanceof BlockHitResult crosshairHit) {
                if (crosshairHit.getType() != Type.MISS) {
                    return crosshairHit;
                }
            }
            return null;
        } else {
            return ReachModule.raycastForPlacement() instanceof BlockHitResult placementHit ? placementHit
                    : null;
        }
    }

    private boolean isAirPlaceHighlight() {
        ReachModule reachModule = reach;
        if (!reachModule.isToggled()) {
            return false;
        }
        Setting<Boolean> airPlaceSetting = reach.airPlaceSetting;
        Boolean airPlaceEnabled = airPlaceSetting.getValue();
        if (!airPlaceEnabled) {
            return false;
        }
        Item heldItem = (ClientAccess.evernightMinecraft.player.getMainHandItem()).getItem();
        if (this.isAirPlaceBlockItem(heldItem)) {
            return true;
        }
        heldItem = (ClientAccess.evernightMinecraft.player.getOffhandItem()).getItem();
        return this.isAirPlaceBlockItem(heldItem);
    }

    private boolean shouldKeepVanillaOutline() {
        return (this.unreachableSetting.getValue()) && this.unreachableSetting.isVisible();
    }

    private boolean isAirPlaceBlockItem(Item item) {
        if (!(item instanceof BlockItem blockItem)) {
            return false;
        }
        Block block = blockItem.getBlock();
        return !(block instanceof VegetationBlock || block instanceof GrowingPlantBlock
                || block instanceof CarpetBlock || block instanceof CoralFanBlock || block instanceof StandingSignBlock)
                && !EXCLUDED_AIR_PLACE_BLOCKS.contains(block);
    }

    @EventHandler
    private void onBlockOutlineRender(BlockOutlineRenderEvent event) {
        if (!this.shouldKeepVanillaOutline()) {
            event.cancel();
        }
    }

    /**
     * Collects the world-space boxes of the block under the crosshair, or an empty list when nothing
     * should be drawn. This is the single place that reads the current target, so the transition
     * state below only ever sees stable world coordinates.
     */
    private List<HighlightBox> collectHighlightBoxes() {
        List<HighlightBox> boxes = new ArrayList<>();
        if (this.isWorldUnavailable()) {
            return boxes;
        }
        BlockHitResult hitResult = this.getHighlightHitResult();
        if (hitResult == null) {
            return boxes;
        }
        BlockPos blockPos = hitResult.getBlockPos();
        if (this.isCameraInsideBlock(blockPos)) {
            return boxes;
        }
        ClientLevel level = ClientAccess.evernightMinecraft.level;
        BlockState blockState = level.getBlockState(blockPos);
        if (!this.isAirPlaceHighlight()) {
            if (blockState.getBlock() instanceof AirBlock) {
                return boxes;
            }
        }
        VoxelShape shape = blockState.getShape(level, blockPos);
        if (shape.isEmpty()) {
            if (this.isAirPlaceHighlight()) {
                AABB airPlaceBox = Shapes.block().bounds().move(blockPos);
                boxes.add(new HighlightBox(airPlaceBox, blockPos));
            }
            return boxes;
        }
        if (this.shouldKeepVanillaOutline()) {
            return boxes;
        }
        HighlightMode mode = this.modeSetting.getValue();
        if (mode == HighlightMode.COMPLEX) {
            List<AABB> shapeBoxes = shape.toAabbs();
            for (AABB box : shapeBoxes) {
                boxes.add(new HighlightBox(box.move(blockPos), blockPos));
            }
        } else if (mode == HighlightMode.SIDE) {
            AABB sideBox = shape.bounds();
            Direction face = hitResult.getDirection();
            Vec3 boxSize = new Vec3(sideBox.getXsize(), sideBox.getYsize(), sideBox.getZsize());
            Vec3 halfExtents = new Vec3(face.getStepX() == 0 ? 0.5D : 0.0D,
                    face.getStepY() == 0 ? 0.5D : 0.0D, face.getStepZ() == 0 ? 0.5D : 0.0D);
            Vec3 faceExtents = halfExtents.multiply(boxSize);
            AABB centerBox = new AABB(sideBox.getCenter(), sideBox.getCenter());
            Vec3 faceOffset = ((face.getUnitVec3()).multiply(boxSize)).scale(0.5D);
            AABB movedFaceBox = centerBox.move(faceOffset);
            sideBox = movedFaceBox.inflate(faceExtents.x, faceExtents.y, faceExtents.z);
            boxes.add(new HighlightBox(sideBox.move(blockPos), blockPos));
        } else {
            boxes.add(new HighlightBox(shape.bounds().move(blockPos), blockPos));
        }
        return boxes;
    }

    /**
     * Whether the camera sits inside the highlighted block. The box would wrap around the eye and put
     * its faces between the near plane and the camera, which smears the translucent fill over the
     * whole screen, so the target is dropped instead until the camera leaves the block.
     */
    private boolean isCameraInsideBlock(BlockPos blockPos) {
        Vec3 cameraPosition = ClientAccess.evernightMinecraft.gameRenderer.getMainCamera().position();
        return BlockPos.containing(cameraPosition).equals(blockPos);
    }

    private void renderHighlightBoxes(PoseStack poseStack, HighlightModule.BoxRenderer renderer) {
        List<HighlightBox> targets = this.collectHighlightBoxes();
        if (targets.isEmpty()) {
            this.resetSlide();
            return;
        }
        List<AABB> targetBoxes = new ArrayList<>(targets.size());
        for (HighlightBox target : targets) {
            targetBoxes.add(target.bounds());
        }
        Vec3 anchor = Vec3.atLowerCornerOf(targets.get(0).blockPos());
        List<AABB> renderBoxes = this.updateSlide(targetBoxes, anchor);
        for (int index = 0; index < targets.size(); index++) {
            AABB renderBox = index < renderBoxes.size() ? renderBoxes.get(index) : targetBoxes.get(index);
            renderer.submit(poseStack, renderBox, targets.get(index).blockPos());
        }
    }

    /**
     * Advances the block-to-block transition and returns the boxes to draw for this frame.
     *
     * <p>Switching targets starts a new linear transition from the boxes currently on screen, so a
     * quick sweep across several blocks keeps following instead of snapping back. A single old box
     * morphs its bounds into the new one, while multi-box shapes (Complex mode) slide as a group from
     * the previous anchor to the new one. Once the duration elapses the boxes are the exact target
     * boxes again, i.e. aligned to the world grid, and an over-long jump skips the transition
     * entirely.
     */
    private List<AABB> updateSlide(List<AABB> targetBoxes, Vec3 targetAnchor) {
        long nowMillis = System.currentTimeMillis();
        ClientLevel level = ClientAccess.evernightMinecraft.level;
        if (level != this.slideLevel) {
            this.resetSlide();
            this.slideLevel = level;
        }
        if (!this.slideSetting.getValue()) {
            this.snapSlide(targetBoxes, targetAnchor, nowMillis);
            return targetBoxes;
        }
        if (this.slideTargetBoxes != null && this.slideTargetBoxes.equals(targetBoxes)) {
            return this.currentSlideBoxes(nowMillis);
        }
        List<AABB> previousBoxes = this.slideTargetBoxes == null ? null : this.currentSlideBoxes(nowMillis);
        Vec3 previousAnchor = this.slideTargetBoxes == null ? null : this.currentSlideAnchor(nowMillis);
        this.slideTargetBoxes = targetBoxes;
        this.slideTargetAnchor = targetAnchor;
        this.slideStartedAtMillis = nowMillis;
        double maxDistance = this.maxDistanceSetting.getValue();
        if (previousBoxes == null || previousAnchor == null
                || previousAnchor.distanceTo(targetAnchor) > maxDistance) {
            this.snapSlide(targetBoxes, targetAnchor, nowMillis);
            return targetBoxes;
        }
        if (previousBoxes.size() == 1 && targetBoxes.size() == 1) {
            this.slideFromBoxes = List.of(previousBoxes.get(0));
        } else {
            Vec3 offset = previousAnchor.subtract(targetAnchor);
            List<AABB> fromBoxes = new ArrayList<>(targetBoxes.size());
            for (AABB box : targetBoxes) {
                fromBoxes.add(box.move(offset));
            }
            this.slideFromBoxes = fromBoxes;
        }
        this.slideFromAnchor = previousAnchor;
        return this.currentSlideBoxes(nowMillis);
    }

    private void snapSlide(List<AABB> targetBoxes, Vec3 targetAnchor, long nowMillis) {
        this.slideTargetBoxes = targetBoxes;
        this.slideTargetAnchor = targetAnchor;
        this.slideFromBoxes = targetBoxes;
        this.slideFromAnchor = targetAnchor;
        this.slideStartedAtMillis = nowMillis;
    }

    private List<AABB> currentSlideBoxes(long nowMillis) {
        List<AABB> targetBoxes = this.slideTargetBoxes;
        List<AABB> fromBoxes = this.slideFromBoxes;
        if (targetBoxes == null || fromBoxes == null || fromBoxes.size() != targetBoxes.size()) {
            return targetBoxes;
        }
        float progress = this.slideProgress(nowMillis);
        if (progress >= 1.0F) {
            return targetBoxes;
        }
        List<AABB> boxes = new ArrayList<>(targetBoxes.size());
        for (int index = 0; index < targetBoxes.size(); index++) {
            boxes.add(interpolateBox(fromBoxes.get(index), targetBoxes.get(index), progress));
        }
        return boxes;
    }

    private Vec3 currentSlideAnchor(long nowMillis) {
        float progress = this.slideProgress(nowMillis);
        if (progress >= 1.0F) {
            return this.slideTargetAnchor;
        }
        Vec3 fromAnchor = this.slideFromAnchor;
        return new Vec3(
                Mth.lerp(progress, fromAnchor.x, this.slideTargetAnchor.x),
                Mth.lerp(progress, fromAnchor.y, this.slideTargetAnchor.y),
                Mth.lerp(progress, fromAnchor.z, this.slideTargetAnchor.z));
    }

    private float slideProgress(long nowMillis) {
        int durationMillis = Math.max(1, this.slideTimeSetting.getValue());
        float progress = (float) (nowMillis - this.slideStartedAtMillis) / durationMillis;
        return Mth.clamp(progress, 0.0F, 1.0F);
    }

    private static AABB interpolateBox(AABB from, AABB to, float progress) {
        return new AABB(
                Mth.lerp(progress, from.minX, to.minX),
                Mth.lerp(progress, from.minY, to.minY),
                Mth.lerp(progress, from.minZ, to.minZ),
                Mth.lerp(progress, from.maxX, to.maxX),
                Mth.lerp(progress, from.maxY, to.maxY),
                Mth.lerp(progress, from.maxZ, to.maxZ));
    }

    private void resetSlide() {
        this.slideFromBoxes = null;
        this.slideTargetBoxes = null;
        this.slideTargetAnchor = Vec3.ZERO;
        this.slideFromAnchor = Vec3.ZERO;
        this.slideStartedAtMillis = 0L;
        this.slideLevel = null;
    }

    @EventHandler
    private void onWorldRender(WorldRenderEvent.Main event) {
        Setting<Boolean> depthSetting = this.depthSetting;
        Boolean depthEnabled = depthSetting.getValue();
        if (!depthEnabled) {
            PoseStack highlightPoseStack = event.getPoseStack();
            HighlightModule.BoxRenderer renderer = (poseStack, worldBox, blockPos) -> {
                Setting<Color> fillColorSetting = this.fillColorSetting;
                WorldBoxRenderer.fillBox(poseStack, worldBox, fillColorSetting.getValue());
                Color outlineColor = this.colorSetting.getValue();
                Float lineWidth = this.lineWidthSetting.getValue();
                WorldBoxRenderer.outlineBox(poseStack, worldBox, outlineColor, lineWidth);
            };
            this.renderHighlightBoxes(highlightPoseStack, renderer);
        }
    }

    @EventHandler
    private void onBeforeTranslucentTerrain(WorldRenderEvent.BeforeTranslucentTerrain event) {
        Setting<Boolean> depthSetting = this.depthSetting;
        Boolean depthEnabled = depthSetting.getValue();
        if (depthEnabled) {
            FILL_BUFFER.begin(Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            OUTLINE_BUFFER.begin(Mode.LINES, DefaultVertexFormat.POSITION_COLOR_NORMAL_LINE_WIDTH);
            PoseStack highlightPoseStack = event.getPoseStack();
            HighlightModule.BoxRenderer renderer = (poseStack, worldBox, blockPos) -> {
                float inflation = 0.002F;
                Setting<HighlightMode> modeSetting = this.modeSetting;
                if (modeSetting.getValue() == HighlightModule.HighlightMode.SIDE) {
                    inflation = -0.0003F;
                } else {
                    ClientLevel emptyBlockLevel = ClientAccess.evernightMinecraft.level;
                    if (emptyBlockLevel.isEmptyBlock(blockPos)) {
                        inflation = -0.005F;
                    }
                }
                double inflationAmount = inflation;
                AABB expandedBox = worldBox.inflate(inflationAmount);
                MeshBuffer fillBuffer = FILL_BUFFER;
                Pose fillPose = poseStack.last();
                Matrix4f poseMatrix = fillPose.pose();
                Setting<Color> fillColorSetting = this.fillColorSetting;
                Color fillColor = fillColorSetting.getValue();
                VertexGeometry.appendFilledBox(fillBuffer, poseMatrix, expandedBox, fillColor.hashCode());
                MeshBuffer outlineBuffer = OUTLINE_BUFFER;
                Pose outlinePose = poseStack.last();
                Color outlineColor = this.colorSetting.getValue();
                VertexGeometry.appendBoxOutline(
                        outlineBuffer, outlinePose, expandedBox, this.lineWidthSetting.getValue(), outlineColor.hashCode()
                );
            };
            this.renderHighlightBoxes(highlightPoseStack, renderer);
            FILL_BUFFER.draw(ClientRenderTypes.worldFillDepth());
            OUTLINE_BUFFER.draw(ClientRenderTypes.worldLinesDepth());
        }
    }

    /** Simple draws one enclosing box, Side only the crosshair face, Complex every box of the shape. */
    public enum HighlightMode implements NamedEntry {
        SIMPLE("Simple"),
        SIDE("Side"),
        COMPLEX("Complex");
        private final String displayName;

        HighlightMode(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String getName() {
            return this.displayName;
        }
    }

    /** One world-space box of the current target together with the block it belongs to. */
    private record HighlightBox(AABB bounds, BlockPos blockPos) {
    }

    private interface BoxRenderer {
        void submit(PoseStack poseStack, AABB worldBox, BlockPos blockPos);
    }
}
