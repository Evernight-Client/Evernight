package evernight.mixin.minecraft.gui;

import evernight.client.render.color.TextColorSupplierAccess;
import net.minecraft.network.chat.TextColor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Supplier;

@Mixin(TextColor.class)
public class TextColorMixin implements TextColorSupplierAccess {
    @Unique
    private Supplier<Integer> colorSupplier = null;

    @Inject(method = "getValue", at = @At("HEAD"), cancellable = true)
    private void applySuppliedTextColor(CallbackInfoReturnable<Integer> callback) {
        if (this.colorSupplier != null) {
            callback.setReturnValue(this.colorSupplier.get());
        }
    }

    @Override
    public Supplier<Integer> getSupplier() {
        return this.colorSupplier;
    }

    @Override
    public void setSupplier(Supplier<Integer> supplier) {
        this.colorSupplier = supplier;
    }
}