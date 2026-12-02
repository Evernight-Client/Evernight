package evernight.client.render.shader;

import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.textures.FilterMode;
import evernight.client.ClientAccess;
import evernight.client.managers.registry.RenderTargetRegistry;
import evernight.client.render.util.RenderUtils;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

/**
 * Depth-reprojected screen-space motion blur used by the Ambience module.
 *
 * <p>The fragment shader reconstructs each pixel's camera-relative position from the depth buffer,
 * transforms it with the previous frame's view-projection and blurs along the resulting screen
 * space vector supplied by {@link evernight.client.modules.render.Ambience.MotionBlurController}.
 * That captures translation as well as rotation, so fast movement blurs even with a still camera.
 *
 * <p>Three {@link Mode}s share the pass: a fixed high tap count for quality, an adaptive one that
 * only spends the taps a streak actually needs, and a frame blend that reuses the previous output
 * and needs no reprojection at all. The blend mode keeps that output in a half-resolution target
 * and clears it whenever the mode changes, so no mode ever starts from a foreign image.
 *
 * <p>It renders at half resolution: the tap count is the main cost of a blur, and the linear
 * upscale hides the downsampling while saving three quarters of the fill work. The reprojection
 * modes read the current frame only and cannot ghost, while the blend mode keeps one previous
 * output whose weight fades it out. A driver that cannot compile the shader only loses the effect,
 * never the client.
 */
public final class MotionBlurPipeline extends ShaderPipeline {
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    private static final int RESOLUTION_SCALE = 2;
    /** Streak ceiling as a fraction of the output height; stops teleports from smearing the screen. */
    private static final float MAX_BLUR_FRACTION = 0.06F;
    /** Highest ceiling the strength setting may raise the streak limit to. */
    private static final float MAX_BLUR_FRACTION_LIMIT = 0.25F;
    /** Mirrors {@code MAX_TAPS} in motion_blur.frag; larger tap counts are silently clamped. */
    private static final int MAX_TAP_LIMIT = 32;
    /** Share of the previous frame the blend mode keeps per unit of strength. */
    private static final float FRAME_BLEND_WEIGHT = 0.2F;
    /** Upper bound of that share so the blend cannot lock the image in place. */
    private static final float FRAME_BLEND_WEIGHT_LIMIT = 0.75F;

    /**
     * How the pass turns one frame into a blurred frame.
     */
    public enum Mode {
        /** Blends the current frame with the previous output; cheapest, no reprojection. */
        FRAME_BLEND,
        /** Reprojects, but only spends the taps the streak length actually needs. */
        ADAPTIVE_REPROJECTION,
        /** Reprojects with a fixed high tap count for the smoothest streaks. */
        REPROJECTION
    }

    /**
     * Sampling knobs of one quality level.
     *
     * @param mode       blur path executed by the shader
     * @param minTaps    fewest taps the adaptive mode may use
     * @param maxTaps    tap cap, and the fixed tap count when {@code minTaps} equals it
     * @param tapSpacing pixel distance between taps the adaptive mode aims for
     */
    public record Tuning(Mode mode, int minTaps, int maxTaps, float tapSpacing) {
    }

    private final MotionBlurStage stage;
    private final RenderTarget historyTarget;
    private final Matrix4f currentClipInverse = new Matrix4f();
    private final Matrix4f previousProjectionView = new Matrix4f();
    private final Vector3f cameraDelta = new Vector3f();
    private Tuning tuning = new Tuning(Mode.REPROJECTION, 16, 16, 1.0F);
    private Mode historyMode;
    private int historyWidth = -1;
    private int historyHeight = -1;
    private float strength = 1.0F;
    private boolean historyValid;

    public MotionBlurPipeline() {
        super(ClientAccess.evernightMinecraft.getMainRenderTarget());
        RenderTarget outputTarget = RenderTargetRegistry.createRenderTarget("evernight_motion_blur", RESOLUTION_SCALE);
        MotionBlurStage compiledStage = null;
        RenderTarget compiledHistory = null;
        try {
            CompiledShaderProgram program = CompiledShaderProgram.fromResources("base.vert", "multi/motion_blur.frag");
            compiledHistory = RenderTargetRegistry.createRenderTarget("evernight_motion_blur_history", RESOLUTION_SCALE);
            compiledStage = new MotionBlurStage(program, outputTarget, compiledHistory, this);
        } catch (ShaderCompilationException failure) {
            LOGGER.warn("Motion blur shader unavailable; the effect stays disabled", failure);
        }
        this.stage = compiledStage;
        this.historyTarget = compiledHistory;
        if (this.stage != null) {
            this.addStage(this.stage);
            this.enableLinearOutputFiltering();
        }
    }

    public boolean isAvailable() {
        return this.stage != null;
    }

