package evernight.client.integrations.baritone;

import baritone.api.event.events.BlockChangeEvent;
import baritone.api.utils.BetterBlockPos;
import dev.babbaj.pathfinder.NetherPathfinder;
import dev.babbaj.pathfinder.Octree;
import dev.babbaj.pathfinder.PathSegment;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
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
 * Pathfinder used when the installed Baritone embeds the native {@code dev.babbaj.pathfinder}.
 *
 * <p>The world is packed chunk by chunk into the native context, and block changes and chunk loads are
 * forwarded from Baritone's events so a calculation always sees the current world.
 */
final class NativeEntityPathContext implements EntityPathContext {
    private final ClientLevel level;
    private final int height;
    private final int minY;
    private final long pointer;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Evernight entity pathfinder");
        thread.setDaemon(true);
        return thread;
    });
    private long lastCullMillis = System.currentTimeMillis();
    private boolean closed;

    NativeEntityPathContext(ClientLevel level, int height) {
        this.level = level;
        this.height = height;
        this.minY = level.getMinY();
        long created;
        try {
            created = NetherPathfinder.newContext(0L, null, NetherPathfinder.DIMENSION_NETHER, this.height, false);
        } catch (Throwable failure) {
            created = 0L;
        }
        this.pointer = created;
    }

    // shortcut: the bundled Baritone uses the Nether-only native API, adapt this boundary when its distribution changes.
    static boolean isSystemSupported() {
        try {
            return NetherPathfinder.isThisSystemSupported();
        } catch (Throwable failure) {
            return false;
        }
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
        return this.pointer != 0L;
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
                boolean solid = !change.second().isAir();
                this.setBlock(position, solid);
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
                    NetherPathfinder.cullFarChunks(this.pointer, center.x, center.z, 5000);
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
                path = NetherPathfinder.pathFind(this.pointer, from.getX(), fromY, from.getZ(), to.getX(), toY, to.getZ(), true, false, 10000, true, 8.0D);
            } catch (Throwable failure) {
                return null;
            }
            if (path == null) {
                return null;
            }
            List<BlockPos> positions = new ArrayList<>(path.packed.length);
            for (long packed : path.packed) {
                BetterBlockPos position = BetterBlockPos.deserializeFromLong(packed);
                positions.add(new BlockPos(position.getX(), position.getY() + this.minY, position.getZ()));
            }
            return EntityPathContext.buildRoute(positions, path.finished);
        }, this.executor).exceptionally(failure -> null);
    }

    @Override
    public void tick() {
    }

    @Override
    public void cancel() {
        if (this.isValid()) {
            try {
                NetherPathfinder.cancel(this.pointer);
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
            if (this.isValid()) {
                try {
                    NetherPathfinder.freeContext(this.pointer);
                } catch (Throwable failure) {
                }
            }
        });
        this.executor.shutdown();
    }

    private void setBlock(BlockPos position, boolean solid) {
        int y = position.getY() - this.minY;
        if (y >= 0 && y < 128) {
            try {
                long chunk = NetherPathfinder.getChunk(this.pointer, position.getX() >> 4, position.getZ() >> 4);
                if (chunk != 0L) {
                    Octree.setBlock(chunk, position.getX() & 15, y, position.getZ() & 15, solid);
                }
            } catch (Throwable failure) {
            }
        }
    }

    private void packChunk(LevelChunk chunk) {
        try {
            long nativeChunk = NetherPathfinder.getChunk(this.pointer, chunk.getPos().x, chunk.getPos().z);
            if (nativeChunk == 0L) {
                nativeChunk = NetherPathfinder.allocateAndInsertChunk(this.pointer, chunk.getPos().x, chunk.getPos().z);
            }
            if (nativeChunk == 0L) {
                return;
            }
            LevelChunkSection[] sections = chunk.getSections();
            for (int section = 0; section < Math.min(sections.length, 128 >> 4); section++) {
                LevelChunkSection blocks = sections[section];
                if (blocks == null || blocks.hasOnlyAir()) {
                    continue;
                }
                int sectionY = section << 4;
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            if (!blocks.getBlockState(x, y, z).isAir()) {
                                Octree.setBlock(nativeChunk, x, sectionY + y, z, true);
                                if (EntityPathContext.isHazard(blocks.getBlockState(x, y, z))) {
                                    for (int above = 1; above <= 2 && sectionY + y + above < 128; above++) {
                                        Octree.setBlock(nativeChunk, x, sectionY + y + above, z, true);
                                    }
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
