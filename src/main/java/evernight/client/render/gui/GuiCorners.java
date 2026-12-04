package evernight.client.render.gui;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import evernight.client.ClientAccess;
import evernight.client.modules.client.UI.UIModule;
import evernight.client.render.util.ClientRenderTypes;
import net.minecraft.resources.Identifier;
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
 * the plain {@link GuiDrawUtils} rectangle, gradient, texture and outline draw calls.
 *
 * <p>Every layer that paints the panel silhouette goes through this class, so the blur mask, the
 * Aero glass texture and the scroll fades follow the same rounded shape as the panel fills instead
 * of leaving square corners behind.
 */
public final class GuiCorners {
    /** Corner radius in GUI pixels for the ClickGUI panels. */
    private static final float RADIUS = 6.0F;
    private static final float EXPONENT = Superellipse.DEFAULT_EXPONENT;
    private static final float SLICE_HEIGHT = 0.5F;
    private static final float OUTLINE_THICKNESS = 1.0F;
    private static final float MIN_RADIUS = 0.01F;

    /**
     * One horizontal band of the silhouette. The top and bottom edges may differ in width, which is
     * how a corner band follows the superellipse while the straight middle stays a single quad.
     */
    @FunctionalInterface
    private interface Slice {
        void add(Matrix4f matrix, float leftTop, float topY, float rightTop,
                 float leftBottom, float bottomY, float rightBottom);
    }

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
        tessellate(poseStack.last().pose(), left, top, right, bottom, radius, roundTop, roundBottom,
                (matrix, leftTop, topY, rightTop, leftBottom, bottomY, rightBottom) -> {
                    GuiDrawUtils.quadBuffer.addVertex(matrix, leftBottom, bottomY, 0.0F).setColor(color);
                    GuiDrawUtils.quadBuffer.addVertex(matrix, rightBottom, bottomY, 0.0F).setColor(color);
                    GuiDrawUtils.quadBuffer.addVertex(matrix, rightTop, topY, 0.0F).setColor(color);
                    GuiDrawUtils.quadBuffer.addVertex(matrix, leftTop, topY, 0.0F).setColor(color);
                });
    }

    /**
     * Fills a vertically interpolated rectangle with the same corner profile as {@link #fill}.
     * Panels use this for the scroll fades so a fade that reaches the bottom edge is clipped by the
     * rounded silhouette instead of painting square corners over it.
     */
    public static void fillGradient(
            PoseStack poseStack, float left, float top, float right, float bottom, int topColor, int bottomColor,
            boolean roundTop, boolean roundBottom) {
        if (right - left <= MIN_RADIUS || bottom - top <= MIN_RADIUS) {
            return;
        }
        float radius = resolveRadius(left, top, right, bottom);
        if (radius <= MIN_RADIUS || (!roundTop && !roundBottom)) {
            GuiDrawUtils.fillVerticalGradient(poseStack, left, top, right - left, bottom - top, topColor,
                    bottomColor);
            return;
        }
        float height = bottom - top;
        tessellate(poseStack.last().pose(), left, top, right, bottom, radius, roundTop, roundBottom,
                (matrix, leftTop, topY, rightTop, leftBottom, bottomY, rightBottom) -> {
                    int topSliceColor = lerpColor(topColor, bottomColor, (topY - top) / height);
                    int bottomSliceColor = lerpColor(topColor, bottomColor, (bottomY - top) / height);
                    GuiDrawUtils.quadBuffer.addVertex(matrix, leftBottom, bottomY, 0.0F)
                            .setColor(bottomSliceColor);
                    GuiDrawUtils.quadBuffer.addVertex(matrix, rightBottom, bottomY, 0.0F)
                            .setColor(bottomSliceColor);
                    GuiDrawUtils.quadBuffer.addVertex(matrix, rightTop, topY, 0.0F).setColor(topSliceColor);
                    GuiDrawUtils.quadBuffer.addVertex(matrix, leftTop, topY, 0.0F).setColor(topSliceColor);
                });
    }

    /**
     * Draws a texture clipped to the panel squircle. The Aero layer uses this so the glass texture
     * behind a rounded panel has rounded corners as well.
     *
     * @param minU left texture coordinate at {@code left}, {@code maxU} right coordinate at {@code right}
     * @param minV top texture coordinate at {@code top}, {@code maxV} bottom coordinate at {@code bottom}
     */
    public static void fillTexture(
            PoseStack poseStack, Identifier texture, float left, float top, float right, float bottom, float minU,
            float minV, float maxU, float maxV, int color) {
        if (right - left <= MIN_RADIUS || bottom - top <= MIN_RADIUS) {
            return;
        }
        Matrix4f matrix = poseStack.last().pose();
        VertexConsumer vertices = ClientAccess.evernightMinecraft.renderBuffers().bufferSource()
                .getBuffer(ClientRenderTypes.image(texture, false));
        float radius = resolveRadius(left, top, right, bottom);
        if (radius <= MIN_RADIUS) {
            addTextureVertex(vertices, matrix, left, bottom, minU, maxV, color);
            addTextureVertex(vertices, matrix, right, bottom, maxU, maxV, color);
            addTextureVertex(vertices, matrix, right, top, maxU, minV, color);
            addTextureVertex(vertices, matrix, left, top, minU, minV, color);
            return;
        }
        float width = right - left;
        float height = bottom - top;
        float uPerPixel = (maxU - minU) / width;
        float vPerPixel = (maxV - minV) / height;
        tessellate(matrix, left, top, right, bottom, radius, true, true,
                (sliceMatrix, leftTop, topY, rightTop, leftBottom, bottomY, rightBottom) -> {
                    float topV = minV + (topY - top) * vPerPixel;
                    float bottomV = minV + (bottomY - top) * vPerPixel;
                    addTextureVertex(vertices, sliceMatrix, leftBottom, bottomY,
                            minU + (leftBottom - left) * uPerPixel, bottomV, color);
                    addTextureVertex(vertices, sliceMatrix, rightBottom, bottomY,
                            minU + (rightBottom - left) * uPerPixel, bottomV, color);
                    addTextureVertex(vertices, sliceMatrix, rightTop, topY,
                            minU + (rightTop - left) * uPerPixel, topV, color);
                    addTextureVertex(vertices, sliceMatrix, leftTop, topY,
                            minU + (leftTop - left) * uPerPixel, topV, color);
                });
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
            boolean roundBottom, Slice slice) {
        float topRadius = roundTop ? radius : 0.0F;
        float bottomRadius = roundBottom ? radius : 0.0F;
        float cursor = top;
        if (topRadius > MIN_RADIUS) {
            appendCornerBand(matrix, left, right, top, bottom, top + topRadius, topRadius, true, slice);
            cursor = top + topRadius;
        }
        float bottomBandStart = bottom - bottomRadius;
        if (bottomBandStart > cursor + MIN_RADIUS) {
            slice.add(matrix, left, cursor, right, left, bottomBandStart, right);
            cursor = bottomBandStart;
        }
        if (bottomRadius > MIN_RADIUS && cursor < bottom - MIN_RADIUS) {
            appendCornerBand(matrix, left, right, top, bottom, bottom, bottomRadius, false, slice);
        }
    }

    /**
     * Tessellates one corner band, from the tangent point towards the corner edge. Each slice
     * follows the superellipse offset at its top and bottom edge, so the straight middle can stay a
     * single quad.
     *
     * @param bandEnd y coordinate the band ends at: the tangent point for a top band, the rectangle
     *                bottom for a bottom band
     */
    private static void appendCornerBand(
            Matrix4f matrix, float left, float right, float top, float bottom, float bandEnd, float radius,
            boolean fromTop, Slice slice) {
        float y = fromTop ? top : bottom - radius;
        float step = Math.max(0.25F, Math.min(SLICE_HEIGHT, radius / 4.0F));
        while (y < bandEnd - MIN_RADIUS) {
            float next = Math.min(y + step, bandEnd);
            float currentOffset = cornerOffset(y, top, bottom, radius, fromTop);
            float nextOffset = cornerOffset(next, top, bottom, radius, fromTop);
            slice.add(matrix, left + currentOffset, y, right - currentOffset, left + nextOffset, next,
                    right - nextOffset);
            y = next;
        }
    }

    private static void addTextureVertex(
            VertexConsumer vertices, Matrix4f matrix, float x, float y, float u, float v, int color) {
        vertices.addVertex(matrix, x, y, 0.0F).setUv(u, v).setColor(color);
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

    private static float cornerOffset(float y, float top, float bottom, float radius, boolean fromTop) {
        float normalized = fromTop ? 1.0F - (y - top) / radius : (y - (bottom - radius)) / radius;
        normalized = Mth.clamp(normalized, 0.0F, 1.0F);
        return radius * (1.0F - Superellipse.cornerProfile(normalized, EXPONENT));
    }

    private static int lerpColor(int from, int to, float progress) {
        if (from == to || progress <= 0.0F) {
            return from;
        }
        if (progress >= 1.0F) {
            return to;
        }
        int alpha = lerpChannel(from >>> 24, to >>> 24, progress);
        int red = lerpChannel(from >>> 16, to >>> 16, progress);
        int green = lerpChannel(from >>> 8, to >>> 8, progress);
        int blue = lerpChannel(from, to, progress);
        return (alpha << 24) | (red << 16) | (green << 8) | blue;
    }

    private static int lerpChannel(int from, int to, float progress) {
        int fromChannel = from & 0xFF;
        int toChannel = to & 0xFF;
        return Math.round(fromChannel + (toChannel - fromChannel) * progress) & 0xFF;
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
