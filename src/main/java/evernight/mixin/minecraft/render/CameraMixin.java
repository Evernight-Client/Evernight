package evernight.mixin.minecraft.render;

import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.ref.LocalFloatRef;
import evernight.client.ClientAccess;
import evernight.client.ClientContext;
import evernight.client.events.render.CameraSetupEvent;
import evernight.client.modules.movement.ElytraFly.ElytraFlyModule;
import evernight.client.modules.player.Freecam.FreecamModule;
import evernight.client.modules.render.CameraTweaks.CameraTweaksModule;
import evernight.client.modules.render.FreeLook.FreeLookModule;
import evernight.client.modules.render.NoRender.NoRenderModule;
import evernight.client.render.util.RenderUtils;
import evernight.client.utils.movement.EntityMotionAccess;
import net.minecraft.client.Camera;
import net.minecraft.util.Mth;
import net.minecraft.world.attribute.EnvironmentAttributeProbe;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.At.Shift;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Mixin(Camera.class)
public abstract class CameraMixin {
    private static final CameraTweaksModule cameraTweaks = ClientContext.getModule(CameraTweaksModule.class);
    private static final NoRenderModule noRenderModule = ClientContext.getModule(NoRenderModule.class);
    private static final ElytraFlyModule elytrafly = ClientContext.getModule(ElytraFlyModule.class);
    private static final FreecamModule freecam = ClientContext.getModule(FreecamModule.class);
    private static final FreeLookModule freelook = ClientContext.getModule(FreeLookModule.class);
    @Final
    @Shadow
    private Vector3f forwards;
    @Final
    @Shadow
    private Vector3f up;
    @Final
    @Shadow
    private Vector3f left;
    @Shadow
    private Vec3 position;
    @Shadow
    private float eyeHeight;
    @Shadow
    private float eyeHeightOld;
    @Shadow
    private Entity entity;
    @Shadow
    @Final
    private EnvironmentAttributeProbe attributeProbe;
    @Shadow
    private Level level;

    @Shadow
    protected void setPosition(Vec3 position) {
    }

    @Shadow
    protected abstract void setRotation(float yaw, float pitch);

    @Inject(method = "getMaxZoom", at = @At("HEAD"), cancellable = true)
    private void applyCameraTweaksAndFreeLookDistance(
            float originalDistance, CallbackInfoReturnable<Float> callback, @Local(argsOnly = true) LocalFloatRef distanceRef
    ) {
        if (cameraTweaks.isClipEnabled()) {
            float cameraDistance = cameraTweaks.getCameraDistance();
            if (freelook.isScrollEnabled()) {
                cameraDistance += freelook.getCameraDistanceOffset();
                cameraDistance = Mth.clamp(cameraDistance, 1.0F, 20.0F);
            }
            callback.setReturnValue(cameraDistance);
            return;
        }
        if (cameraTweaks.isToggled()) {
            distanceRef.set(cameraTweaks.getCameraDistance());
        }
        if (freelook.isScrollEnabled()) {
            distanceRef.set(Mth.clamp(distanceRef.get() + freelook.getCameraDistanceOffset(), 1.0F, 20.0F));
        }
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void applyLegacySneakingCamera(CallbackInfo callback) {
        if (!noRenderModule.isToggled() || !noRenderModule.newSneakingSetting.getValue() || this.entity == null) {
            return;
        }
        callback.cancel();
        this.eyeHeightOld = this.eyeHeight;
        if (this.entity instanceof Player cameraPlayer) {
            if (cameraPlayer.hasPose(Pose.CROUCHING)) {
                this.eyeHeight = 1.54F;
            } else if (this.eyeHeight < 1.62F && cameraPlayer.hasPose(Pose.STANDING)) {
                float heightDifference = 1.62F - this.eyeHeight;
                heightDifference *= 0.4F;
                this.eyeHeight = 1.62F - heightDifference;
            } else {
                this.eyeHeight = this.eyeHeight + (this.entity.getEyeHeight() - this.eyeHeight) * 0.5F;
            }
        }
        this.attributeProbe.tick(this.level, this.position);
    }

    @Inject(method = "move", at = @At("HEAD"), cancellable = true)
    private void applySmoothCameraTweaksMove(float forward, float vertical, float sideways, CallbackInfo callback) {
        if (forward != 0.0F && cameraTweaks.isToggled() && cameraTweaks.smoothTransitionSetting.getValue()) {
            double offsetX = (double) this.forwards.x() * forward + (double) this.up.x() * vertical + (double) this.left.x() * sideways;
            double offsetY = (double) this.forwards.y() * forward + (double) this.up.y() * vertical + (double) this.left.y() * sideways;
            double offsetZ = (double) this.forwards.z() * forward + (double) this.up.z() * vertical + (double) this.left.z() * sideways;
            float blend = cameraTweaks.clipAnimation.updateAndGet();
            this.setPosition(new Vec3(this.position.x + offsetX * blend, this.position.y + offsetY * blend, this.position.z + offsetZ * blend));
            callback.cancel();
        }
    }

    @ModifyArgs(method = "setup", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setPosition(DDD)V"))
    private void modifySetupPosition(
            Args args, @Local(argsOnly = true) Entity entity, @Local(argsOnly = true) float partialTick) {
        CameraSetupEvent event = new CameraSetupEvent(entity, partialTick, args.<Double>get(0),
                args.<Double>get(1), args.<Double>get(2));
        ClientAccess.eventBus.post(event);
        if (event.isCancelled()) {
            args.set(0, event.getPosition().x);
            args.set(1, event.getPosition().y);
            args.set(2, event.getPosition().z);
        }
    }

    @ModifyArgs(method = "setup", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setRotation(FF)V"))
    private void applyCameraSetupRotations(Args arguments) {
        if (elytrafly.isToggled() && elytrafly.modeSetting.getValue() == ElytraFlyModule.ModeChoice.BOUNCE
                && elytrafly.pitchLockSetting.getValue() && !elytrafly.silentSetting.getValue()) {
            arguments.set(1, elytrafly.pitchSetting.getValue());
        }
        float partialTick = RenderUtils.getPartialTick();
        if (freecam.isToggled()) {
            arguments.set(0, (float) freecam.getInterpolatedYaw(partialTick));
            arguments.set(1, (float) freecam.getInterpolatedPitch(partialTick));
        }
    }

    @Inject(method = "setup", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setRotation(FF)V", ordinal = 1, shift = Shift.AFTER))
    public void applyFreeLookRotation(
            Level level, Entity cameraEntity, boolean detached, boolean mirrored, float partialTick, CallbackInfo callback
    ) {
        if (!freecam.isToggled() && freelook.isToggled() && cameraEntity instanceof EntityMotionAccess motionAccess) {
            this.setRotation(motionAccess.getCameraYaw(), motionAccess.getCameraPitch());
        }
    }
}