package evernight.client.render.gui;

import com.mojang.blaze3d.vertex.PoseStack;
import evernight.client.modules.client.UI.UIModule;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;

import java.awt.*;

/**
 * Draws the ClickGUI panels with a continuous-curvature corner profile.
 *
 * <p>A plain border radius joins the corner arc and the straight edge with a curvature jump, which
 * is visible on flat panel surfaces. The corners here are quarter superellipses
 * ({@code |x|^n + |y|^n = 1}): for {@code n > 2} the curvature falls to zero at the tangent point,
 * so the corner flows into the straight edge without a seam. The shape is tessellated into the
 * shared GUI quad buffer, which keeps draw order identical to the plain rectangles it replaces.
 *
 * <p>The only switch is {@code UI > Elements > Rounded}: when it is off every call falls back to
 * plain {@link GuiDrawUtils#fillRect} / {@link GuiDrawUtils#drawRectOutline} right angles.
 */
public final class GuiCorners {
    /** Corner radius in GUI pixels; small enough to stay subtle on the default panel size. */
    private static final float RADIUS = 3.0F;
    private static final float EXPONENT = Superellipse.DEFAULT_EXPONENT;
    private static final float SLICE_HEIGHT = 0.5F;
    private static final float OUTLINE_THICKNESS = 1.0F;
    private static final float MIN_RADIUS = 0.01F;

    private GuiCorners() {
    }

    /**
     * Fills a rectangle whose four corners follow the panel squircle profile.
     */
    public static void fill(PoseStack poseStack, float left, float top, float right, float bottom, int color) {
        fill(poseStack, left, top, right, bottom, color, true, true);
    }

    /**
     * Fills a rectangle while rounding only the requested vertical edges. Panels use this so a
     * header and its body join without rounding the seam between them.
     */
    public static void fill(
            PoseStack poseStack, float left, float top, float right, float bottom, int color, boolean roundTop,
            boolean roundBottom) {
        if (right - left <= MIN_RADIUS || bottom - top <= MIN_RADIUS || (color >>> 24) == 0) {
            return;
        }
        float radius = resolveRadius(left, top, right, bottom);
        if (radius <= MIN_RADIUS || (!roundTop && !roundBottom)) {
            GuiDrawUtils.fillRect(poseStack, left, top, right, bottom, color);
            return;
        }
        tessellate(poseStack.last().pose(), left, top, right, bottom, radius, roundTop, roundBottom, color);
    }

    /**
     * Draws a one pixel squircle outline just outside the given fill rectangle, so the border never
     * paints over the panel again.
     */
    public static void outline(
            PoseStack poseStack, float left, float top, float right, float bottom, Color color) {
        if (color.getAlpha() == 0 || right - left <= MIN_RADIUS || bottom - top <= MIN_RADIUS) {
            return;
        }
        float radius = resolveRadius(left, top, right, bottom);
        if (radius <= MIN_RADIUS) {
            GuiDrawUtils.drawRectOutline(poseStack, left - OUTLINE_THICKNESS, top - OUTLINE_THICKNESS, right, bottom,
                    color);
            return;
        }
        int packedColor = color.hashCode();
        if (right - radius > left + radius + MIN_RADIUS) {
            GuiDrawUtils.fillRect(poseStack, left + radius, top - OUTLINE_THICKNESS, right - radius, top, packedColor);
            GuiDrawUtils.fillRect(poseStack, left + radius, bottom, right - radius, bottom + OUTLINE_THICKNESS,
                    packedColor);
        }
        if (bottom - radius > top + radius + MIN_RADIUS) {
            GuiDrawUtils.fillRect(poseStack, left - OUTLINE_THICKNESS, top + radius, left, bottom - radius, packedColor);
            GuiDrawUtils.fillRect(poseStack, right, top + radius, right + OUTLINE_THICKNESS, bottom - radius,
                    packedColor);
        }
        Matrix4f matrix = poseStack.last().pose();
        int segments = Mth.clamp((int) Math.ceil(radius * 1.5F), 4, 24);
        addCornerArc(matrix, left + radius, top + radius, -1.0F, -1.0F, radius, segments, packedColor);
        addCornerArc(matrix, right - radius, top + radius, 1.0F, -1.0F, radius, segments, packedColor);
        addCornerArc(matrix, left + radius, bottom - radius, -1.0F, 1.0F, radius, segments, packedColor);
        addCornerArc(matrix, right - radius, bottom - radius, 1.0F, 1.0F, radius, segments, packedColor);
    }

    private static void tessellate(
            Matrix4f matrix, float left, float top, float right, float bottom, float radius, boolean roundTop,
            boolean roundBottom, int color) {
        float topRadius = roundTop ? radius : 0.0F;
        float bottomRadius = roundBottom ? radius : 0.0F;
        float cursor = top;
        if (topRadius > MIN_RADIUS) {
            appendCornerBand(matrix, left, right, top, bottom, top + topRadius, topRadius, true, color);
            cursor = top + topRadius;
        }
        float bottomBandStart = bottom - bottomRadius;
        if (bottomBandStart > cursor + MIN_RADIUS) {
            addTrapezoid(matrix, left, right, cursor, left, right, bottomBandStart, color);
            cursor = bottomBandStart;
        }
        if (bottomRadius > MIN_RADIUS && cursor < bottom - MIN_RADIUS) {
            appendCornerBand(matrix, left, right, top, bottom, bottomBandStart, bottomRadius, false, color);
        }
    }

