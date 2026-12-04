package evernight.client.modules.render.ESP;

import com.mojang.blaze3d.vertex.PoseStack;
import evernight.client.ClientAccess;
import evernight.client.events.render.HudRenderEvent;
import evernight.client.modules.client.Fonts.FontsModule;
import evernight.client.render.color.ColorUtils;
import evernight.client.render.font.FontRenderer;
import evernight.client.render.gui.GuiDrawUtils;
import evernight.client.render.util.RenderUtils;
import evernight.client.render.text.Translations;
import evernight.client.utils.combat.BoundingBoxUtils;
import evernight.client.utils.entity.EntityUtils;
import evernight.client.utils.entity.PlayerState;
import evernight.client.utils.inventory.PotionUtils;
import net.minecraft.client.gui.Font.DisplayMode;
import net.minecraft.network.chat.Component;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownExperienceBottle;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;

import java.awt.*;
import java.util.*;
import java.util.List;

final class ESP2DRenderer implements ClientAccess {
    /**
     * Boxes whose nearest corner is closer than this to the eye plane are skipped. Dividing a
     * corner by a near-zero {@code w} throws it across the whole viewport, which is what used to
     * make close boxes cover the screen.
     */
    private static final float EYE_PLANE_EPSILON = 0.05F;
    private final ESPModule module;
    private final List<Entity> targets = new ArrayList<>();
    private final Matrix4f projection = new Matrix4f();
    private final Vector4f screenBounds = new Vector4f();
    private final Vector4f corner = new Vector4f();

    ESP2DRenderer(ESPModule module) {
        this.module = module;
    }

    private static void drawText(PoseStack poses, Component text, float x, float y, float scale, float alignment, int color) {
        poses.pushPose();
        try {
            poses.translate(x, y, 0.0F);
            poses.scale(scale, scale, 1.0F);
            FontRenderer.INSTANCE.drawWithShadow(poses, text, -FontRenderer.INSTANCE.getWidth(text) * alignment, 0.0F, color, DisplayMode.NORMAL);
        } finally {
            poses.popPose();
        }
    }

    static float lifecycleOpacity(int ageTicks, int deathTicks, float partialTick) {
        float opacity = Mth.clamp((ageTicks - 1 + partialTick) / 6.0F, 0.0F, 1.0F);
        if (deathTicks > 0) opacity *= 1.0F - Mth.clamp((deathTicks - 1 + partialTick) / 8.0F, 0.0F, 1.0F);
        return opacity * opacity * (3.0F - 2.0F * opacity);
    }

    static void squareBounds(Vector4f bounds) {
        float centerX = (bounds.x + bounds.z) * 0.5F;
        float centerY = (bounds.y + bounds.w) * 0.5F;
        float radius = Math.max(bounds.z - bounds.x, bounds.w - bounds.y) * 0.5F;
        bounds.set(centerX - radius, centerY - radius, centerX + radius, centerY + radius);
    }

    static void drawFill(PoseStack poses, Vector4f bounds, int fill, int tint) {
        GuiDrawUtils.fillRect(poses, bounds.x, bounds.y, bounds.z, bounds.w, fill);
        int x = (int) (bounds.x + 3.0F), y = (int) (bounds.y + 3.0F);
        int width = (int) (bounds.z - bounds.x - 7.0F), height = (int) (bounds.w - bounds.y - 7.0F);
        if (width <= 0 || height <= 0) return;
        int upper = height / 2, lower = height - upper;
        int transparent = tint & 0xFFFFFF;
        GuiDrawUtils.fillGradientRect(poses.last().pose(), x, y, width, upper, tint, tint, transparent, transparent);
        GuiDrawUtils.fillGradientRect(poses.last().pose(), x, y + upper, width, lower, transparent, transparent, tint, tint);
    }

