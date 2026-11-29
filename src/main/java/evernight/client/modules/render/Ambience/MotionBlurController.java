package evernight.client.modules.render.Ambience;

import com.mojang.blaze3d.platform.Window;
import evernight.client.ClientAccess;
import evernight.client.ClientContext;
import evernight.client.managers.registry.ShaderRegistry;
import evernight.client.render.shader.IrisShaderBridge;
import evernight.client.render.shader.MotionBlurPipeline;
import evernight.client.render.shader.ShaderPass;
import evernight.client.render.util.RenderUtils;
import net.minecraft.client.Camera;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;

/**
 * Turns camera rotation into the UV blur vector rendered by {@link MotionBlurPipeline}.
 *
 * <p>The blur follows angular velocity instead of the raw per-frame delta, so the same turn looks the
 * same at 60 and at 240 FPS: every delta is rescaled to a fixed 60 FPS shutter before it becomes a
 * screen offset. The offset attacks instantly and decays through an exponential release, which keeps
 * fast flicks sharp without the on/off popping of a hard threshold. When the vector drops below one
 * pixel the pass is skipped completely, so standing still or moving without looking around costs
 * nothing.
 */
public final class MotionBlurController implements ClientAccess {
    private static final float REFERENCE_SHUTTER_SECONDS = 1.0F / 60.0F;
    private static final float FALLBACK_FRAME_SECONDS = 1.0F / 60.0F;
    private static final float MIN_FRAME_SECONDS = 1.0F / 240.0F;
    private static final float MAX_FRAME_SECONDS = 1.0F / 20.0F;
    /** Time constant of the fade-out that follows the camera after it stops turning. */
    private static final float RELEASE_SECONDS = 0.12F;
    /** Upper bound of the blur in screen fractions; guards against teleports and lag spikes. */
    private static final float MAX_SCREEN_FRACTION = 0.06F;
    private static final float MIN_RENDER_PIXELS = 1.0F;

    private MotionBlurPipeline pipeline;
    private boolean rotationInitialized;
    private float previousYaw;
    private float previousPitch;
    private float velocityX;
    private float velocityY;

    public void render(AmbienceModule module) {
        if (!module.motionBlurSetting.getValue()) {
            this.reset();
            return;
        }
        if (IrisShaderBridge.isShaderPackPresent() && !module.motionShadersSetting.getValue()) {
            this.reset();
            return;
        }
        MotionBlurPipeline resolvedPipeline = this.resolvePipeline();
        if (resolvedPipeline == null) {
            this.reset();
            return;
        }

        Camera camera = ClientAccess.evernightMinecraft.gameRenderer.getMainCamera();
        float yaw = camera.yRot();
        float pitch = camera.xRot();
        if (!this.rotationInitialized) {
            this.previousYaw = yaw;
            this.previousPitch = pitch;
            this.rotationInitialized = true;
            return;
        }
        float yawDelta = Mth.wrapDegrees(yaw - this.previousYaw);
        float pitchDelta = pitch - this.previousPitch;
        this.previousYaw = yaw;
        this.previousPitch = pitch;

        float frameSeconds = this.frameSeconds();
        float shutterScale = REFERENCE_SHUTTER_SECONDS / frameSeconds;
        Matrix4f projection = RenderUtils.WORLD_PROJECTION_MATRIX;
        float horizontalScale = usableScale(projection.m00());
        float verticalScale = usableScale(projection.m11());
        float targetX = yawDelta * Mth.DEG_TO_RAD * shutterScale * horizontalScale * 0.5F;
        float targetY = pitchDelta * Mth.DEG_TO_RAD * shutterScale * verticalScale * 0.5F;
        this.updateVelocity(targetX, targetY, frameSeconds);

        float strength = module.motionStrengthSetting.getValue() / 100.0F;
        float blurX = this.velocityX * strength;
        float blurY = this.velocityY * strength;
        Window window = ClientAccess.evernightMinecraft.getWindow();
        float pixelLength = Mth.sqrt(blurX * blurX * window.getWidth() * window.getWidth()
                + blurY * blurY * window.getHeight() * window.getHeight());
        if (pixelLength < MIN_RENDER_PIXELS) {
            return;
        }
        float maximumPixels = window.getHeight() * MAX_SCREEN_FRACTION;
        if (maximumPixels > 0.0F && pixelLength > maximumPixels) {
            float clampScale = maximumPixels / pixelLength;
            blurX *= clampScale;
            blurY *= clampScale;
        }
        int samples = module.motionQualitySetting.getValue().getSamples();
        resolvedPipeline.renderMotionBlur(blurX, blurY, samples);
    }

    /** Forgets the previous frame so toggling the effect cannot replay a stale rotation delta. */
    public void reset() {
        this.rotationInitialized = false;
        this.velocityX = 0.0F;
        this.velocityY = 0.0F;
    }

    private void updateVelocity(float targetX, float targetY, float frameSeconds) {
        float targetLengthSquared = targetX * targetX + targetY * targetY;
        float currentLengthSquared = this.velocityX * this.velocityX + this.velocityY * this.velocityY;
        if (targetLengthSquared >= currentLengthSquared) {
            this.velocityX = targetX;
            this.velocityY = targetY;
            return;
        }
        float release = 1.0F - (float) Math.exp(-frameSeconds / RELEASE_SECONDS);
        this.velocityX += (targetX - this.velocityX) * release;
        this.velocityY += (targetY - this.velocityY) * release;
    }

    private float frameSeconds() {
        if (ClientContext.frameTiming == null) {
            return FALLBACK_FRAME_SECONDS;
        }
        float seconds = ClientContext.frameTiming.getFrameFactor(1.0F);
        if (!(seconds > 0.0F)) {
            return FALLBACK_FRAME_SECONDS;
        }
        return Mth.clamp(seconds, MIN_FRAME_SECONDS, MAX_FRAME_SECONDS);
    }

    private static float usableScale(float scale) {
        if (!Float.isFinite(scale) || Math.abs(scale) < 1.0E-4F) {
            return 1.0F;
        }
        return scale;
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
