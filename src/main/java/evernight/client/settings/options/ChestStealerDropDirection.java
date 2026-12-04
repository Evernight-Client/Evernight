package evernight.client.settings.options;

import evernight.client.settings.core.NamedEntry;
import net.minecraft.util.Mth;

/**
 * Drop directions for {@code ChestStealer}: the yaw offset is added to the player's current yaw,
 * horizontal directions use a level pitch and vertical ones point straight up or down.
 * {@link #FRONT} and {@link #BACK} keep the player's current pitch, so {@link #FRONT} is identical
 * to vanilla behaviour.
 */
public enum ChestStealerDropDirection implements NamedEntry {
    UP("Up", 0.0F, -90.0F),
    DOWN("Down", 0.0F, 90.0F),
    LEFT("Left", -90.0F, 0.0F),
    RIGHT("Right", 90.0F, 0.0F),
    FRONT("Front", 0.0F, null),
    BACK("Back", 180.0F, null);

    private final String displayName;
    private final float yawOffset;
    private final Float pitch;

    ChestStealerDropDirection(String displayName, float yawOffset, Float pitch) {
        this.displayName = displayName;
        this.yawOffset = yawOffset;
        this.pitch = pitch;
    }

    /**
     * @return the server-side rotation {@code {yaw, pitch}} that makes a dropped item fly towards
     *         this direction, derived from the player's current rotation
     */
    public float[] getAngles(float playerYaw, float playerPitch) {
        float yaw = Mth.wrapDegrees(playerYaw + this.yawOffset);
        float pitch = this.pitch != null ? this.pitch : playerPitch;
        return new float[]{yaw, pitch};
    }

    @Override
    public String getName() {
        return this.displayName;
    }
}
