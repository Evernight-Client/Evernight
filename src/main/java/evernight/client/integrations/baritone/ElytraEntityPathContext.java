package evernight.client.integrations.baritone;

import baritone.api.BaritoneAPI;
import baritone.api.Settings;
import baritone.api.event.events.BlockChangeEvent;
import baritone.api.process.IElytraProcess;
import baritone.api.utils.BetterBlockPos;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Pathfinder used when the installed Baritone no longer embeds {@code dev.babbaj.pathfinder}.
 *
 * <p>Newer builds carry their own pathfinder and only expose it through the stable
 * {@link IElytraProcess} API: {@link IElytraProcess#pathTo(BlockPos)} starts a calculation and
 * {@link IElytraProcess#getPath()} returns the result. The route is therefore requested from Baritone
 * itself, which transparently uses either the old native backend or the new Java one depending on the
 * installed distribution.
 *
 * <p>Requesting a path also starts Baritone's elytra process, so the process is released again as soon
 * as the path arrives (or the request fails); its own state machine must never keep control while the
 * entity path control drives the vehicle.
 */
final class ElytraEntityPathContext implements EntityPathContext {
    /**
     * Baritone's pathfinder gives up after ten seconds; wait a little longer before treating the
     * request as failed, otherwise a slow calculation is retried while it is still running.
     */
    private static final int REQUEST_TIMEOUT_TICKS = 220;

    private final ClientLevel level;
    private final int height;
    private CompletableFuture<EntityPathContext.Route> request;
    private IElytraProcess process;
    private int requestTicks;
    private boolean closed;

    ElytraEntityPathContext(ClientLevel level, int height) {
        this.level = level;
        this.height = height;
    }

    @Override
    public ClientLevel level() {
        return this.level;
    }

    @Override
    public int height() {
        return this.height;
    }

    @Override
    public boolean isValid() {
        return !this.closed;
    }

    @Override
    public void loadChunks(ChunkPos center) {
        // Baritone packs the chunks around the player itself when the request starts.
    }

    @Override
    public void loadChunk(int chunkX, int chunkZ) {
        // Baritone tracks chunk loads through its own event listener.
    }

    @Override
    public void cullChunks(ChunkPos center) {
        // Baritone culls its own cache.
    }

    @Override
    public void onBlockChange(BlockChangeEvent event) {
        // Baritone tracks block changes through its own event listener.
    }

    @Override
    public void markBlocked(BlockPos center, int radius) {
        // The stable API has no way to write into the pathfinder's world model.
    }

    @Override
    public CompletableFuture<EntityPathContext.Route> findPath(BlockPos from, BlockPos to) {
        this.cancel();
        if (this.closed) {
            return CompletableFuture.completedFuture(null);
        }
        IElytraProcess elytra;
        try {
            elytra = BaritoneAPI.getProvider().getPrimaryBaritone().getElytraProcess();
        } catch (Throwable failure) {
            return CompletableFuture.completedFuture(null);
        }
        if (elytra == null) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<EntityPathContext.Route> future = new CompletableFuture<>();
        this.process = elytra;
        this.request = future;
        this.requestTicks = 0;
        Settings settings = BaritoneAPI.getSettings();
        // The elytra process skips the calculation while airborne unless auto jump is off, and a
        // partial path would stop at unloaded chunks; both settings apply for this request only.
        boolean autoJump = settings.elytraAutoJump.value;
        boolean predictTerrain = settings.elytraPredictTerrain.value;
        boolean allowTightSpaces = settings.elytraAllowTightSpaces.value;
        settings.elytraAutoJump.value = false;
        settings.elytraPredictTerrain.value = true;
        settings.elytraAllowTightSpaces.value = false;
        try {
            elytra.pathTo(this.clampDestination(to));
        } catch (Throwable failure) {
            this.cancel();
        } finally {
            settings.elytraAutoJump.value = autoJump;
            settings.elytraPredictTerrain.value = predictTerrain;
            settings.elytraAllowTightSpaces.value = allowTightSpaces;
        }
        return future;
    }

    @Override
    public void tick() {
        if (this.request == null || this.request.isDone()) {
            return;
        }
        if (++this.requestTicks > REQUEST_TIMEOUT_TICKS) {
            this.cancel();
            return;
        }
        List<BetterBlockPos> path;
        try {
            path = this.process == null ? List.of() : this.process.getPath();
        } catch (Throwable failure) {
            this.cancel();
            return;
        }
        if (path == null || path.isEmpty()) {
            return;
        }
        List<BlockPos> positions = new ArrayList<>(path.size());
        for (BetterBlockPos position : path) {
            positions.add(new BlockPos(position.getX(), position.getY(), position.getZ()));
        }
        CompletableFuture<EntityPathContext.Route> completed = this.request;
        this.request = null;
        this.finish();
        // The stable API does not expose the "finished" flag; the route logic follows every returned
        // path and requests a new one once it is used up.
        completed.complete(EntityPathContext.buildRoute(positions, true));
    }

    @Override
    public void cancel() {
        CompletableFuture<EntityPathContext.Route> pending = this.request;
        this.request = null;
        this.finish();
        if (pending != null && !pending.isDone()) {
            pending.complete(null);
        }
    }

    @Override
    public void close() {
        this.closed = true;
        this.cancel();
    }

    /**
     * Stops Baritone's elytra process so it cannot start flying the player while the entity path
     * control is in charge.
     */
    private void finish() {
        IElytraProcess active = this.process;
        this.process = null;
        if (active == null) {
            return;
        }
        try {
            active.onLostControl();
        } catch (Throwable failure) {
        }
    }

    /**
     * The elytra API refuses destinations at or above the nether roof, so keep the requested node
     * inside the band the entity path control can actually reach.
     */
    private BlockPos clampDestination(BlockPos destination) {
        int minY = this.level.getMinY();
        int maxY = Math.max(minY, minY + this.height - 2);
        return new BlockPos(destination.getX(), Mth.clamp(destination.getY(), minY, maxY), destination.getZ());
    }
}
