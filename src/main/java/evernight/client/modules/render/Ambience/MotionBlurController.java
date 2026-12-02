package evernight.client.modules.render.Ambience;

import evernight.client.ClientAccess;
import evernight.client.ClientContext;
import evernight.client.managers.registry.ShaderRegistry;
import evernight.client.render.shader.MotionBlurPipeline;
import evernight.client.render.shader.ShaderPass;
import evernight.client.render.util.RenderUtils;
import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * Builds the per-pixel screen-space velocity consumed by {@link MotionBlurPipeline}.
 *
 * <p>Every pixel recovers its camera-relative position from the depth buffer, is re-projected with
 * the previous frame's view-projection, and the difference between both clip positions becomes the
 * blur vector. Rotation, translation, zoom and FOV changes therefore all blur: flying forwards
 * smears the image radially, which a rotation-only offset can never show. Because the vector comes
 * from the depth buffer it is inherently per-pixel, so a nearby wall streaks while the sky behind
 * it barely moves.
 *
 * <p>No history color buffer is kept: the pass reads the current frame only, so it cannot
 * accumulate ghosting and its cost stays at a single post-process pass. Reprojection is one exact
 * frame interval, which makes the result frame-rate independent for free.
 */
public final class MotionBlurController implements ClientAccess {
    /** Current clip space to camera-relative world space; rebuilt from this frame's matrices. */
    private final Matrix4f currentClipInverse = new Matrix4f();
    /** View-projection of the previous rendered frame, kept verbatim between calls. */
    private final Matrix4f previousProjectionView = new Matrix4f();
    /** Camera movement between both frames, in world units. */
    private final Vector3f cameraDelta = new Vector3f();
    private final Vector3d previousCameraPosition = new Vector3d();
    private boolean historyValid;
    private MotionBlurPipeline pipeline;

    public void render(AmbienceModule module) {
        if (!module.motionBlurSetting.getValue()) {
            this.reset();
            return;
        }
        MotionBlurPipeline resolvedPipeline = this.resolvePipeline();
        if (resolvedPipeline == null) {
            this.reset();
            return;
        }

        Matrix4f currentProjectionView = new Matrix4f(RenderUtils.WORLD_RENDER_PROJECTION_MATRIX)
                .mul(RenderUtils.WORLD_VIEW_MATRIX);
        Camera camera = ClientAccess.evernightMinecraft.gameRenderer.getMainCamera();
        Vec3 cameraPosition = camera.position();
        if (!this.historyValid) {
            this.rememberFrame(currentProjectionView, cameraPosition);
            return;
        }

        float strength = module.motionStrengthSetting.getValue() / 100.0F;
        if (strength > 0.0F) {
            this.currentClipInverse.set(currentProjectionView).invert();
            this.cameraDelta.set(
                    (float) (cameraPosition.x - this.previousCameraPosition.x),
                    (float) (cameraPosition.y - this.previousCameraPosition.y),
                    (float) (cameraPosition.z - this.previousCameraPosition.z));
            int samples = module.motionQualitySetting.getValue().getSamples();
            resolvedPipeline.renderMotionBlur(this.currentClipInverse, this.previousProjectionView,
                    this.cameraDelta, strength, samples);
        }
        this.rememberFrame(currentProjectionView, cameraPosition);
    }

    /**
     * Forgets the previous frame so toggling the effect cannot replay a stale camera delta.
     *
     * <p>The history is rebuilt on the next frame without rendering, so enabling the module never
     * flashes a streak computed from a camera position that is no longer relevant.
     */
    public void reset() {
        this.historyValid = false;
    }

    private void rememberFrame(Matrix4f projectionView, Vec3 cameraPosition) {
        this.previousProjectionView.set(projectionView);
        this.previousCameraPosition.set(cameraPosition.x, cameraPosition.y, cameraPosition.z);
        this.historyValid = true;
    }

    private MotionBlurPipeline resolvePipeline() {
        if (this.pipeline != null) {
            return this.pipeline;
        }
        ShaderRegistry registry = ClientContext.shaderRegistry;
        if (registry == null) {
            return null;
        }
        ShaderPass pass = registry.getPass("motion_blur");
        if (pass instanceof MotionBlurPipeline motionBlurPipeline && motionBlurPipeline.isAvailable()) {
            this.pipeline = motionBlurPipeline;
            return motionBlurPipeline;
        }
        return null;
    }
}
