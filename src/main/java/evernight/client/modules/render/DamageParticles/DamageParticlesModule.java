package evernight.client.modules.render.DamageParticles;

import com.mojang.blaze3d.vertex.PoseStack;
import evernight.client.ClientAccess;
import evernight.client.events.core.EventHandler;
import evernight.client.events.player.LocalPlayerTickEvent;
import evernight.client.events.render.HudRenderEvent;
import evernight.client.modules.Module;
import evernight.client.modules.ModuleCategory;
import evernight.client.render.font.FontRenderer;
import evernight.client.render.gui.GuiScaleUtils;
import evernight.client.render.util.RenderUtils;
import evernight.client.settings.core.Setting;
import evernight.client.settings.core.SettingLabelCondition;
import evernight.client.settings.types.BooleanSetting;
import evernight.client.settings.types.ColorSetting;
import evernight.client.settings.types.NumberSetting;
import it.unimi.dsi.fastutil.objects.Reference2FloatOpenHashMap;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;

import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Shows floating damage, heal and death numbers above entities.
 *
 * <p>Health changes are detected by comparing the health (absorption included) of every living
 * entity against the previous tick, so no server side event is required and damage from any source
 * (melee, projectiles, explosions, fall damage) produces a number.
 */
public class DamageParticlesModule extends Module implements ClientAccess {
    /** Below this health difference a change is treated as rounding noise and ignored. */
    private static final float HEALTH_EPSILON = 0.05F;
    /** Hard cap so an explosion on a large group cannot grow the list without bound. */
    private static final int MAX_POPUPS = 96;
    private static final long FADE_IN_MILLIS = 100L;
    private static final long POP_MILLIS = 150L;
    private static final float DEATH_HEALTH = 0.0F;

    private final Setting<Float> rangeSetting;
    private final Setting<Integer> timeToLiveSetting;
    private final Setting<Float> displacementSetting;
    private final Setting<Float> scaleSetting;
    private final Setting<Boolean> selfSetting;
    private final Setting<Boolean> showHealSetting;
    private final Setting<Color> damageColorSetting;
    private final Setting<Color> deathColorSetting;
    private final Setting<Color> healColorSetting;

    private final List<DamagePopup> popups = new ArrayList<>();
    private final Reference2FloatOpenHashMap<LivingEntity> previousHealth = new Reference2FloatOpenHashMap<>();
    private final Reference2FloatOpenHashMap<LivingEntity> currentHealth = new Reference2FloatOpenHashMap<>();
    private final Matrix4f projection = new Matrix4f();
    private final Vector4f projected = new Vector4f();

    public DamageParticlesModule() {
        super("DamageParticles", ModuleCategory.RENDER);
        this.rangeSetting = this.add(new NumberSetting<>("Range", 64.0F, 4.0F, 128.0F).withUnit("m"));
        this.rangeSetting.setBoundaryLabel("Unlimited", SettingLabelCondition.MAX);
        this.timeToLiveSetting = this.add(new NumberSetting<>("TimeToLive", 1000, 200, 5000).withUnit("ms"));
        this.displacementSetting = this.add(new NumberSetting<>("Displacement", 0.8F, 0.0F, 3.0F));
        this.scaleSetting = this.add(new NumberSetting<>("Scale", 1.0F, 0.5F, 3.0F));
        this.selfSetting = this.add(new BooleanSetting("Self", false));
        this.showHealSetting = this.add(new BooleanSetting("ShowHeal", true));
        Setting<Boolean> colors = this.add(new BooleanSetting("Colors", true).markAsGroup());
        this.damageColorSetting = this.add(new ColorSetting("DamageColor", new Color(0xFFFF5555, true)).dependsOn(colors));
        this.deathColorSetting = this.add(new ColorSetting("DeathColor", new Color(0xFFAA0000, true)).dependsOn(colors));
        this.healColorSetting = this.add(new ColorSetting("HealColor", new Color(0xFF55FF55, true)).dependsOn(colors));
        this.setDrawn(false);
    }

    @EventHandler
    private void onLocalPlayerTick(LocalPlayerTickEvent event) {
        if (this.isWorldUnavailable()) {
            this.previousHealth.clear();
            return;
        }
        this.currentHealth.clear();
        Vec3 cameraPosition = ClientAccess.evernightMinecraft.gameRenderer.getMainCamera().position();
        boolean unlimitedRange = this.rangeSetting.isAtMaximum();
        float maximumRangeSquared = this.rangeSetting.getValue() * this.rangeSetting.getValue();
        for (Entity entity : ClientAccess.evernightMinecraft.level.entitiesForRendering()) {
            if (!(entity instanceof LivingEntity living)) {
                continue;
            }
            if (entity == ClientAccess.evernightMinecraft.player && !this.selfSetting.getValue()) {
                continue;
            }
            if (!unlimitedRange && cameraPosition.distanceToSqr(entity.position()) > maximumRangeSquared) {
                continue;
            }
            float health = living.getHealth() + living.getAbsorptionAmount();
            this.currentHealth.put(living, health);
            if (!this.previousHealth.containsKey(living)) {
                continue;
            }
            float delta = health - this.previousHealth.getFloat(living);
            if (Math.abs(delta) < HEALTH_EPSILON) {
                continue;
            }
            this.spawnPopup(living, delta, health);
        }
        this.previousHealth.clear();
        this.previousHealth.putAll(this.currentHealth);
    }