    /**
     * @param currentClipInverse     inverse of this frame's view-projection, so clip space can be
     *                               turned back into camera-relative world positions
     * @param previousProjectionView view-projection of the previous frame, covering rotation,
     *                               zoom and FOV changes
     * @param cameraDelta            camera movement between both frames, in world units
     * @param strength               blur scale, 1 is one frame of real shutter time
     * @param tuning                 quality level deciding the blur path and its tap budget
     */
    public void renderMotionBlur(Matrix4f currentClipInverse, Matrix4f previousProjectionView,
                                 Vector3f cameraDelta, float strength, Tuning tuning) {
        if (this.stage == null) {
            return;
        }
        this.currentClipInverse.set(currentClipInverse);
        this.previousProjectionView.set(previousProjectionView);
        this.cameraDelta.set(cameraDelta);
        this.strength = strength;
        this.tuning = tuning;
        // History is only meaningful inside one mode; leaving it stale would smear the old look
        // into the new one for a frame. A resize rebuilds the textures, so the old content is gone.
        if (tuning.mode() != this.historyMode) {
            this.historyMode = tuning.mode();
            this.historyValid = false;
        }
        if (this.historyTarget.width != this.historyWidth || this.historyTarget.height != this.historyHeight) {
            this.historyWidth = this.historyTarget.width;
            this.historyHeight = this.historyTarget.height;
            this.historyValid = false;
        }
        this.render(() -> {
        });
        if (tuning.mode() == Mode.FRAME_BLEND) {
            this.copyOutputToHistory();
        }
    }

    /** Drops the accumulated frame so the next blend starts from a clean image. */
    public void invalidateHistory() {
        this.historyValid = false;
    }

    private void copyOutputToHistory() {
        RenderUtils.blitTo(this.stage.getOutputTarget(), this.historyTarget,
                ClientRenderPipelines.BLIT_NO_BLEND, FilterMode.NEAREST);
        this.historyValid = true;
    }

    private static final class MotionBlurStage extends RenderTargetShaderStage {
        private final MotionBlurPipeline pipeline;
        private final RenderTarget history;

        private MotionBlurStage(CompiledShaderProgram program, RenderTarget outputTarget, RenderTarget history,
                                MotionBlurPipeline pipeline) {
            super(program, outputTarget);
            this.history = history;
            this.pipeline = pipeline;
        }

        @Override
        public void updateUniforms() {
            super.updateUniforms();
            MotionBlurPipeline owner = this.pipeline;
            Tuning tuning = owner.tuning;
            int maxTaps = Math.min(MAX_TAP_LIMIT, Math.max(1, tuning.maxTaps()));
            int minTaps = Math.min(maxTaps, Math.max(1, tuning.minTaps()));
            this.uniforms.set("u_Mode", tuning.mode().ordinal());
            this.uniforms.set("u_MinTaps", minTaps);
            this.uniforms.set("u_MaxTaps", maxTaps);
            this.uniforms.set("u_TapSpacing", Math.max(0.5F, tuning.tapSpacing()));
            this.uniforms.set("u_Strength", owner.strength);
            this.uniforms.set("u_MaxPixels", this.maxPixels(owner.strength));
            this.uniforms.set("u_HistoryWeight", this.historyWeight(tuning.mode(), owner.strength));
            this.uniforms.set("u_CurrentClipInverse", owner.currentClipInverse);
            this.uniforms.set("u_PreviousProjectionView", owner.previousProjectionView);
            Vector3f delta = owner.cameraDelta;
            this.uniforms.set("u_CameraDelta", delta.x, delta.y, delta.z);
            this.bindHistoryTexture();
            this.bindDepthTexture();
        }

        /** One frame of real shutter is 6% of the height; stronger settings raise the safety cap. */
        private float maxPixels(float strength) {
            float scale = Math.max(1.0F, strength);
            float fraction = Math.min(MAX_BLUR_FRACTION * scale, MAX_BLUR_FRACTION_LIMIT);
            return Math.max(1.0F, this.outputTarget.height * fraction);
        }

        private float historyWeight(Mode mode, float strength) {
            if (mode != Mode.FRAME_BLEND || !this.pipeline.historyValid) {
                return 0.0F;
            }
            return Math.min(FRAME_BLEND_WEIGHT_LIMIT, strength * FRAME_BLEND_WEIGHT);
        }

        /** The motion vectors are rebuilt from the depth buffer the camera pass wrote this frame. */
        private void bindDepthTexture() {
            RenderTarget mainTarget = ClientAccess.evernightMinecraft.getMainRenderTarget();
            GlTexture depthTexture = (GlTexture) mainTarget.getDepthTexture();
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + ShaderTextureUnits.AUXILIARY);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, depthTexture.glId());
            this.uniforms.set("u_Depth", ShaderTextureUnits.AUXILIARY);
        }

        /** Previous output of this pass, only read by the frame-blend mode. */
        private void bindHistoryTexture() {
            GlTexture historyTexture = (GlTexture) this.history.getColorTexture();
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + ShaderTextureUnits.HISTORY);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, historyTexture.glId());
            this.uniforms.set("u_History", ShaderTextureUnits.HISTORY);
        }
    }
}
