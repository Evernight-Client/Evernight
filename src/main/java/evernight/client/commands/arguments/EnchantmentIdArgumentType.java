package evernight.client.commands.arguments;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import evernight.client.ClientAccess;
import evernight.client.render.text.Translations;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.enchantment.Enchantment;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.stream.Stream;

public class EnchantmentIdArgumentType implements ArgumentType<String>, ClientAccess {
    @Override
    public String parse(StringReader reader) throws CommandSyntaxException {
        String enchantmentId = reader.readString();
        ClientLevel level = ClientAccess.evernightMinecraft.level;
        RegistryAccess registryAccess = level.registryAccess();
        ResourceKey<Registry<Enchantment>> enchantmentKey = Registries.ENCHANTMENT;
        Registry<Enchantment> enchantments = registryAccess.lookupOrThrow(enchantmentKey);
        Identifier identifier = Identifier.parse(enchantmentId);
        Optional<?> enchantment = enchantments.get(identifier);
        Supplier<CommandSyntaxException> exceptionSupplier = () -> {
            DynamicCommandExceptionType unknownEnchantmentType = new DynamicCommandExceptionType(argument -> {
                String argumentText = String.valueOf(argument);
                String errorMessage = Translations.ui("commands.Arguments.EnchantmentNotFoundPrefix").concat(argumentText);
                return Component.nullToEmpty(errorMessage);
            }
            );
            return unknownEnchantmentType.create(enchantmentId);
        };
        if (enchantment.isEmpty()) {
            throw exceptionSupplier.get();
        }
        return enchantmentId;
    }

    @Override
    public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
        ClientLevel level = ClientAccess.evernightMinecraft.level;
        RegistryAccess registryAccess = level.registryAccess();
        ResourceKey<Registry<Enchantment>> enchantmentKey = Registries.ENCHANTMENT;
        Registry<Enchantment> enchantments = registryAccess.lookupOrThrow(enchantmentKey);
        Set<Identifier> keys = enchantments.keySet();
        Stream<String> names = keys.stream().map(Identifier::toShortLanguageKey);
        return SharedSuggestionProvider.suggest(names, builder);
    }
}
