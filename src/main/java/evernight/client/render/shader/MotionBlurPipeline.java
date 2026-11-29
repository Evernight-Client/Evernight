package evernight.client.render.shader;

import com.mojang.blaze3d.pipeline.RenderTarget;
import evernight.client.ClientAccess;
import evernight.client.managers.registry.RenderTargetRegistry;

/**
 * Single-pass screen-space motion blur used by the Ambience module.
 *
 * <p>The pass reads the main target, samples it along the UV vector supplied by
 * {@link evernight.client.modules.render.Ambience.MotionBlurController} and blends the result back
 * through a linear-filtered blit. It renders at half resolution: the tap count is the main cost of a
 * blur, and the linear upscale hides the downsampling while saving three quarters of the fill work.
 *
 * <p>No motion-vector buffer, history texture or depth reprojection is involved, so the pass cannot
 * accumulate ghosting and stays compatible with Sodium and Iris; it runs whenever the module and its
 * motion blur toggle are on, whatever shader pack is loaded. A driver that cannot compile the shader
 * only loses the effect, never the client.
 */
public final class MotionBlurPipeline extends ShaderPipeline {
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    private static final int RESOLUTION_SCALE = 2;

    private final MotionBlurStage stage;
    private float velocityX;
    private float velocityY;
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
     * @param velocityX horizontal blur extent in UV space
     * @param velocityY vertical blur extent in UV space
     * @param samples   taps per pixel, values below two fall back to a plain copy
     */
    public void renderMotionBlur(float velocityX, float velocityY, int samples) {
        if (this.stage == null) {
            return;
        }
        this.velocityX = velocityX;
        this.velocityY = velocityY;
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
            this.uniforms.set("u_Velocity", this.pipeline.velocityX, this.pipeline.velocityY);
            this.uniforms.set("u_Samples", this.pipeline.samples);
        }
    }
}