    /**
     * Tessellates one corner band. Each slice follows the superellipse offset at its top and bottom
     * edge, so the straight middle can stay a single quad.
     */
    private static void appendCornerBand(
            Matrix4f matrix, float left, float right, float top, float bottom, float bandEnd, float radius,
            boolean fromTop, int color) {
        float y = fromTop ? top : bottom - radius;
        float step = Math.max(0.25F, Math.min(SLICE_HEIGHT, radius / 4.0F));
        while (y < bandEnd - MIN_RADIUS) {
            float next = Math.min(y + step, bandEnd);
            float currentOffset = cornerOffset(y, top, bottom, radius, fromTop);
            float nextOffset = cornerOffset(next, top, bottom, radius, fromTop);
            addTrapezoid(matrix, left + currentOffset, right - currentOffset, y, left + nextOffset,
                    right - nextOffset, next, color);
            y = next;
        }
    }

    private static void addCornerArc(
            Matrix4f matrix, float centerX, float centerY, float directionX, float directionY, float radius,
            int segments, int color) {
        float[] previous = cornerArcPoint(centerX, centerY, directionX, directionY, radius, 0.0F);
        for (int index = 1; index <= segments; index++) {
            float[] current = cornerArcPoint(centerX, centerY, directionX, directionY, radius,
                    (float) index / segments);
            GuiDrawUtils.quadBuffer.addVertex(matrix, previous[0], previous[1], 0.0F).setColor(color);
            GuiDrawUtils.quadBuffer.addVertex(matrix, current[0], current[1], 0.0F).setColor(color);
            GuiDrawUtils.quadBuffer.addVertex(matrix, current[2], current[3], 0.0F).setColor(color);
            GuiDrawUtils.quadBuffer.addVertex(matrix, previous[2], previous[3], 0.0F).setColor(color);
            previous = current;
        }
    }

    /**
     * @return the inner (fill silhouette) and outer (one pixel further out) point of one
     *         superellipse corner sample, as {@code [innerX, innerY, outerX, outerY]}
     */
    private static float[] cornerArcPoint(
            float centerX, float centerY, float directionX, float directionY, float radius, float progress) {
        float angle = (float) (Math.PI * 0.5D * progress);
        float cosine = Mth.clamp((float) Math.cos(angle), 0.0F, 1.0F);
        float sine = Mth.clamp((float) Math.sin(angle), 0.0F, 1.0F);
        float normalizedX = (float) Math.pow(cosine, 2.0D / EXPONENT);
        float normalizedY = (float) Math.pow(sine, 2.0D / EXPONENT);
        float innerX = centerX + directionX * radius * normalizedX;
        float innerY = centerY + directionY * radius * normalizedY;
        float outwardX = innerX - centerX;
        float outwardY = innerY - centerY;
        float distance = (float) Math.sqrt(outwardX * outwardX + outwardY * outwardY);
        float outerX = innerX;
        float outerY = innerY;
        if (distance > MIN_RADIUS) {
            outerX += outwardX / distance * OUTLINE_THICKNESS;
            outerY += outwardY / distance * OUTLINE_THICKNESS;
        }
        return new float[]{innerX, innerY, outerX, outerY};
    }

    private static void addTrapezoid(
            Matrix4f matrix, float leftTop, float rightTop, float top, float leftBottom, float rightBottom,
            float bottom, int color) {
        GuiDrawUtils.quadBuffer.addVertex(matrix, leftBottom, bottom, 0.0F).setColor(color);
        GuiDrawUtils.quadBuffer.addVertex(matrix, rightBottom, bottom, 0.0F).setColor(color);
        GuiDrawUtils.quadBuffer.addVertex(matrix, rightTop, top, 0.0F).setColor(color);
        GuiDrawUtils.quadBuffer.addVertex(matrix, leftTop, top, 0.0F).setColor(color);
    }

    private static float cornerOffset(float y, float top, float bottom, float radius, boolean fromTop) {
        float normalized = fromTop ? 1.0F - (y - top) / radius : (y - (bottom - radius)) / radius;
        normalized = Mth.clamp(normalized, 0.0F, 1.0F);
        return radius * (1.0F - Superellipse.cornerProfile(normalized, EXPONENT));
    }

    private static float resolveRadius(float left, float top, float right, float bottom) {
        UIModule ui = UIModule.INSTANCE;
        if (ui == null || ui.panelRoundedSetting == null || !ui.panelRoundedSetting.getValue()) {
            return 0.0F;
        }
        float maximum = Math.min(right - left, bottom - top) * 0.5F;
        return Math.max(0.0F, Math.min(RADIUS, maximum));
    }
}
