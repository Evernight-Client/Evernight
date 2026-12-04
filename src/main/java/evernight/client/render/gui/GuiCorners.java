package evernight.client.render.gui;

import com.mojang.blaze3d.vertex.PoseStack;
import evernight.client.ClientContext;
import evernight.client.modules.client.HUD.HUDModule;
import evernight.client.modules.client.UI.UIModule;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;

import java.awt.*;

/**
 * Draws rounded rectangles with a continuous-curvature corner profile.
 *
 * <p>A plain border radius joins the corner arc and the straight edge with a curvature jump, which
 * is visible on flat GUI surfaces. The corners here are quarter superellipses
 * ({@code |x|^n + |y|^n = 1}): for {@code n > 2} the curvature falls to zero at the tangent point,
 * so the corner flows into the straight edge without a seam. The exponent is exposed as the
 * corner smoothing setting. Every shape is tessellated into the shared GUI quad buffer, so draw
 * order stays identical to the plain rectangles it replaces.
 *
 * <p>The {@link Target} argument selects the scope that owns the shape: HUD surfaces read the
 * radius, smoothing and switch from the HUD module, while ClickGUI panels, buttons and inputs read
 * them from the UI module (which also has per-element toggles).
 */
public final class GuiCorners {
    private static final float SLICE_HEIGHT = 0.5F;
    private static final float OUTLINE_THICKNESS = 1.0F;
    private static final float MIN_RADIUS = 0.01F;

    public enum Target {
        HUD,
        PANEL,
        BUTTON,
        INPUT
    }

    private GuiCorners() {
    }

    /**
     * Fills a rectangle whose four corners follow the configured squircle profile.
     */
    public static void fill(
            PoseStack poseStack, float left, float top, float right, float bottom, int color, Target target) {
        fill(poseStack, left, top, right, bottom, color, target, true, true);
    }

    /**
     * Fills a rectangle while rounding only the requested vertical edges. Panels use this so a
     * header and its body join without rounding the seam between them.
     */
    public static void fill(
            PoseStack poseStack, float left, float top, float right, float bottom, int color, Target target,
            boolean roundTop, boolean roundBottom) {
        if (right - left <= MIN_RADIUS || bottom - top <= MIN_RADIUS || (color >>> 24) == 0) {
            return;
        }
        float radius = resolveRadius(left, top, right, bottom, target);
        if (radius <= MIN_RADIUS || (!roundTop && !roundBottom)) {
            GuiDrawUtils.fillRect(poseStack, left, top, right, bottom, color);
            return;
        }
        tessellate(poseStack.last().pose(), left, top, right, bottom, radius, roundTop, roundBottom,
                smoothingExponent(target), color, color);
    }

    /**
     * Fills a vertically interpolated rectangle with the same corner profile as {@link #fill}.
     */
    public static void fillGradient(
            PoseStack poseStack, float left, float top, float right, float bottom, int topColor, int bottomColor,
            Target target) {
        if (right - left <= MIN_RADIUS || bottom - top <= MIN_RADIUS) {
            return;
        }
        float radius = resolveRadius(left, top, right, bottom, target);
        if (radius <= MIN_RADIUS) {
            GuiDrawUtils.fillGradientRect(poseStack.last().pose(), left, top, right - left, bottom - top,
                    topColor, topColor, bottomColor, bottomColor);
            return;
        }
        tessellate(poseStack.last().pose(), left, top, right, bottom, radius, true, true,
                smoothingExponent(target), topColor, bottomColor);
    }

    /**
     * Draws a one pixel squircle outline following the configured corner profile.
     */
    public static void outline(
            PoseStack poseStack, float left, float top, float right, float bottom, Color color, Target target) {
        if (color.getAlpha() == 0 || right - left <= MIN_RADIUS || bottom - top <= MIN_RADIUS) {
            return;
        }
        float radius = resolveRadius(left, top, right, bottom, target);
        if (radius <= MIN_RADIUS) {
            GuiDrawUtils.drawRectOutline(poseStack, left, top, right, bottom, color);
            return;
        }
        int packedColor = color.hashCode();
        if (right - radius > left + radius + MIN_RADIUS) {
            GuiDrawUtils.fillRect(poseStack, left + radius, top, right - radius, top + OUTLINE_THICKNESS, packedColor);
            GuiDrawUtils.fillRect(poseStack, left + radius, bottom - OUTLINE_THICKNESS, right - radius, bottom,
                    packedColor);
        }
        if (bottom - radius > top + radius + MIN_RADIUS) {
            GuiDrawUtils.fillRect(poseStack, left, top + radius, left + OUTLINE_THICKNESS, bottom - radius, packedColor);
            GuiDrawUtils.fillRect(poseStack, right - OUTLINE_THICKNESS, top + radius, right, bottom - radius,
                    packedColor);
        }
        Matrix4f matrix = poseStack.last().pose();
        float exponent = smoothingExponent(target);
        int segments = Mth.clamp((int) Math.ceil(radius * 1.5F), 4, 24);
        addCornerArc(matrix, left + radius, top + radius, -1.0F, -1.0F, radius, exponent, segments, packedColor);
        addCornerArc(matrix, right - radius, top + radius, 1.0F, -1.0F, radius, exponent, segments, packedColor);
        addCornerArc(matrix, left + radius, bottom - radius, -1.0F, 1.0F, radius, exponent, segments, packedColor);
        addCornerArc(matrix, right - radius, bottom - radius, 1.0F, 1.0F, radius, exponent, segments, packedColor);
    }

