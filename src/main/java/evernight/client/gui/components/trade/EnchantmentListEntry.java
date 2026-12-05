package evernight.client.gui.components.trade;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.enchantment.Enchantment;

public record EnchantmentListEntry(ResourceKey<Enchantment> enchantmentKey, int level, String name) {
}