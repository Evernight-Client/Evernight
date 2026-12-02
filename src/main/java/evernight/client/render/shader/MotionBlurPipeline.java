package evernight.client.render.shader;

import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.pipeline.RenderTarget;
import evernight.client.ClientAccess;
import evernight.client.managers.registry.RenderTargetRegistry;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

/**
 * Single-pass, depth-reprojected screen-space motion blur used by the Ambience module.
 *
 * <p>The fragment shader reconstructs each pixel's camera-relative position from the depth buffer,
 * transforms it with the previous frame's view-projection and blurs along the resulting screen
 * space vector supplied by {@link evernight.client.modules.render.Ambience.MotionBlurController}.
 * That captures translation as well as rotation, so fast movement blurs even with a still camera.
 *
 * <p>It renders at half resolution: the tap count is the main cost of a blur, and the linear
 * upscale hides the downsampling while saving three quarters of the fill work. No history color
 * buffer is involved, so the pass cannot accumulate ghosting and stays compatible with Sodium and
 * Iris; it runs whenever the module and its motion blur toggle are on, whatever shader pack is
 * loaded. A driver that cannot compile the shader only loses the effect, never the client.
 */
public final class MotionBlurPipeline extends ShaderPipeline {
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    private static final int RESOLUTION_SCALE = 2;
    /** Longest streak as a fraction of the output height; stops teleports from smearing the screen. */
    private static final float MAX_BLUR_FRACTION = 0.06F;

    private final MotionBlurStage stage;
    private final Matrix4f currentClipInverse = new Matrix4f();
    private final Matrix4f previousProjectionView = new Matrix4f();
    private final Vector3f cameraDelta = new Vector3f();
    private float strength;
    private int samples;

    public MotionBlurPipeline() {
        super(ClientAccess.evernightMinecraft.getMainRenderTarget());
        RenderTarget outputTarget = RenderTargetRegistry.createRenderTarget("evernight_motion_blur", RESOLUTION_SCALE);
        MotionBlurStage compiledStage = null;
        try {
            CompiledShaderProgram program = CompiledShaderProgram.fromResources("base.vert", "multi/motion_blur.frag");
            compiledStage = new MotionBlurStage(program, outputTarget, this);
        } catch (ShaderCompilationException failure) {
            LOGGER.warn("Motion blur shader unavailable; the effect stays disabled", failure);
        }
        this.stage = compiledStage;
        if (this.stage != null) {
            this.addStage(this.stage);
            this.enableLinearOutputFiltering();
        }
    }

    public boolean isAvailable() {
        return this.stage != null;
    }

    /**
     * @param currentClipInverse      inverse of this frame's view-projection, so clip space can be
     *                                turned back into camera-relative world positions
     * @param previousProjectionView  view-projection of the previous frame, covering rotation,
     *                                zoom and FOV changes
     * @param cameraDelta             camera movement between both frames, in world units
     * @param strength                scale applied to the blur vector, 1 is the full streak
     * @param samples                 taps per pixel, values below two fall back to a plain copy
     */
    public void renderMotionBlur(Matrix4f currentClipInverse, Matrix4f previousProjectionView,
                                 Vector3f cameraDelta, float strength, int samples) {
        if (this.stage == null) {
            return;
        }
        this.currentClipInverse.set(currentClipInverse);
        this.previousProjectionView.set(previousProjectionView);
        this.cameraDelta.set(cameraDelta);
        this.strength = strength;
        this.samples = Math.max(2, samples);
        this.render(() -> {
        });
    }

    private static final class MotionBlurStage extends RenderTargetShaderStage {
        private final MotionBlurPipeline pipeline;

        private MotionBlurStage(CompiledShaderProgram program, RenderTarget outputTarget, MotionBlurPipeline pipeline) {
            super(program, outputTarget);
            this.pipeline = pipeline;
        }

        @Override
        public void updateUniforms() {
            super.updateUniforms();
            MotionBlurPipeline owner = this.pipeline;
            this.uniforms.set("u_CurrentClipInverse", owner.currentClipInverse);
            this.uniforms.set("u_PreviousProjectionView", owner.previousProjectionView);
            Vector3f delta = owner.cameraDelta;
            this.uniforms.set("u_CameraDelta", delta.x, delta.y, delta.z);
            this.uniforms.set("u_Strength", owner.strength);
            this.uniforms.set("u_Samples", owner.samples);
            this.uniforms.set("u_MaxPixels", Math.max(1.0F, this.outputTarget.height * MAX_BLUR_FRACTION));
            this.bindDepthTexture();
        }

        /** The motion vectors are rebuilt from the depth buffer the camera pass wrote this frame. */
        private void bindDepthTexture() {
            RenderTarget mainTarget = ClientAccess.evernightMinecraft.getMainRenderTarget();
            GlTexture depthTexture = (GlTexture) mainTarget.getDepthTexture();
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + ShaderTextureUnits.AUXILIARY);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, depthTexture.glId());
            this.uniforms.set("u_Depth", ShaderTextureUnits.AUXILIARY);
        }
    }
}
