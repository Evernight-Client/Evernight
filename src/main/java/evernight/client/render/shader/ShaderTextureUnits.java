package evernight.client.render.shader;

/**
 * Texture units bound by the Evernight shader passes.
 *
 * <p>OpenGL only guarantees at least 16 per-stage texture units (units 0..15), and mobile
 * drivers such as the ones used by FCL expose exactly that minimum. Every binding has to stay
 * inside this range: unit 16 is out of bounds there, so the GUI blur sampled an undefined
 * texture instead of its mask.
 */
public final class ShaderTextureUnits {
    /** Full-screen pass input, bound by the shader render states. */
    public static final int INPUT = 15;
    /** Secondary target: blur mask, outline coverage/distance and depth of field. */
    public static final int AUXILIARY = 14;
    /** Previous frame of the motion blur pass, read by its frame-blend quality level. */
    public static final int HISTORY = 13;
    /** Overlay image sampled by the outline styles. */
    public static final int OVERLAY = 7;

    private ShaderTextureUnits() {
        throw new AssertionError();
    }
}
