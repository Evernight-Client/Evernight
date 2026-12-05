package evernight.client.utils.inventory;

import com.mojang.serialization.Lifecycle;
import net.minecraft.core.DefaultedMappedRegistry;
import net.minecraft.core.DefaultedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.Registry;
import net.minecraft.core.WritableRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

public final class CustomItemRegistries {
    private static final List<RegistryInstaller> registryInstallers = new ArrayList<>();
    public static final DefaultedRegistry<Item> foodItems = createFilteredItemRegistry(
            "food", (Predicate<Item>) ItemUtils::isFood
    );
    public static final DefaultedRegistry<Item> smithingTemplates = createFilteredItemRegistry(
            "templates", (Predicate<Item>) ItemUtils::isSmithingTemplate
    );
    public static final DefaultedRegistry<Item> trimMaterials = createFilteredItemRegistry(
            "trim_materials", (Predicate<Item>) ItemUtils::providesTrimMaterial
    );

    private CustomItemRegistries() {
    }

    public static void initialize() {
        registryInstallers.forEach(RegistryInstaller::installContents);
    }

    private static DefaultedRegistry<Item> createDeferredRegistry(
            String path, String defaultEntry, Consumer<WritableRegistry<Item>> installer) {
        Identifier registryId = Identifier.fromNamespaceAndPath("evernight", path);
        ResourceKey<Registry<Item>> registryKey = ResourceKey.createRegistryKey(registryId);
        DefaultedMappedRegistry<Item> registry = new DefaultedMappedRegistry<>(defaultEntry, registryKey, Lifecycle.stable(), false);
        registryInstallers.add(new RegistryInstaller(registry, installer));
        return registry;
    }

    private static DefaultedRegistry<Item> createFilteredItemRegistry(String path, Predicate<Item> itemFilter) {
        return createDeferredRegistry(path,
                "air",
                targetRegistry -> BuiltInRegistries.ITEM.listElements()
                        .filter(candidateHolder -> itemFilter.test(candidateHolder.value()))
                        .forEach(matchingHolder -> {
                            ResourceKey<Item> itemKey = matchingHolder.key();
                            targetRegistry.register(itemKey, matchingHolder.value(), RegistrationInfo.BUILT_IN);
                        }));
    }

    record RegistryInstaller(WritableRegistry<Item> registry, Consumer<WritableRegistry<Item>> installer) {
        public Consumer<WritableRegistry<Item>> getInstaller() {
            return this.installer;
        }

        public void installContents() {
            this.installer.accept(this.registry);
        }

        public WritableRegistry<Item> getRegistry() {
            return this.registry;
        }
    }
}
