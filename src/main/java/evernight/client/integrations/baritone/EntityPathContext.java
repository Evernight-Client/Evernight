package evernight.client.integrations.baritone;

import baritone.api.event.events.BlockChangeEvent;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Nether pathfinder used by the entity path control.
 *
 * <p>Baritone distributions differ in how they ship the nether pathfinder. Older builds and Meteor's
 * fork embed {@code dev.babbaj.pathfinder} inside their own jar, so {@link NativeEntityPathContext}
 * can call it directly. Newer builds dropped that library and carry a built-in Java pathfinder
 * instead; there {@link ElytraEntityPathContext} asks Baritone's stable {@code IElytraProcess} API for
 * a path. {@link EntityPathContexts} picks the backend from the classes actually on the classpath, so
 * neither a mod id nor a Baritone version has to be guessed.
 *
 * <p>Only stable {@code baritone.api} types and Minecraft types are referenced here; the optional
 * native library is isolated in {@link NativeEntityPathContext}, which is never loaded when it is
 * absent.
 */
public interface EntityPathContext {
    ClientLevel level();

    int height();

    /**
     * @return whether the context can calculate paths; a failed native context (unsupported platform
     * or missing library) returns {@code false} and the caller reports it as unsupported
     */
    boolean isValid();

    /**
     * Packs the chunks around the center into the pathfinder. Implementations that rely on Baritone's
     * own chunk tracking ignore this.
     */
    void loadChunks(ChunkPos center);

    void loadChunk(int chunkX, int chunkZ);

    void cullChunks(ChunkPos center);

    void onBlockChange(BlockChangeEvent event);

    /**
     * Marks every block in the radius as solid so the next calculation avoids it. Implementations
     * without a writeable world model ignore this.
     */
    void markBlocked(BlockPos center, int radius);

    /**
     * Starts an asynchronous calculation and completes the future with the route, or with {@code null}
     * when no route could be calculated.
     *
     * @param from absolute start position
     * @param to   absolute destination
     */
    CompletableFuture<Route> findPath(BlockPos from, BlockPos to);

    /**
     * Drives backends whose calculation advances on the client thread. Must be called every tick while
     * a calculation is pending.
     */
    void tick();

    void cancel();

    void close();

    static boolean isHazard(BlockState state) {
        return !state.getFluidState().isEmpty() || state.is(BlockTags.FIRE) || state.is(BlockTags.CAMPFIRES)
                || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.COBWEB) || state.is(Blocks.POWDER_SNOW) || state.is(Blocks.SWEET_BERRY_BUSH);
    }

    /**
     * Builds the route from absolute node positions, dropping the points a search walked back over.
     *
     * <p>The search returns nodes aligned to their size, and the lowest set bit of the coordinates
     * recovers that size, so a node of width {@code n} keeps {@code n} blocks of clearance.
     */
    static Route buildRoute(List<BlockPos> positions, boolean finished) {
        List<Node> nodes = new ArrayList<>(positions.size());
        Map<BlockPos, Integer> visited = new HashMap<>();
        for (BlockPos position : positions) {
            int size = Mth.clamp(2 * Integer.lowestOneBit(position.getX() | position.getY() | position.getZ()), 2, 16);
            Node node = new Node(position, size);
            Integer previous = visited.get(position);
            if (previous != null) {
                while (nodes.size() > previous + 1) {
                    visited.remove(nodes.removeLast().position());
                }
            } else {
                visited.put(position, nodes.size());
                nodes.add(node);
            }
        }
        return new Route(nodes, finished);
    }

    record Node(BlockPos position, int size) {
        public AABB bounds() {
            return AABB.ofSize(Vec3.atLowerCornerOf(this.position), this.size, this.size, this.size);
        }
    }

    record Route(List<Node> nodes, boolean finished) {
    }
}
