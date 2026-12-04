package evernight.client.modules.render.Trajectories;

import com.mojang.blaze3d.vertex.*;
import evernight.client.ClientAccess;
import evernight.client.events.network.ConnectScreenConnectEvent;
import evernight.client.events.core.EventHandler;
import evernight.client.events.player.LocalPlayerPreTickEvent;
import evernight.client.events.render.WorldRenderEvent;
import evernight.client.modules.Module;
import evernight.client.modules.ModuleCategory;
import evernight.client.render.*;
import evernight.client.settings.types.BooleanSetting;
import evernight.client.settings.types.ColorSetting;
import evernight.client.settings.types.NumberSetting;
import evernight.client.settings.core.Setting;
import evernight.client.utils.core.ElapsedTimer;
import evernight.client.utils.combat.BoundingBoxUtils;
import net.minecraft.client.CameraType;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.entity.projectile.hurtingprojectile.WitherSkull;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownExperienceBottle;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.*;

import java.awt.*;
import java.util.*;
import java.util.List;
import evernight.client.render.color.ColorUtils;
import evernight.client.render.mesh.MeshBuffer;
import evernight.client.render.mesh.MeshDrawContext;
import evernight.client.render.mesh.WorldBoxRenderer;
import evernight.client.render.util.ClientRenderTypes;
import evernight.client.render.util.RenderUtils;

public class TrajectoriesModule extends Module {
    private static final int MAX_SIMULATION_TICKS = 400;
    private static final int MAX_TRACKED_PROJECTILES = 256;
    protected final Setting<Boolean> bowSetting;
    protected final Setting<Boolean> crossbowSetting;
    protected final Setting<Boolean> tridentSetting;
    protected final Setting<Boolean> pearlsSetting;
    protected final Setting<Boolean> expSetting;
    protected final Setting<Boolean> othersSetting;
    private final ProjectileTrajectorySimulator simulator = new ProjectileTrajectorySimulator();
    private final Setting<Float> lineWidthSetting;
    private final Setting<Boolean> onlyOwnSetting;
    private final Setting<Boolean> predictSetting;
    private final Setting<Boolean> airborneSetting;
    private final Setting<Boolean> trailSetting;
    private final Setting<Integer> trailLengthSetting;
    private final Setting<Color> colorSetting;
    private final Map<Integer, List<Vec3>> trailsByEntityId = new LinkedHashMap<>();
    private final ElapsedTimer trailSampleTimer = new ElapsedTimer();
    private ClientLevel trailLevel;
    private Vec3 previousPlayerVelocity = Vec3.ZERO;
    private float previousBowPower;

    public TrajectoriesModule() {
        super("Trajectories", ModuleCategory.RENDER);
        this.lineWidthSetting = this.add(new NumberSetting<>("LineWidth", 1.0F, 0.1F, 5.0F));
        this.onlyOwnSetting = this.add(new BooleanSetting("OnlyOwn", true));
        this.predictSetting = this.add(new BooleanSetting("Predict", true));
        this.airborneSetting = this.add(new BooleanSetting("Airborne", false).markVisibilityDependency());
        this.trailSetting = this.add(new BooleanSetting("Trail", true).markVisibilityDependency().dependsOn(this.airborneSetting));
        this.trailLengthSetting = this.add(new NumberSetting<>("TrailLength", 100, 5, 400)
                .dependsOn(this.trailSetting));
        this.colorSetting = this.add(new ColorSetting("Color", new Color(-1312974337, true)));
        Setting<Boolean> targets = this.add(new BooleanSetting("Targets", false).markAsGroup().markVisibilityDependency());
        this.bowSetting = this.add(new BooleanSetting("Bow", true).dependsOn(targets));
        this.crossbowSetting = this.add(new BooleanSetting("Crossbow", true).dependsOn(targets));
        this.tridentSetting = this.add(new BooleanSetting("Trident", true).dependsOn(targets));
        this.pearlsSetting = this.add(new BooleanSetting("Pearls", true).dependsOn(targets));
        this.expSetting = this.add(new BooleanSetting("Exp", true).dependsOn(targets));
        this.othersSetting = this.add(new BooleanSetting("Others", true).dependsOn(targets));
        this.trailSetting.setChangeCallback(this.trailsByEntityId::clear);
        this.trailLengthSetting.setChangeCallback(this.trailsByEntityId::clear);
        this.airborneSetting.setChangeCallback(this.trailsByEntityId::clear);
        this.setDrawn(false);
    }

