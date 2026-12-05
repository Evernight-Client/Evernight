package evernight.client.utils.inventory;

import evernight.client.utils.collections.NamedRegistryEntry;
import evernight.client.utils.collections.RegistryGroupMatcher;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

import java.util.Collection;
import java.util.Collections;
import java.util.function.Function;

public class ItemRegistryGroupMatcher implements RegistryGroupMatcher {
    private static NamedRegistryEntry asItemEntry(NamedRegistryEntry entry) {
        return new NamedRegistryEntry(entry.name(), itemForEntry(entry));
    }

    private static Item itemForEntry(NamedRegistryEntry entry) {
        return ((Block) entry.value()).asItem();
    }

    @Override
    public Identifier getRegistryId() {
        return Registries.ITEM.identifier();
    }

    @Override
    public Collection<String> getGroupNames() {
        Registry<Block> blockRegistry = BuiltInRegistries.BLOCK;
        return RegistryGroupMatcher.forRegistry(blockRegistry).getGroupNames();
    }

    @Override
    public Collection<NamedRegistryEntry> getGroupEntries(String groupName) {
        Registry<Block> blockRegistry = BuiltInRegistries.BLOCK;
        Collection<NamedRegistryEntry> blockEntries = RegistryGroupMatcher.forRegistry(blockRegistry).getGroupEntries(groupName);
        if (!blockEntries.isEmpty()) {
            Function<NamedRegistryEntry, NamedRegistryEntry> toItemEntry = ItemRegistryGroupMatcher::asItemEntry;
            return blockEntries.stream().map(toItemEntry).toList();
        }
        return Collections.emptyList();
    }
}
