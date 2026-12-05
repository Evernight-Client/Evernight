package evernight.client.utils.collections;

import evernight.client.utils.inventory.ItemRegistryGroupMatcher;
import evernight.client.utils.world.BlockRegistryGroupMatcher;
import net.minecraft.core.Registry;
import net.minecraft.resources.Identifier;

import java.util.Collection;
import java.util.List;

public interface RegistryGroupMatcher {
    List<RegistryGroupMatcher> MATCHERS = createDefaultMatchers();
    EmptyRegistryGroupMatcher EMPTY = new EmptyRegistryGroupMatcher();

    static RegistryGroupMatcher forRegistry(Registry<?> registry) {
        Identifier registryId = registry.key().identifier();
        for (RegistryGroupMatcher matcher : MATCHERS) {
            if (registryId.equals(matcher.getRegistryId())) {
                return matcher;
            }
        }
        return EMPTY;
    }

    private static List<RegistryGroupMatcher> createDefaultMatchers() {
        BlockRegistryGroupMatcher blocks = new BlockRegistryGroupMatcher();
        ItemRegistryGroupMatcher items = new ItemRegistryGroupMatcher();
        return List.of(blocks, items);
    }

    Identifier getRegistryId();

    Collection<String> getGroupNames();

    Collection<NamedRegistryEntry> getGroupEntries(String groupName);
}