    private void spawnPopup(LivingEntity entity, float delta, float health) {
        boolean death = health <= DEATH_HEALTH || entity.isDeadOrDying();
        boolean heal = delta > 0.0F;
        if (heal && !this.showHealSetting.getValue()) {
            return;
        }
        Color color;
        if (death) {
            color = this.deathColorSetting.getValue();
        } else if (heal) {
            color = this.healColorSetting.getValue();
        } else {
            color = this.damageColorSetting.getValue();
        }
        if (color.getAlpha() == 0) {
            return;
        }
        String text = (heal ? "+" : "-") + formatAmount(Math.abs(delta));
        Vec3 position = entity.getBoundingBox().getCenter()
                .add(0.0D, entity.getBbHeight() * 0.5D + 0.35D, 0.0D);
        // A tiny per-number jitter keeps multiple hits on the same entity readable instead of stacked.
        long seed = System.nanoTime() ^ entity.getId();
        double offsetX = ((seed & 0xFF) / 255.0D - 0.5D) * 0.5D;
        double offsetZ = (((seed >> 8) & 0xFF) / 255.0D - 0.5D) * 0.5D;
        position = position.add(offsetX, 0.0D, offsetZ);
        this.popups.add(new DamagePopup(position, text, color.getRGB(), System.currentTimeMillis(),
                this.timeToLiveSetting.getValue(), this.scaleSetting.getValue()));
        if (this.popups.size() > MAX_POPUPS) {
            this.popups.remove(0);
        }
    }

    private static String formatAmount(float amount) {
        if (Math.abs(amount - Math.round(amount)) < 0.01F) {
            return Integer.toString(Math.round(amount));
        }
        return String.format(java.util.Locale.ROOT, "%.1f", amount);
    }

    @EventHandler
    private void onHudRender(HudRenderEvent event) {
        long now = System.currentTimeMillis();
        this.popups.removeIf(popup -> now - popup.spawnMillis() > popup.timeToLiveMillis());
        if (this.popups.isEmpty() || this.isWorldUnavailable()) {
            return;
        }
        this.projection.set(RenderUtils.WORLD_RENDER_PROJECTION_MATRIX).mul(RenderUtils.WORLD_VIEW_MATRIX);
        Vec3 cameraPosition = ClientAccess.evernightMinecraft.gameRenderer.getMainCamera().position();
        double guiWidth = GuiScaleUtils.getScaledWidth();
        double guiHeight = GuiScaleUtils.getScaledHeight();
        PoseStack poses = event.getPoseStack();
        for (DamagePopup popup : this.popups) {
            float progress = Mth.clamp((float) (now - popup.spawnMillis()) / popup.timeToLiveMillis(), 0.0F, 1.0F);
            float elapsed = now - popup.spawnMillis();
            float alpha = Mth.clamp(elapsed / FADE_IN_MILLIS, 0.0F, 1.0F)
                    * (progress < 0.7F ? 1.0F : 1.0F - (progress - 0.7F) / 0.3F);
            if (alpha <= 0.01F) {
                continue;
            }
            double rise = this.displacementSetting.getValue() * easeOutCubic(progress);
            Vec3 worldPosition = popup.position().add(0.0D, rise, 0.0D);
            if (!this.project(worldPosition, cameraPosition, guiWidth, guiHeight)) {
                continue;
            }
            float pop = 1.0F + 0.5F * (1.0F - easeOutCubic(Mth.clamp(elapsed / POP_MILLIS, 0.0F, 1.0F)));
            float scale = popup.scale() * pop;
            float textWidth = FontRenderer.INSTANCE.getWidth(popup.text()) * scale;
            int argb = ((Math.round(alpha * 255.0F) & 0xFF) << 24) | (popup.color() & 0xFFFFFF);
            poses.pushPose();
            try {
                poses.translate((float) (this.projected.x - textWidth * 0.5F), (float) this.projected.y, 0.0F);
                poses.scale(scale, scale, 1.0F);
                FontRenderer.INSTANCE.drawWithShadow(poses, Component.literal(popup.text()), 0.0F, 0.0F, argb);
            } finally {
                poses.popPose();
            }
        }
        FontRenderer.INSTANCE.flush();
    }

    private boolean project(Vec3 worldPosition, Vec3 cameraPosition, double width, double height) {
        this.projected.set((float) (worldPosition.x - cameraPosition.x),
                (float) (worldPosition.y - cameraPosition.y),
                (float) (worldPosition.z - cameraPosition.z), 1.0F);
        this.projection.transform(this.projected);
        if (!this.projected.isFinite() || this.projected.w <= 0.05F) {
            return false;
        }
        float screenX = (this.projected.x / this.projected.w + 1.0F) * 0.5F * (float) width;
        float screenY = (1.0F - this.projected.y / this.projected.w) * 0.5F * (float) height;
        this.projected.set(screenX, screenY, 0.0F, 0.0F);
        return screenX > -64.0F && screenY > -64.0F && screenX < width + 64.0D && screenY < height + 64.0D;
    }

    private static float easeOutCubic(float progress) {
        float inverse = 1.0F - Mth.clamp(progress, 0.0F, 1.0F);
        return 1.0F - inverse * inverse * inverse;
    }

    @Override
    public void onEnable() {
        this.popups.clear();
        this.previousHealth.clear();
    }

    @Override
    public void onDisable() {
        this.popups.clear();
        this.previousHealth.clear();
    }

    private record DamagePopup(Vec3 position, String text, int color, long spawnMillis, long timeToLiveMillis, float scale) {
    }
}
