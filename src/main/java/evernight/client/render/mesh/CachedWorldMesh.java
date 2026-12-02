package evernight.client.render.mesh;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat.Mode;
import evernight.client.render.util.RenderUtils;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.util.ARGB;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

/**
 * A vertex buffer for world-space geometry that only changes when the world does.
 *
 * <p>{@link MeshBuffer} is refilled from scratch every frame: vertices are written relative to the
 * camera, so a single step invalidates the whole batch, and every box costs one matrix transform
 * and a dozen vertex writes per frame even when nothing changed. For geometry that is identical
 * from frame to frame - block search results, dug tunnels - that is the bulk of the cost.
 *
 * <p>This buffer stores its vertices relative to a fixed world origin and applies the transform at
 * draw time instead: {@code pose * translate(origin - camera)} is pushed onto the model view stack,
 * exactly composing with the camera-relative vertex convention the world pass uses. The cached
 * bytes stay valid while the player walks and turns, so a frame only copies them back into the
 * streaming upload buffer for {@link RenderType} to draw.
 *
 * <p>Vanilla's {@code RenderType#draw(MeshData)} closes the mesh it is handed, which frees the
 * bytes inside the {@link ByteBufferBuilder} that produced them. A built {@link MeshData} can
 * therefore not be reused across frames; the vertex bytes and their {@link MeshData.DrawState} are
 * cached here and a fresh mesh is wrapped around them per frame instead.
 *
 * <p>Geometry is anchored to the origin passed to {@link #begin(Vec3)}; vertices are single
 * precision, so callers should rebuild once the camera has wandered too far from it. Use
 * {@link #needsRebuild(Vec3, double)} for that check.
 */
public final class CachedWorldMesh {
    /**
     * Identity pose for {@link VertexGeometry}; the layer vertices are already in anchor space, so
     * the normal and position transforms must be no-ops.
     */
    private static final PoseStack IDENTITY = new PoseStack();
    private static final int UPLOAD_BUFFER_SIZE = 524288;

