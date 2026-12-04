package evernight.client.events.render;

import com.mojang.blaze3d.vertex.PoseStack;
import evernight.client.events.core.CancellableEvent;

public class WorldRenderEvent extends CancellableEvent {
    protected PoseStack poseStack;
    protected float partialTick;

    public PoseStack getPoseStack() {
        return this.poseStack;
    }

    public float getPartialTick() {
        return this.partialTick;
    }

    public static class BeforeBufferSource extends WorldRenderEvent {
        private static final WorldRenderEvent.BeforeBufferSource INSTANCE = new WorldRenderEvent.BeforeBufferSource();

        public static WorldRenderEvent.BeforeBufferSource create(PoseStack poses, float partialTick) {
            INSTANCE.poseStack = poses;
            INSTANCE.partialTick = partialTick;
            INSTANCE.resetCancellation();
            return INSTANCE;
        }
    }

    /**
     * Posted after the opaque terrain, the entities and the block entities have been drawn and right
     * before the translucent chunk layer. Depth-tested world overlays belong here: vanilla renders
     * block entity and entity models (beds, chests, signs ...) in the main pass, so an overlay drawn
     * earlier gets painted over by them and a highlighted block ends up looking like a bare outline.
     */
    public static class BeforeTranslucentTerrain extends WorldRenderEvent {
        private static final WorldRenderEvent.BeforeTranslucentTerrain INSTANCE =
                new WorldRenderEvent.BeforeTranslucentTerrain();

        public static WorldRenderEvent.BeforeTranslucentTerrain create(PoseStack poses, float partialTick) {
            INSTANCE.poseStack = poses;
            INSTANCE.partialTick = partialTick;
            INSTANCE.resetCancellation();
            return INSTANCE;
        }
    }

    public static class BeforeDepthClear extends WorldRenderEvent {
        private static final WorldRenderEvent.BeforeDepthClear INSTANCE = new WorldRenderEvent.BeforeDepthClear();

        public static WorldRenderEvent.BeforeDepthClear create(PoseStack poses, float partialTick) {
            INSTANCE.poseStack = poses;
            INSTANCE.partialTick = partialTick;
            INSTANCE.resetCancellation();
            return INSTANCE;
        }
    }

    public static class Overlay extends WorldRenderEvent {
        private static final WorldRenderEvent.Overlay INSTANCE = new WorldRenderEvent.Overlay();

        public static WorldRenderEvent.Overlay create(PoseStack poses, float partialTick) {
            INSTANCE.poseStack = poses;
            INSTANCE.partialTick = partialTick;
            INSTANCE.resetCancellation();
            return INSTANCE;
        }
    }

    public static class Main extends WorldRenderEvent {
        private static final WorldRenderEvent.Main INSTANCE = new WorldRenderEvent.Main();

        public static WorldRenderEvent.Main create(PoseStack poses, float partialTick) {
            INSTANCE.poseStack = poses;
            INSTANCE.partialTick = partialTick;
            INSTANCE.resetCancellation();
            return INSTANCE;
        }
    }
}