    private boolean shouldTraceEntity(Entity entity) {
        Player localPlayer = ClientAccess.evernightMinecraft.player;
        if (entity instanceof Player) {
            return this.predictSetting.getValue() && (entity == localPlayer || !this.onlyOwnSetting.getValue());
        }
        if (!(entity instanceof Projectile projectile) || entity instanceof WitherSkull
                || !this.airborneSetting.getValue()) return false;
        if (this.onlyOwnSetting.getValue() && projectile.getOwner() != localPlayer) return false;
        if (entity instanceof ThrownEnderpearl) return this.pearlsSetting.getValue();
        if (entity instanceof ThrownExperienceBottle) return this.expSetting.getValue();
        if (entity instanceof ThrownTrident) return this.tridentSetting.getValue();
        if (entity instanceof AbstractArrow) return this.bowSetting.getValue() || this.crossbowSetting.getValue();
        return this.othersSetting.getValue();
    }

    private InteractionHand getLaunchHand(Player player) {
        if (player.isUsingItem() && this.simulator.isEnabledProjectileItem(player.getUseItem().getItem())) {
            return player.getUsedItemHand();
        }
        return this.simulator.isEnabledProjectileItem(player.getMainHandItem().getItem())
                ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
    }

    @EventHandler
    private void onWorldRender(WorldRenderEvent.Main event) {
        if (this.isWorldUnavailable()) return;
        ClientLevel level = ClientAccess.evernightMinecraft.level;
        this.refreshTrailLevel(level);
        boolean sampleTrail = this.trailSampleTimer.hasElapsedAndReset(25L);
        List<TrajectoryPath> paths = new ArrayList<>();
        for (Entity entity : level.entitiesForRendering()) {
            if (!this.shouldTraceEntity(entity)) continue;
            boolean predicted = entity instanceof Player;
            if (entity instanceof Projectile projectile) {
                if (!this.simulator.initializeFromProjectile(projectile, event.getPartialTick())) continue;
            } else if (entity instanceof Player player) {
                ItemStack stack = player.getItemInHand(this.getLaunchHand(player));
                if (!this.simulator.initializeFromItem(player, stack, 0.0D, true, event.getPartialTick())) continue;
            }
            TrajectoryPath path = new TrajectoryPath(entity, predicted);
            path.simulate();
            if (!predicted && this.trailSetting.getValue()) {
                path.trail = this.sampleTrail(entity, sampleTrail, event.getPartialTick());
            }
            paths.add(path);
        }
        if (paths.isEmpty()) return;
        Color color = this.colorSetting.getValue();
        float lineWidth = this.lineWidthSetting.getValue();
        BufferBuilder buffer = Tesselator.getInstance().begin(VertexFormat.Mode.LINES, DefaultVertexFormat.POSITION_COLOR_NORMAL_LINE_WIDTH);
        RenderType previousRenderType = MeshDrawContext.getRenderType();
        try {
            for (TrajectoryPath path : paths) path.render(event, buffer, color, lineWidth);
        } finally {
            try {
                MeshDrawContext.setRenderType(ClientRenderTypes.worldLines());
                MeshBuffer.draw(buffer);
            } finally {
                MeshDrawContext.setRenderType(previousRenderType);
            }
        }
    }

    private List<Vec3> sampleTrail(Entity entity, boolean sample, float partialTick) {
        int id = entity.getId();
        List<Vec3> trail = this.trailsByEntityId.get(id);
        if (trail == null) {
            if (this.trailsByEntityId.size() >= MAX_TRACKED_PROJECTILES) {
                this.trailsByEntityId.remove(this.trailsByEntityId.keySet().iterator().next());
            }
            trail = new ArrayList<>();
            this.trailsByEntityId.put(id, trail);
        }
        if (sample) trail.add(entity.getPosition(partialTick));
        int limit = Math.max(5, Math.min(400, this.trailLengthSetting.getValue()));
        while (trail.size() > limit) trail.removeFirst();
        return trail;
    }

    private void refreshTrailLevel(ClientLevel level) {
        if (this.trailLevel != level) {
            this.trailsByEntityId.clear();
            this.trailLevel = level;
        }
        this.trailsByEntityId.keySet().removeIf(id -> level.getEntity(id) == null);
    }

