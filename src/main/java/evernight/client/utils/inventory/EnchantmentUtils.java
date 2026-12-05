package evernight.client.utils.inventory;

import evernight.client.ClientAccess;
import it.unimi.dsi.fastutil.objects.Object2IntMap.Entry;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;

import java.util.*;

public final class EnchantmentUtils implements ClientAccess {
    private EnchantmentUtils() {
        throw new IllegalArgumentException("Illegal constructor call");
    }

    public static int getLevel(ResourceKey<Enchantment> enchantment, ItemStack stack) {
        if (stack.isEmpty()) {
            return 0;
        }
        Iterator<Entry<Holder<Enchantment>>> iterator = getEntries(stack).iterator();
        while (iterator.hasNext()) {
            Entry<Holder<Enchantment>> entry = iterator.next();
            if (entry.getKey().is(enchantment)) {
                return entry.getIntValue();
            }
        }
        return 0;
    }

    public static int getLevel(ResourceKey<Enchantment> enchantment, EquipmentSlot slot, LivingEntity entity) {
        ItemStack stack = entity.getItemBySlot(slot);
        return getLevel(enchantment, stack);
    }

    public static int getLevel(ResourceKey<Enchantment> enchantment, EquipmentSlot slot) {
        LocalPlayer player = ClientAccess.evernightMinecraft.player;
        return getLevel(enchantment, slot, player);
    }

    public static boolean hasEnchantment(ResourceKey<Enchantment> enchantment, ItemStack stack) {
        return getLevel(enchantment, stack) > 0;
    }

    public static boolean hasEnchantment(ResourceKey<Enchantment> enchantment, EquipmentSlot slot, LivingEntity entity) {
        return getLevel(enchantment, slot, entity) > 0;
    }

    public static boolean hasEnchantment(ResourceKey<Enchantment> enchantment, EquipmentSlot slot) {
        return getLevel(enchantment, slot) > 0;
    }

    public static Map<ResourceKey<Enchantment>, Integer> getLevels(ItemStack stack) {
        if (stack.isEmpty()) {
            return Collections.emptyMap();
        }
        HashMap<ResourceKey<Enchantment>, Integer> levels = new HashMap<>();
        Iterator<Entry<Holder<Enchantment>>> iterator = getEntries(stack).iterator();
        while (iterator.hasNext()) {
            Entry<Holder<Enchantment>> entry = iterator.next();
            Optional<ResourceKey<Enchantment>> key = entry.getKey().unwrapKey();
            if (!key.isEmpty()) {
                ResourceKey<Enchantment> enchantmentKey = key.get();
                int level = entry.getIntValue();
                levels.put(enchantmentKey, level);
            }
        }
        return levels;
    }

    private static Set<Entry<Holder<Enchantment>>> getEntries(ItemStack stack) {
        Item enchantedBook = Items.ENCHANTED_BOOK;
        if (stack.is(enchantedBook) && stack.has(DataComponents.STORED_ENCHANTMENTS)) {
            return stack.get(DataComponents.STORED_ENCHANTMENTS).entrySet();
        } else {
            return stack.getEnchantments().entrySet();
        }
    }

    public static Holder<Enchantment> getHolder(ResourceKey<Enchantment> enchantment) {
        ClientLevel level = ClientAccess.evernightMinecraft.level;
        return level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).get(enchantment.identifier()).orElse(null);
    }

    public static Holder<Enchantment> getHolder(String name) {
        ResourceKey<Enchantment> key = getKey(name);
        return getHolder(key);
    }

    public static ResourceKey<Enchantment> getKey(String name) {
        ResourceKey<Registry<Enchantment>> registryKey = Registries.ENCHANTMENT;
        Identifier identifier = Identifier.withDefaultNamespace(name);
        return ResourceKey.create(registryKey, identifier);
    }
}