    static void drawBox(PoseStack poses, Vector4f bounds, float width, float length, int color) {
        if ((color >>> 24) == 0 || width <= 0.0F) return;
        float x = bounds.x, y = bounds.y, right = bounds.z, bottom = bounds.w;
        float half = width * 0.5F;
        float horizontal = (right - x) * length * 0.5F;
        float vertical = (bottom - y) * length * 0.5F;
        for (int sideX = 0; sideX < 2; sideX++) {
            float edgeX = sideX == 0 ? x : right;
            float endX = edgeX == x ? x + horizontal : right - horizontal;
            for (int sideY = 0; sideY < 2; sideY++) {
                float edgeY = sideY == 0 ? y : bottom;
                float endY = edgeY == y ? y + vertical : bottom - vertical;
                GuiDrawUtils.fillRect(poses, Math.min(edgeX, endX) - half, edgeY - half, Math.max(edgeX, endX) + half, edgeY + half, color);
                GuiDrawUtils.fillRect(poses, edgeX - half, Math.min(edgeY, endY) - half, edgeX + half, Math.max(edgeY, endY) + half, color);
            }
        }
    }

    /**
     * Projects the eight corners of a world-space box into physical screen pixels and stores the
     * rectangle that covers them in {@code result}.
     *
     * <p>Every corner is transformed once and divided by its own {@code w}; the rectangle is the
     * min/max of those eight points, and a box with any corner at or behind the eye plane is
     * dropped. This is what Meteor's 2D ESP does: the screen rectangle of a convex box is bounded
     * by its vertices, so no other sample point can make it larger.
     *
     * <p>The previous version clipped the box against the near plane, added the clipped edge
     * intersections and clamped the rectangle into the viewport. Those intersections are not
     * silhouette vertices, so a box reaching the near plane sprawled over the whole screen and kept
     * changing size while turning. The rectangle is deliberately left unclamped here: the HUD pass
     * clips whatever ends up off the viewport.
     */
    static boolean projectBounds(Matrix4f projection, AABB box, Vec3 camera, int width, int height, Vector4f corner, Vector4f result) {
        if (width <= 0 || height <= 0) return false;
        float minX = Float.POSITIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        for (int index = 0; index < 8; index++) {
            corner.set((float) (((index & 1) == 0 ? box.minX : box.maxX) - camera.x),
                    (float) (((index & 2) == 0 ? box.minY : box.maxY) - camera.y),
                    (float) (((index & 4) == 0 ? box.minZ : box.maxZ) - camera.z), 1.0F);
            projection.transform(corner);
            // A corner without a positive w gets mirrored to the opposite side by the perspective divide.
            if (!corner.isFinite() || corner.w <= EYE_PLANE_EPSILON) return false;
            float screenX = (corner.x / corner.w + 1.0F) * width * 0.5F;
            float screenY = (1.0F - corner.y / corner.w) * height * 0.5F;
            minX = Math.min(minX, screenX);
            minY = Math.min(minY, screenY);
            maxX = Math.max(maxX, screenX);
            maxY = Math.max(maxY, screenY);
        }
        // Fully outside the viewport; callers also anchor their labels to this rectangle.
        if (maxX < 0.0F || maxY < 0.0F || minX > width || minY > height) return false;
        result.set(minX, minY, maxX, maxY);
        return maxX > minX && maxY > minY;
    }

    void render(HudRenderEvent event, Iterable<Entity> entities) {
        Vec3 camera = evernightMinecraft.gameRenderer.getMainCamera().position();
        // The caller already filtered and sorted the targets by distance, so this pass only draws.
        this.targets.clear();
        for (Entity entity : entities) {
            if (!(entity instanceof net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl)) {
                this.targets.add(entity);
            }
        }
        // The world pass submits camera-relative vertices, so this captured pair reproduces its clip
        // space exactly, view bobbing included. Rebuilding the view from the HUD pose stack used the
        // bobbing-free projection, which let the boxes slide against the entities while walking.
        this.projection.set(RenderUtils.WORLD_RENDER_PROJECTION_MATRIX).mul(RenderUtils.WORLD_VIEW_MATRIX);
        PoseStack poses = event.getPoseStack();
        poses.pushPose();
        try {
            float scale = 1.0F / evernightMinecraft.getWindow().getGuiScale();
            poses.scale(scale, scale, scale);
            for (Entity entity : this.targets) this.renderEntity(event, poses, entity, camera);
            GuiDrawUtils.flush();
        } finally {
            poses.popPose();
        }
    }

