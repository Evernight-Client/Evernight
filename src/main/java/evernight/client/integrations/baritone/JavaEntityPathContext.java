package evernight.client.integrations.baritone;

import baritone.api.event.events.BlockChangeEvent;
import baritone.process.elytra.pathfinder.Chunk;
import baritone.process.elytra.pathfinder.NetherPathfinder;
import baritone.process.elytra.pathfinder.PathSegment;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.lang.ref.SoftReference;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Pathfinder used when the installed Baritone no longer embeds the native {@code dev.babbaj.pathfinder}.
 *
 * <p>Newer Baritone builds ship a pure Java port of the same nether pathfinder under
 * {@code baritone.process.elytra.pathfinder}. It is an internal package rather than a stable API, but
 * it keeps the native library's API and semantics (chunk packing, block updates, ignored blocks, the
 * finished flag), so the entity path control keeps every capability it had with the native backend.
 * The class is only loaded when {@link EntityPathContexts} finds the port on the classpath, and every
 * call is wrapped so a distribution that reshapes the port degrades to "unsupported" instead of
 * failing hard.
 */
final class JavaEntityPathContext implements EntityPathContext {
    private final ClientLevel level;
    private final int height;
    private final int minY;
    private final NetherPathfinder context;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Evernight entity pathfinder");
        thread.setDaemon(true);
        return thread;
    });
    private long lastCullMillis = System.currentTimeMillis();
    private boolean closed;

    JavaEntityPathContext(ClientLevel level, int height) {
        this.level = level;
        this.height = height;
        this.minY = level.getMinY();
        NetherPathfinder created;
        try {
            created = new NetherPathfinder(0L, null, NetherPathfinder.Dimension.NETHER, height);
        } catch (Throwable failure) {
            created = null;
        }
        this.context = created;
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
        return this.context != null;
    }

    @Override
    public void loadChunks(ChunkPos center) {
        for (int x = center.x - 40; x <= center.x + 40; x++) {
            for (int z = center.z - 40; z <= center.z + 40; z++) {
                this.loadChunk(x, z);
            }
        }
    }

    @Override
    public void loadChunk(int x, int z) {
        LevelChunk chunk = this.level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
        if (chunk != null) {
            SoftReference<LevelChunk> reference = new SoftReference<>(chunk);
            this.executor.execute(() -> {
                LevelChunk loaded = reference.get();
                if (loaded != null) {
                    this.packChunk(loaded);
                }
            });
        }
    }

    @Override
    public void onBlockChange(BlockChangeEvent event) {
        var changes = event.getBlocks();
        this.executor.execute(() -> {
            for (var change : changes) {
                BlockPos position = change.first();
                this.setBlock(position, !change.second().isAir());
                if (EntityPathContext.isHazard(change.second())) {
                    for (int y = 1; y <= 2; y++) {
                        this.setBlock(position.above(y), true);
                    }
                }
            }
        });
    }

    @Override
    public void markBlocked(BlockPos center, int radius) {
        this.executor.execute(() -> {
            for (BlockPos position : BlockPos.betweenClosed(center.offset(-radius, -radius, -radius), center.offset(radius, radius, radius))) {
                this.setBlock(position, true);
            }
        });
    }

    @Override
    public void cullChunks(ChunkPos center) {
        if (System.currentTimeMillis() - this.lastCullMillis >= 180000L) {
            this.lastCullMillis = System.currentTimeMillis();
            this.executor.execute(() -> {
                try {
                    this.context.cullFarChunks(center.x, center.z, 5000);
                } catch (Throwable failure) {
                }
            });
        }
    }

    @Override
    public CompletableFuture<EntityPathContext.Route> findPath(BlockPos from, BlockPos to) {
        int fromY = Mth.clamp(from.getY() - this.minY, 0, this.height - 1);
        int toY = Mth.clamp(to.getY() - this.minY, 0, this.height - 1);
        return CompletableFuture.supplyAsync(() -> {
            PathSegment path;
            try {
                path = this.context.pathFind(from.getX(), fromY, from.getZ(), to.getX(), toY, to.getZ(), true, false, 10000, true, 8.0D);
            } catch (Throwable failure) {
                return null;
            }
            if (path == null) {
                return null;
            }
            List<BlockPos> positions = new ArrayList<>(path.blocks.size());
            for (BlockPos position : path.blocks) {
                positions.add(new BlockPos(position.getX(), position.getY() + this.minY, position.getZ()));
            }
            return EntityPathContext.buildRoute(positions, path.finished);
        }, this.executor).exceptionally(failure -> null);
    }

    @Override
    public void cancel() {
        if (this.context != null) {
            try {
                this.context.cancel();
            } catch (Throwable failure) {
            }
        }
    }

    @Override
    public void close() {
        if (this.closed) {
            return;
        }
        this.closed = true;
        this.cancel();
        this.executor.execute(() -> {
            if (this.context != null) {
                try {
                    this.context.close();
                } catch (Throwable failure) {
                }
            }
        });
        this.executor.shutdown();
    }

    private void setBlock(BlockPos position, boolean solid) {
        int y = position.getY() - this.minY;
        if (y >= 0 && y < this.height) {
            try {
                Chunk chunk = this.context.getChunk(position.getX() >> 4, position.getZ() >> 4);
                if (chunk != null) {
                    chunk.setBlock(position.getX() & 15, y, position.getZ() & 15, solid);
                }
            } catch (Throwable failure) {
            }
        }
    }

    private void packChunk(LevelChunk chunk) {
        try {
            Chunk packedChunk = this.context.getChunk(chunk.getPos().x, chunk.getPos().z);
            if (packedChunk == null) {
                packedChunk = this.context.allocateAndInsertChunk(chunk.getPos().x, chunk.getPos().z);
            }
            if (packedChunk == null) {
                return;
            }
            LevelChunkSection[] sections = chunk.getSections();
            for (int section = 0; section < Math.min(sections.length, this.height >> 4); section++) {
                LevelChunkSection blocks = sections[section];
                if (blocks == null || blocks.hasOnlyAir()) {
                    continue;
                }
                int sectionY = section << 4;
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            BlockState state = blocks.getBlockState(x, y, z);
                            if (state.isAir()) {
                                continue;
                            }
                            packedChunk.setBlock(x, sectionY + y, z, true);
                            if (EntityPathContext.isHazard(state)) {
                                for (int above = 1; above <= 2 && sectionY + y + above < this.height; above++) {
                                    packedChunk.setBlock(x, sectionY + y + above, z, true);
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable failure) {
        }
    }
}