    private final Layer fill = new Layer(Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
    private final Layer outline = new Layer(Mode.LINES, DefaultVertexFormat.POSITION_COLOR_NORMAL_LINE_WIDTH);
    private Vec3 origin = Vec3.ZERO;
    private boolean building;

    /**
     * Lives in {@code evernight.client.render.mesh} like its siblings; instances are owned by the
     * module that draws with them.
     */
    public CachedWorldMesh() {
    }

    /**
     * Starts collecting geometry anchored to {@code origin}, usually the camera position of the
     * frame the rebuild happens in. Anything collected by an earlier {@link #begin(Vec3)} without
     * {@link #end()} is discarded.
     */
    public void begin(Vec3 origin) {
        this.origin = origin;
        this.fill.begin();
        this.outline.begin();
        this.building = true;
    }

    public void fillBox(AABB bounds, int color) {
        if (this.building && ARGB.alpha(color) != 0) {
            double originX = this.origin.x;
            double originY = this.origin.y;
            double originZ = this.origin.z;
            this.fill.appendBox(
                    (float) (bounds.minX - originX), (float) (bounds.minY - originY), (float) (bounds.minZ - originZ),
                    (float) (bounds.maxX - originX), (float) (bounds.maxY - originY), (float) (bounds.maxZ - originZ),
                    color);
        }
    }

    public void outlineBox(AABB bounds, float lineWidth, int color) {
        if (this.building && lineWidth > 0.0F && ARGB.alpha(color) > 0) {
            double originX = this.origin.x;
            double originY = this.origin.y;
            double originZ = this.origin.z;
            this.outline.appendBoxOutline(
                    (float) (bounds.minX - originX), (float) (bounds.minY - originY), (float) (bounds.minZ - originZ),
                    (float) (bounds.maxX - originX), (float) (bounds.maxY - originY), (float) (bounds.maxZ - originZ),
                    lineWidth, color);
        }
    }

    /**
     * Finishes the rebuild and caches the vertex bytes of both layers. An empty or fully transparent
     * batch simply leaves the mesh drawable as nothing.
     */
    public void end() {
        if (this.building) {
            this.building = false;
            this.fill.end();
            this.outline.end();
        }
    }

    /**
     * Whether {@code camera} has moved so far from the anchor that single precision vertices no
     * longer line up. 256 blocks keeps the error under 2e-5 blocks, far below a pixel.
     */
    public boolean needsRebuild(Vec3 camera, double maximumDistanceSquared) {
        return this.building || this.origin.distanceToSqr(camera) > maximumDistanceSquared;
    }

    public Vec3 getOrigin() {
        return this.origin;
    }

    public boolean isEmpty() {
        return this.fill.isEmpty() && this.outline.isEmpty();
    }

    /**
     * Drops the cached geometry but keeps the allocations, for when the owning module is disabled.
     */
    public void clear() {
        this.building = false;
        this.fill.clear();
        this.outline.clear();
    }

    public void draw(Vec3 camera, RenderType fillRenderType, RenderType lineRenderType) {
        if (this.isEmpty()) {
            return;
        }
        Matrix4f transform = new Matrix4f();
        RenderUtils.applyCameraRotation(transform);
        transform.translate(
                (float) (this.origin.x - camera.x),
                (float) (this.origin.y - camera.y),
                (float) (this.origin.z - camera.z));
        Matrix4fStack modelView = RenderSystem.getModelViewStack();
        modelView.pushMatrix();
        modelView.mul(transform);
        try {
            this.fill.draw(fillRenderType);
            this.outline.draw(lineRenderType);
        } finally {
            modelView.popMatrix();
        }
    }

    /**
     * One vertex format drawn as a single mesh: the built bytes live in native memory and are copied
     * into the upload buffer once per frame, so no vertex is ever written twice.
     */
    private static final class Layer {
        private final Mode mode;
        private final VertexFormat format;
        private final ByteBufferBuilder uploadBuffer = new ByteBufferBuilder(UPLOAD_BUFFER_SIZE);
        private BufferBuilder writer;
        private long cachedPointer;
        private long cachedCapacity;
        private long cachedSize;
        private MeshData.DrawState drawState;

        private Layer(Mode mode, VertexFormat format) {
            this.mode = mode;
            this.format = format;
        }

        private void begin() {
            this.discardAbandonedBuild();
            this.writer = new BufferBuilder(this.uploadBuffer, this.mode, this.format);
            this.drawState = null;
            this.cachedSize = 0L;
        }

        private boolean isEmpty() {
            return this.drawState == null;
        }

        private void clear() {
            this.discardAbandonedBuild();
            this.drawState = null;
            this.cachedSize = 0L;
        }

        /**
         * Drops the vertices of a build that was started but never finished. Building and closing the
         * mesh is what releases the slice it occupies in the upload buffer, so the next frame's mesh
         * does not inherit the abandoned vertices.
         */
        private void discardAbandonedBuild() {
            BufferBuilder buffer = this.writer;
            this.writer = null;
            if (buffer == null) {
                return;
            }
            MeshData abandoned = buffer.build();
            if (abandoned != null) {
                abandoned.close();
            }
        }

        private void end() {
            BufferBuilder buffer = this.writer;
            this.writer = null;
            if (buffer == null) {
                return;
            }
            MeshData mesh = buffer.build();
            if (mesh == null) {
                this.drawState = null;
                this.cachedSize = 0L;
                return;
            }
            try {
                ByteBuffer vertices = mesh.vertexBuffer();
                int size = vertices.remaining();
                this.ensureCapacity(size);
                MemoryUtil.memCopy(MemoryUtil.memAddress(vertices), this.cachedPointer, size);
                this.cachedSize = size;
                this.drawState = mesh.drawState();
            } finally {
                // Frees the slice inside the upload buffer so the next frame starts from offset zero.
                mesh.close();
            }
        }

        private void draw(RenderType renderType) {
            if (this.drawState == null || this.cachedSize == 0L) {
                return;
            }
            long destination = this.uploadBuffer.reserve((int) this.cachedSize);
            MemoryUtil.memCopy(this.cachedPointer, destination, this.cachedSize);
            ByteBufferBuilder.Result result = this.uploadBuffer.build();
            if (result != null) {
                renderType.draw(new MeshData(result, this.drawState));
            }
        }

        private void appendBox(float minX, float minY, float minZ, float maxX, float maxY, float maxZ, int color) {
            BufferBuilder vertices = this.writer;
            vertices.addVertex(minX, minY, minZ).setColor(color);
            vertices.addVertex(maxX, minY, minZ).setColor(color);
            vertices.addVertex(maxX, minY, maxZ).setColor(color);
            vertices.addVertex(minX, minY, maxZ).setColor(color);
            vertices.addVertex(minX, maxY, minZ).setColor(color);
            vertices.addVertex(maxX, maxY, minZ).setColor(color);
            vertices.addVertex(maxX, maxY, maxZ).setColor(color);
            vertices.addVertex(minX, maxY, maxZ).setColor(color);
            vertices.addVertex(minX, minY, minZ).setColor(color);
            vertices.addVertex(minX, maxY, minZ).setColor(color);
            vertices.addVertex(maxX, maxY, minZ).setColor(color);
            vertices.addVertex(maxX, minY, minZ).setColor(color);
            vertices.addVertex(maxX, minY, minZ).setColor(color);
            vertices.addVertex(maxX, maxY, minZ).setColor(color);
            vertices.addVertex(maxX, maxY, maxZ).setColor(color);
            vertices.addVertex(maxX, minY, maxZ).setColor(color);
            vertices.addVertex(minX, minY, maxZ).setColor(color);
            vertices.addVertex(maxX, minY, maxZ).setColor(color);
            vertices.addVertex(maxX, maxY, maxZ).setColor(color);
            vertices.addVertex(minX, maxY, maxZ).setColor(color);
            vertices.addVertex(minX, minY, minZ).setColor(color);
            vertices.addVertex(minX, minY, maxZ).setColor(color);
            vertices.addVertex(minX, maxY, maxZ).setColor(color);
            vertices.addVertex(minX, maxY, minZ).setColor(color);
        }

        private void appendBoxOutline(
                float minX, float minY, float minZ, float maxX, float maxY, float maxZ, float lineWidth, int color) {
            BufferBuilder vertices = this.writer;
            VertexGeometry.appendLine(vertices, IDENTITY.last(), minX, minY, minZ, maxX, minY, minZ, lineWidth, color);
            VertexGeometry.appendLine(vertices, IDENTITY.last(), minX, minY, minZ, minX, minY, maxZ, lineWidth, color);
            VertexGeometry.appendLine(vertices, IDENTITY.last(), minX, minY, maxZ, maxX, minY, maxZ, lineWidth, color);
            VertexGeometry.appendLine(vertices, IDENTITY.last(), maxX, minY, maxZ, maxX, minY, minZ, lineWidth, color);
            if (Math.abs(maxY - minY) < 0.001F) {
                return;
            }
            VertexGeometry.appendLine(vertices, IDENTITY.last(), minX, minY, minZ, minX, maxY, minZ, lineWidth, color);
            VertexGeometry.appendLine(vertices, IDENTITY.last(), maxX, minY, minZ, maxX, maxY, minZ, lineWidth, color);
            VertexGeometry.appendLine(vertices, IDENTITY.last(), minX, minY, maxZ, minX, maxY, maxZ, lineWidth, color);
            VertexGeometry.appendLine(vertices, IDENTITY.last(), maxX, minY, maxZ, maxX, maxY, maxZ, lineWidth, color);
            VertexGeometry.appendLine(vertices, IDENTITY.last(), minX, maxY, minZ, maxX, maxY, minZ, lineWidth, color);
            VertexGeometry.appendLine(vertices, IDENTITY.last(), minX, maxY, minZ, minX, maxY, maxZ, lineWidth, color);
            VertexGeometry.appendLine(vertices, IDENTITY.last(), minX, maxY, maxZ, maxX, maxY, maxZ, lineWidth, color);
            VertexGeometry.appendLine(vertices, IDENTITY.last(), maxX, maxY, maxZ, maxX, maxY, minZ, lineWidth, color);
        }

        private void ensureCapacity(int size) {
            if (size <= this.cachedCapacity) {
                return;
            }
            long grown = Math.max(size, this.cachedCapacity * 2L);
            this.cachedPointer = this.cachedPointer == 0L
                    ? MemoryUtil.nmemAlloc(grown)
                    : MemoryUtil.nmemRealloc(this.cachedPointer, grown);
            this.cachedCapacity = grown;
        }
    }
}