    private static void tessellate(
            Matrix4f matrix, float left, float top, float right, float bottom, float radius, boolean roundTop,
            boolean roundBottom, float exponent, int topColor, int bottomColor) {
        float height = Math.max(bottom - top, MIN_RADIUS);
        float topRadius = roundTop ? radius : 0.0F;
        float bottomRadius = roundBottom ? radius : 0.0F;
        float cursor = top;
        if (topRadius > MIN_RADIUS) {
            appendCornerBand(matrix, left, right, top, bottom, height, top + topRadius, topRadius, true,
                    exponent, topColor, bottomColor);
            cursor = top + topRadius;
        }
        float bottomBandStart = bottom - bottomRadius;
        if (bottomBandStart > cursor + MIN_RADIUS) {
            addTrapezoid(matrix, left, right, cursor, left, right, bottomBandStart,
                    colorAt(cursor, top, height, topColor, bottomColor),
                    colorAt(bottomBandStart, top, height, topColor, bottomColor));
            cursor = bottomBandStart;
        }
        if (bottomRadius > MIN_RADIUS && cursor < bottom - MIN_RADIUS) {
            appendCornerBand(matrix, left, right, top, bottom, height, bottomBandStart, bottomRadius, false,
                    exponent, topColor, bottomColor);
        }
    }

    /**
     * Tessellates one corner band. Each slice follows the superellipse offset at its top and bottom
     * edge, so the straight middle can stay a single quad.
     */
    private static void appendCornerBand(
            Matrix4f matrix, float left, float right, float top, float bottom, float height, float bandEnd,
            float radius, boolean fromTop, float exponent, int topColor, int bottomColor) {
        float y = fromTop ? top : bottom - radius;
        float step = Math.max(0.25F, Math.min(SLICE_HEIGHT, radius / 4.0F));
        while (y < bandEnd - MIN_RADIUS) {
            float next = Math.min(y + step, bandEnd);
            float currentOffset = cornerOffset(y, top, bottom, radius, fromTop, exponent);
            float nextOffset = cornerOffset(next, top, bottom, radius, fromTop, exponent);
            addTrapezoid(matrix, left + currentOffset, right - currentOffset, y, left + nextOffset,
                    right - nextOffset, next, colorAt(y, top, height, topColor, bottomColor),
                    colorAt(next, top, height, topColor, bottomColor));
            y = next;
        }
    }

    private static void addCornerArc(
            Matrix4f matrix, float centerX, float centerY, float directionX, float directionY, float radius,
            float exponent, int segments, int color) {
        float[] previous = cornerArcPoint(centerX, centerY, directionX, directionY, radius, exponent, 0.0F);
        for (int index = 1; index <= segments; index++) {
            float[] current = cornerArcPoint(centerX, centerY, directionX, directionY, radius, exponent,
                    (float) index / segments);
            GuiDrawUtils.quadBuffer.addVertex(matrix, previous[0], previous[1], 0.0F).setColor(color);
            GuiDrawUtils.quadBuffer.addVertex(matrix, current[0], current[1], 0.0F).setColor(color);
            GuiDrawUtils.quadBuffer.addVertex(matrix, current[2], current[3], 0.0F).setColor(color);
            GuiDrawUtils.quadBuffer.addVertex(matrix, previous[2], previous[3], 0.0F).setColor(color);
            previous = current;
        }
    }

