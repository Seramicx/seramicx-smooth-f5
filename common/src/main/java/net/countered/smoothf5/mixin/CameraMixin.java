package net.countered.smoothf5.mixin;

import net.countered.smoothf5.SmoothF5ConfigState;
import net.minecraft.client.Camera;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
public class CameraMixin {

    @Unique private Vec3  smooth_f5$posLag       = Vec3.ZERO;
    @Unique private Vec3  smooth_f5$startOffset  = Vec3.ZERO;
    @Unique private float smooth_f5$orbitYawLag  = Float.NaN;
    @Unique private float smooth_f5$yawLag       = 0F;
    @Unique private float smooth_f5$pitchLag     = 0F;
    @Unique private long  smooth_f5$transitionStartMs = 0L;
    @Unique private boolean smooth_f5$inTransition    = false;

    @Unique private Vec3  smooth_f5$lastFrameRendered      = Vec3.ZERO;
    @Unique private float smooth_f5$lastFrameRenderedYaw   = 0F;
    @Unique private float smooth_f5$lastFrameRenderedPitch = 0F;

    @Unique private boolean smooth_f5$wasDetached = false;
    @Unique private boolean smooth_f5$wasMirrored = false;
    @Unique private boolean smooth_f5$initialized = false;

    @Inject(method = "setup", at = @At("TAIL"))
    private void onSetup(BlockGetter level, Entity entity, boolean detached,
                         boolean thirdPersonReverse, float partialTick,
                         CallbackInfo ci) {
        Camera self = (Camera) (Object) this;
        CameraAccessor acc = (CameraAccessor) self;

        Vec3  targetPos   = acc.getPosition();
        float targetYaw   = acc.getYRot();
        float targetPitch = acc.getXRot();

        if (!smooth_f5$initialized) {
            smooth_f5$initialized = true;
            smooth_f5$wasDetached = detached;
            smooth_f5$wasMirrored = thirdPersonReverse;
            smooth_f5$lastFrameRendered      = targetPos;
            smooth_f5$lastFrameRenderedYaw   = targetYaw;
            smooth_f5$lastFrameRenderedPitch = targetPitch;
            return;
        }

        if (smooth_f5$wasDetached != detached
         || smooth_f5$wasMirrored != thirdPersonReverse) {
            smooth_f5$posLag   = smooth_f5$lastFrameRendered.subtract(targetPos);
            smooth_f5$startOffset = smooth_f5$lastFrameRendered.subtract(entity.getEyePosition(partialTick));
            smooth_f5$yawLag   = Mth.wrapDegrees(smooth_f5$lastFrameRenderedYaw - targetYaw);
            smooth_f5$pitchLag = smooth_f5$lastFrameRenderedPitch - targetPitch;
            smooth_f5$transitionStartMs = System.currentTimeMillis();
            smooth_f5$inTransition = true;
        }
        smooth_f5$wasDetached = detached;
        smooth_f5$wasMirrored = thirdPersonReverse;

        if (!smooth_f5$inTransition) {
            smooth_f5$lastFrameRendered      = targetPos;
            smooth_f5$lastFrameRenderedYaw   = targetYaw;
            smooth_f5$lastFrameRenderedPitch = targetPitch;
            return;
        }

        long durationMs = Math.max(1L, SmoothF5ConfigState.transitionDurationMs);
        long elapsed = System.currentTimeMillis() - smooth_f5$transitionStartMs;

        if (elapsed >= durationMs) {
            smooth_f5$inTransition = false;
            smooth_f5$posLag   = Vec3.ZERO;
            smooth_f5$yawLag   = 0F;
            smooth_f5$pitchLag = 0F;
            smooth_f5$lastFrameRendered      = targetPos;
            smooth_f5$lastFrameRenderedYaw   = targetYaw;
            smooth_f5$lastFrameRenderedPitch = targetPitch;
            return;
        }

        float t = (float) elapsed / (float) durationMs;
        float invT = 1F - t;
        float lagFactor = invT * invT * invT;

        Vec3  finalPos   = smooth_f5$orbit(level, entity, partialTick, targetPos, lagFactor);
        float yawLag = Float.isNaN(smooth_f5$orbitYawLag) ? smooth_f5$yawLag : smooth_f5$orbitYawLag;
        float finalYaw   = targetYaw   + yawLag         * lagFactor;
        float finalPitch = targetPitch + smooth_f5$pitchLag * lagFactor;

        acc.callSetPosition(finalPos);
        acc.callSetRotation(finalYaw, finalPitch);

        smooth_f5$lastFrameRendered      = finalPos;
        smooth_f5$lastFrameRenderedYaw   = finalYaw;
        smooth_f5$lastFrameRenderedPitch = finalPitch;
    }

    // Ease around the player instead of in a straight line, which ran the camera through the head on back-to-front
    @Unique
    private Vec3 smooth_f5$orbit(BlockGetter level, Entity entity, float partialTick, Vec3 targetPos, float lag) {
        Vec3 eye = entity.getEyePosition(partialTick);
        Vec3 to = targetPos.subtract(eye);
        Vec3 from = smooth_f5$startOffset;
        double lenTo = to.length();
        double lenFrom = from.length();
        if (lenTo < 0.05 || lenFrom < 0.05) {
            smooth_f5$orbitYawLag = Float.NaN;
            return targetPos.add(smooth_f5$posLag.scale(lag));
        }
        double yawTo = Math.atan2(to.x, to.z);
        double yawFrom = Math.atan2(from.x, from.z);
        double dYaw = Mth.wrapDegrees(Math.toDegrees(yawFrom - yawTo));
        // camera yaw turns the opposite way to the offset angle, so a 180 flip has to take the same side
        smooth_f5$orbitYawLag = (float) -dYaw;
        double yaw = yawTo + Math.toRadians(dYaw) * lag;
        double elevTo = Math.asin(Mth.clamp(to.y / lenTo, -1.0, 1.0));
        double elevFrom = Math.asin(Mth.clamp(from.y / lenFrom, -1.0, 1.0));
        double elev = elevTo + (elevFrom - elevTo) * lag;
        double len = lenTo + (lenFrom - lenTo) * lag;
        Vec3 pos = eye.add(len * Math.cos(elev) * Math.sin(yaw), len * Math.sin(elev), len * Math.cos(elev) * Math.cos(yaw));
        BlockHitResult hit = level.clip(new ClipContext(eye, pos, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, entity));
        if (hit.getType() != HitResult.Type.MISS) {
            double d = hit.getLocation().distanceTo(eye);
            pos = eye.add(pos.subtract(eye).normalize().scale(Math.max(0.0, d - 0.2)));
        }
        return pos;
    }
}