    private void renderEntity(HudRenderEvent event, PoseStack poses, Entity entity, Vec3 camera) {
        AABB bounds = BoundingBoxUtils.getRenderBounds(entity, event.getPartialTick());
        if (entity instanceof Player) bounds = bounds.inflate(0.125, 0.075, 0.125).move(0.0, 0.1, 0.0);
        else if (entity instanceof ThrownExperienceBottle) bounds = bounds.move(0.0, 0.2, 0.0);
        if (!projectBounds(this.projection, bounds, camera, evernightMinecraft.getWindow().getScreenWidth(),
                evernightMinecraft.getWindow().getScreenHeight(), this.corner, this.screenBounds)) return;
        if (entity instanceof ItemEntity || entity instanceof ThrownExperienceBottle) squareBounds(this.screenBounds);
        int color = this.module.renderHelper.getBaseEntityColor(entity).getRGB();
        int deathTicks = entity instanceof LivingEntity living ? living.deathTime : 0;
        float lifeOpacity = lifecycleOpacity(entity.tickCount, deathTicks, event.getPartialTick());
        double distance = camera.distanceTo(new Vec3(Mth.clamp(camera.x, bounds.minX, bounds.maxX),
                Mth.clamp(camera.y, bounds.minY, bounds.maxY), Mth.clamp(camera.z, bounds.minZ, bounds.maxZ)));
        float distanceOpacity = 0.25F + Mth.clamp(((float) distance - 0.5F) / 1.5F, 0.0F, 1.0F) * 0.75F;
        float opacity = lifeOpacity * distanceOpacity;
        int outline = ARGB.multiplyAlpha(ARGB.color(this.module.entityOutlineSetting.getValue(), color), opacity);
        int shadow = switch (this.module.entityShadowSetting.getValue()) {
            case BLACK -> outline & 0xFF000000;
            case DARK -> ColorUtils.darken(new Color(outline, true), 0.25F).getRGB();
            case NONE -> 0;
        };
        int fill = ARGB.multiplyAlpha(ARGB.color(this.module.entityFillSetting.getValue(), color), opacity);
        int tint = ARGB.multiplyAlpha(ARGB.color(this.module.entityTintSetting.getValue(), color), opacity);
        float left = this.screenBounds.x, top = this.screenBounds.y, right = this.screenBounds.z, bottom = this.screenBounds.w;
        drawFill(poses, this.screenBounds, fill, tint);
        float length = this.module.entityLengthSetting.getValue();
        float overlayScale = this.module.scale2DSetting.getValue();
        float thickness = overlayScale;
        drawBox(poses, this.screenBounds, thickness + 2.0F * overlayScale, length, shadow);
        drawBox(poses, this.screenBounds, thickness, length, outline);
        float health = entity instanceof PlayerState state ? state.evernight$getHealthFactor()
                : entity instanceof LivingEntity living ? EntityUtils.getHealthFraction(living) : 0.0F;
        float healthBarLeft = left;
        if (entity instanceof LivingEntity && this.module.healthBarSetting.getValue()) {
            int healthColor = this.module.healthColorSetting.getValue()
                    ? ColorUtils.withAlpha(new Color(ColorUtils.getHealthColor(health), true), Math.round(255.0F * lifeOpacity)).getRGB() : outline;
            float barRight = left - this.module.healthBarSpacingSetting.getValue() * overlayScale;
            healthBarLeft = barRight - this.module.healthBarWidthSetting.getValue() * overlayScale;
            GuiDrawUtils.fillRect(poses, healthBarLeft - overlayScale, top - overlayScale, barRight + overlayScale, bottom + overlayScale, shadow);
            GuiDrawUtils.fillRect(poses, healthBarLeft, top, barRight, bottom, ColorUtils.withAlpha(new Color(healthColor, true), Math.round(50.0F * lifeOpacity)));
            GuiDrawUtils.fillRect(poses, healthBarLeft, bottom - (bottom - top) * health, barRight, bottom, healthColor);
        }
        this.drawInformation(poses, entity, health, healthBarLeft, overlayScale, (Math.round(255.0F * lifeOpacity) << 24) | 0xFFFFFF);
    }

