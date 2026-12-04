package evernight.client.render.gui;

/**
 * Pure superellipse corner math used by {@link GuiCorners}.
 *
 * <p>A squircle corner of radius {@code r} obeys {@code |x|^n + |y|^n = 1} in normalized corner
 * coordinates. The profile below is the resulting extent along one axis for a normalized distance
 * from the tangent point: it equals {@code 1} at the tangent point and {@code 0} at the edge.
 * For {@code n = 2} it is an ordinary circular arc; for {@code n > 2} it hugs the corner and its
 * slope reaches zero at the tangent point, so the curvature joins the straight edge continuously.
 */
public final class Superellipse {
    public static final float MIN_EXPONENT = 2.0F;
    public static final float DEFAULT_EXPONENT = 4.0F;

    private Superellipse() {
    }

    /**
     * @param normalizedDistance distance from the tangent point in {@code [0, 1]}, where 0 is the
     *                           tangent point and 1 is the corner edge
     * @param exponent           superellipse exponent, clamped to {@link #MIN_EXPONENT}
     * @return the corner extent in {@code [0, 1]}
     */
    public static float cornerProfile(float normalizedDistance, float exponent) {
        float clampedExponent = Math.max(MIN_EXPONENT, exponent);
        if (normalizedDistance <= 0.0F) {
            return 1.0F;
        }
        if (normalizedDistance >= 1.0F) {
            return 0.0F;
        }
        return (float) Math.pow(1.0D - Math.pow(normalizedDistance, clampedExponent),
                1.0D / clampedExponent);
    }
}