    /**
     * @return the outer and inner (thickness-offset) point of one superellipse corner sample, as
     *         {@code [outerX, outerY, innerX, innerY]}
     */
    private static float[] cornerArcPoint(
            float centerX, float centerY, float directionX, float directionY, float radius, float exponent,
            float progress) {
        float angle = (float) (Math.PI * 0.5D * progress);
        float cosine = Mth.clamp((float) Math.cos(angle), 0.0F, 1.0F);
        float sine = Mth.clamp((float) Math.sin(angle), 0.0F, 1.0F);
        float normalizedX = (float) Math.pow(cosine, 2.0D / exponent);
        float normalizedY = (float) Math.pow(sine, 2.0D / exponent);
        float x = centerX + directionX * radius * normalizedX;
        float y = centerY + directionY * radius * normalizedY;
        float toCenterX = centerX - x;
        float toCenterY = centerY - y;
        float distance = (float) Math.sqrt(toCenterX * toCenterX + toCenterY * toCenterY);
        float innerX = x;
        float innerY = y;
        if (distance > MIN_RADIUS) {
            innerX += toCenterX / distance * OUTLINE_THICKNESS;
            innerY += toCenterY / distance * OUTLINE_THICKNESS;
        }
        return new float[]{x, y, innerX, innerY};
    }

    private static void addTrapezoid(
            Matrix4f matrix, float leftTop, float rightTop, float top, float leftBottom, float rightBottom,
            float bottom, int colorTop, int colorBottom) {
        GuiDrawUtils.quadBuffer.addVertex(matrix, leftBottom, bottom, 0.0F).setColor(colorBottom);
        GuiDrawUtils.quadBuffer.addVertex(matrix, rightBottom, bottom, 0.0F).setColor(colorBottom);
        GuiDrawUtils.quadBuffer.addVertex(matrix, rightTop, top, 0.0F).setColor(colorTop);
        GuiDrawUtils.quadBuffer.addVertex(matrix, leftTop, top, 0.0F).setColor(colorTop);
    }

    private static float cornerOffset(
            float y, float top, float bottom, float radius, boolean fromTop, float exponent) {
        float normalized = fromTop ? 1.0F - (y - top) / radius : (y - (bottom - radius)) / radius;
        normalized = Mth.clamp(normalized, 0.0F, 1.0F);
        return radius * (1.0F - cornerProfile(normalized, exponent));
    }

    /**
     * @return the superellipse extent in {@code [0, 1]} at the normalized distance {@code value}
     *         from the tangent point; the curvature reaches zero at {@code value = 1} for n &gt; 2
     */
    private static float cornerProfile(float value, float exponent) {
        return Superellipse.cornerProfile(value, exponent);
    }

    private static int colorAt(float y, float top, float height, int topColor, int bottomColor) {
        if (topColor == bottomColor) {
            return topColor;
        }
        return lerpColor(topColor, bottomColor, (y - top) / height);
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

    /**
     * Resolves the radius from the scope that owns the target: the HUD module configures HUD
     * surfaces, the UI module configures ClickGUI panels, buttons and inputs.
     */
    private static float resolveRadius(float left, float top, float right, float bottom, Target target) {
        float configured;
        if (target == Target.HUD) {
            HUDModule hud = ClientContext.getModule(HUDModule.class);
            if (hud == null || hud.roundedSetting == null || !hud.roundedSetting.getValue()
                    || hud.cornerRadiusSetting == null) {
                return 0.0F;
            }
            configured = hud.cornerRadiusSetting.getValue();
        } else {
            UIModule ui = UIModule.INSTANCE;
            if (ui == null || ui.roundedSetting == null || !ui.roundedSetting.getValue()
                    || ui.cornerRadiusSetting == null) {
                return 0.0F;
            }
            boolean targetEnabled = switch (target) {
                case PANEL -> ui.roundedPanelsSetting != null && ui.roundedPanelsSetting.getValue();
                case BUTTON -> ui.roundedButtonsSetting != null && ui.roundedButtonsSetting.getValue();
                case INPUT -> ui.roundedInputsSetting != null && ui.roundedInputsSetting.getValue();
                case HUD -> false;
            };
            if (!targetEnabled) {
                return 0.0F;
            }
            configured = ui.cornerRadiusSetting.getValue();
        }
        float maximum = Math.min(right - left, bottom - top) * 0.5F;
        return Math.max(0.0F, Math.min(configured, maximum));
    }

    private static float smoothingExponent(Target target) {
        if (target == Target.HUD) {
            HUDModule hud = ClientContext.getModule(HUDModule.class);
            if (hud != null && hud.cornerSmoothingSetting != null) {
                return Math.max(Superellipse.MIN_EXPONENT, hud.cornerSmoothingSetting.getValue());
            }
            return Superellipse.DEFAULT_EXPONENT;
        }
        UIModule ui = UIModule.INSTANCE;
        if (ui == null || ui.cornerSmoothingSetting == null) {
            return Superellipse.DEFAULT_EXPONENT;
        }
        return Math.max(Superellipse.MIN_EXPONENT, ui.cornerSmoothingSetting.getValue());
    }
}