    @Override
    public void onDisable() {
        this.trailsByEntityId.clear();
        this.trailLevel = null;
        this.previousPlayerVelocity = Vec3.ZERO;
        this.previousBowPower = 0.0F;
    }

    @EventHandler
    private void onConnectScreenConnectEvent(ConnectScreenConnectEvent event) {
        this.onDisable();
    }

    @EventHandler
    private void onLocalPlayerPreTick(LocalPlayerPreTickEvent event) {
        if (this.isWorldUnavailable()) return;
        Player player = ClientAccess.evernightMinecraft.player;
        this.previousPlayerVelocity = player.getDeltaMovement();
        this.previousBowPower = player.isUsingItem() && player.getUseItem().getItem() instanceof BowItem
                ? BowItem.getPowerForTime(player.getTicksUsingItem()) : 0.0F;
        this.refreshTrailLevel(ClientAccess.evernightMinecraft.level);
    }

    public Vec3 getPreviousPlayerVelocity() {
        return this.previousPlayerVelocity;
    }

    public float getPreviousBowPower() {
        return this.previousBowPower;
    }

    private final class TrajectoryPath {
        private final List<Vec3> points = new ArrayList<>();
        private final Entity source;
        private final boolean predicted;
        private List<Vec3> trail = Collections.emptyList();
        private AABB blockHitBounds;
        private Entity hitEntity;

        private TrajectoryPath(Entity source, boolean predicted) {
            this.source = source;
            this.predicted = predicted;
        }

        private void simulate() {
            this.appendPosition();
            for (int tick = 0; tick < MAX_SIMULATION_TICKS; tick++) {
                HitResult hit = TrajectoriesModule.this.simulator.step();
                if (hit != null) {
                    if (hit instanceof BlockHitResult blockHit && hit.getType() == HitResult.Type.BLOCK) {
                        this.blockHitBounds = new AABB(hit.getLocation(), hit.getLocation());
                        Direction.Axis axis = blockHit.getDirection().getAxis();
                        this.blockHitBounds = this.blockHitBounds.inflate(axis == Direction.Axis.X ? 0.0D : 0.25D,
                                axis == Direction.Axis.Y ? 0.0D : 0.25D, axis == Direction.Axis.Z ? 0.0D : 0.25D);
                        this.points.add(hit.getLocation());
                    } else if (hit instanceof EntityHitResult entityHit) {
                        this.hitEntity = entityHit.getEntity();
                        this.points.add(hit.getLocation());
                    }
                    break;
                }
                this.appendPosition();
            }
        }

        private void appendPosition() {
            this.points.add(new Vec3(TrajectoriesModule.this.simulator.position.x,
                    TrajectoriesModule.this.simulator.position.y, TrajectoriesModule.this.simulator.position.z));
        }

        private void render(WorldRenderEvent.Main event, BufferBuilder buffer, Color color, float lineWidth) {
            PoseStack poses = event.getPoseStack();
            if (this.predicted && this.source == ClientAccess.evernightMinecraft.player
                    && ClientAccess.evernightMinecraft.options.getCameraType() == CameraType.FIRST_PERSON) {
                poses = new PoseStack();
                RenderUtils.applyInverseViewBobbing(poses, event.getPartialTick());
                RenderUtils.applyCameraRotation(poses);
            }
            Vec3 last = this.drawPolyline(poses, buffer, this.trail, null, color.getRGB(), lineWidth);
            this.drawPolyline(poses, buffer, this.points, last, color.getRGB(), lineWidth);
            if (this.blockHitBounds != null) {
                WorldBoxRenderer.fillBox(poses, this.blockHitBounds, ColorUtils.withAlpha(color, 60));
                WorldBoxRenderer.outlineBox(poses, this.blockHitBounds, color, lineWidth);
            }
            if (this.hitEntity != null && this.source == ClientAccess.evernightMinecraft.player) {
                AABB bounds = BoundingBoxUtils.getRenderBounds(this.hitEntity, event.getPartialTick());
                WorldBoxRenderer.fillBox(poses, bounds, ColorUtils.withAlpha(color, 60));
            }
        }

        private Vec3 drawPolyline(PoseStack poses, BufferBuilder buffer, List<Vec3> path, Vec3 previous, int color, float lineWidth) {
            for (Vec3 point : path) {
                if (previous != null)
                    RenderUtils.INSTANCE.addWorldLine(poses, buffer, previous, point, lineWidth, color, color);
                previous = point;
            }
            return previous;
        }
    }
}