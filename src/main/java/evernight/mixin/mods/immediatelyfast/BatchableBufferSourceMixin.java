package evernight.mixin.mods.immediatelyfast;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import evernight.client.render.mesh.BufferSourceCleanup;
import it.unimi.dsi.fastutil.objects.ReferenceSet;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.raphimc.immediatelyfast.feature.core.BatchableBufferSource;
import net.raphimc.immediatelyfast.feature.core.ByteBufferBuilderPool;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;

import java.util.Map;
import java.util.Set;

@Pseudo
@Mixin(BatchableBufferSource.class)
public class BatchableBufferSourceMixin implements BufferSourceCleanup {
    @Shadow(remap = false)
    @Final
    protected Map<RenderType, ReferenceSet<BufferBuilder>> dynamicBuffers;
    @Shadow(remap = false)
    @Final
    protected Set<RenderType> activeRenderTypes;

    @Override
    public void evernight$cleanAll() {
        for (RenderType renderType : this.activeRenderTypes) {
            ReferenceSet<BufferBuilder> builders = this.dynamicBuffers.remove(renderType);
            if (builders != null) {
                for (BufferBuilder builder : builders) {
                    MeshData mesh = builder.build();
                    ByteBufferBuilderPool.returnBufferBuilderSafe(builder.buffer);
                    if (mesh != null) {
                        mesh.close();
                    }
                }
                builders.clear();
            }
        }
    }
}