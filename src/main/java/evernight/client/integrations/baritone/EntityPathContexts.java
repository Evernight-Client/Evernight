package evernight.client.integrations.baritone;

import net.minecraft.client.multiplayer.ClientLevel;

/**
 * Selects the nether pathfinder backend for the entity path control.
 *
 * <p>The native library is preferred when the installed Baritone embeds it, because that is the
 * long-standing backend. Newer Baritone builds no longer embed it and ship a pure Java port instead;
 * there {@link JavaEntityPathContext} drives the port directly, which keeps the full native feature
 * set. A build that provides neither is reported as unsupported.
 */
public final class EntityPathContexts {
    private static final boolean NATIVE_PATHFINDER_PRESENT =
            isClassPresent("dev.babbaj.pathfinder.NetherPathfinder") && isClassPresent("dev.babbaj.pathfinder.Octree");
    private static final boolean BUILTIN_PATHFINDER_PRESENT =
            isClassPresent("baritone.process.elytra.pathfinder.NetherPathfinder") && isClassPresent("baritone.process.elytra.pathfinder.Chunk");
    private static final boolean SUPPORTED = NATIVE_PATHFINDER_PRESENT ? isNativeSupported()
            : BUILTIN_PATHFINDER_PRESENT && BaritoneBridge.isBaritoneLoaded();

    private EntityPathContexts() {
    }

    public static boolean isSupported() {
        return SUPPORTED;
    }

    /**
     * @return the backend for the installed Baritone, or {@code null} when neither pathfinder is
     * available
     */
    public static EntityPathContext create(ClientLevel level, int height) {
        if (NATIVE_PATHFINDER_PRESENT) {
            return new NativeEntityPathContext(level, height);
        }
        if (BUILTIN_PATHFINDER_PRESENT) {
            return new JavaEntityPathContext(level, height);
        }
        return null;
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
