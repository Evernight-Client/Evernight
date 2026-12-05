package evernight.client.integrations.baritone;

import net.minecraft.client.multiplayer.ClientLevel;

/**
 * Selects the nether pathfinder backend for the entity path control.
 *
 * <p>The native library is preferred when the installed Baritone embeds it, because that is the
 * long-standing, fully featured backend. Newer Baritone builds no longer embed it; there the stable
 * {@code IElytraProcess} API is used instead, which reaches whichever pathfinder that build ships.
 */
public final class EntityPathContexts {
    private static final boolean NATIVE_PATHFINDER_PRESENT =
            isClassPresent("dev.babbaj.pathfinder.NetherPathfinder") && isClassPresent("dev.babbaj.pathfinder.Octree");
    private static final boolean SUPPORTED = NATIVE_PATHFINDER_PRESENT
            ? isNativeSupported() : BaritoneBridge.isBaritoneLoaded();

    private EntityPathContexts() {
    }

    public static boolean isSupported() {
        return SUPPORTED;
    }

    public static EntityPathContext create(ClientLevel level, int height) {
        if (NATIVE_PATHFINDER_PRESENT) {
            return new NativeEntityPathContext(level, height);
        }
        return new ElytraEntityPathContext(level, height);
    }

    private static boolean isNativeSupported() {
        try {
            return NativeEntityPathContext.isSystemSupported();
        } catch (Throwable failure) {
            return false;
        }
    }

    private static boolean isClassPresent(String className) {
        try {
            Class.forName(className, false, EntityPathContexts.class.getClassLoader());
            return true;
        } catch (Throwable failure) {
            return false;
        }
    }
}