    private void drawInformation(PoseStack poses, Entity entity, float health, float healthBarLeft, float overlayScale, int textColor) {
        FontRenderer font = FontRenderer.INSTANCE;
        float scale = (FontsModule.INSTANCE.isToggled() ? 1.0F : 1.6F) * overlayScale;
        float center = (this.screenBounds.x + this.screenBounds.z) * 0.5F;
        if (this.module.nameSetting.getValue()) {
            Component name = entity instanceof Player player ? Component.literal(player.getGameProfile().name())
                    : entity instanceof ThrownExperienceBottle
                    ? Component.literal(Translations.ui("modules.ESP.ExperienceBottleLabel"))
                    : entity.getName();
            drawText(poses, name, center, this.screenBounds.y - 2.0F - font.getHeight() * scale, scale, 0.5F, textColor);
        }
        List<Component> below = new ArrayList<>();
        if (this.module.distanceSetting.getValue()) {
            double distance = evernightMinecraft.player.distanceTo(entity);
            boolean useKilometers = distance > 1000.0;
            String distanceUnit = useKilometers
                    ? Translations.ui("modules.ESP.KilometersUnit")
                    : Translations.ui("modules.ESP.MetersUnit");
            below.add(Component.literal(String.format(Locale.ROOT, "%.1f%s",
                    useKilometers ? distance / 1000.0 : distance, distanceUnit)));
        }
        if (entity instanceof LivingEntity living) {
            if (this.module.heldItemSetting.getValue() && !living.getMainHandItem().isEmpty())
                below.add(living.getMainHandItem().getHoverName());
            if (this.module.effectsSetting.getValue()) {
                float y = this.screenBounds.y;
                List<String> effects = new ArrayList<>();
                Set<?> activeEffects = PotionUtils.getEffectsByParticleColor(living);
                if (activeEffects.contains(MobEffects.RESISTANCE) && activeEffects.contains(MobEffects.SLOWNESS))
                    effects.add(Translations.ui("modules.ESP.EffectResistance"));
                if (activeEffects.contains(MobEffects.STRENGTH))
                    effects.add(Translations.ui("modules.ESP.EffectStrength"));
                if (activeEffects.contains(MobEffects.WEAKNESS))
                    effects.add(Translations.ui("modules.ESP.EffectWeakness"));
                for (String effect : effects) {
                    drawText(poses, Component.literal(effect), this.screenBounds.z + 3.0F, y, scale, 0.0F, textColor);
                    y += font.getHeight() * scale;
                }
            }
            if (this.module.healthBarSetting.getValue() && this.module.healthTextSetting.getValue()) {
                Component text = Component.literal(Integer.toString(Math.round(living.getHealth() + living.getAbsorptionAmount())));
                drawText(poses, text, healthBarLeft - 2.0F,
                        this.screenBounds.y + (this.screenBounds.w - this.screenBounds.y) * (1.0F - health), scale, 1.0F, textColor);
            }
        }
        float y = this.screenBounds.w + 2.0F;
        for (Component line : below) {
            drawText(poses, line, center, y, scale, 0.5F, textColor);
            y += font.getHeight() * scale;
        }
    }
}