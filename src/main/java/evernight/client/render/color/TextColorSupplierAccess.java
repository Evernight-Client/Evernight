package evernight.client.render.color;

import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

public interface TextColorSupplierAccess {
    @Nullable
    Supplier<Integer> getSupplier();

    void setSupplier(@Nullable Supplier<Integer> supplier);
}