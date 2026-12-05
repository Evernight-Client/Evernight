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
import evernight.client.utils.collections.NamedRegistryEntry;
import evernight.client.utils.collections.RegistryGroupMatcher;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiPredicate;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.stream.Stream;

public class RegistryEntryArgument<T> implements ArgumentType<T>, ClientAccess {
    private final BiPredicate<CommandContext<?>, Object> suggestionFilter;
    private final Registry<T> registry;

    public RegistryEntryArgument(Registry<T> registry, BiPredicate<CommandContext<?>, Object> suggestionFilter) {
        this.suggestionFilter = suggestionFilter;
        this.registry = registry;
    }

    public static <T> ArgumentType<T> registry(Registry<T> registry, BiPredicate<CommandContext<?>, Object> suggestionFilter) {
        return new RegistryEntryArgument<>(registry, suggestionFilter);
    }

    public static <T> ArgumentType<T> registry(Registry<T> registry) {
        return new RegistryEntryArgument<>(registry, (ignoredContext, ignoredEntry) -> true);
    }

    public static <T> ArgumentType<Object[]> aliased(Registry<T> registry, IntFunction<? extends Object[]> arrayFactory) {
        return new RegistryEntryArgument.GroupedEntries<>(registry, (ignoredContext, ignoredEntry) -> true, arrayFactory);
    }

    public static <T> ArgumentType<Object[]> aliased(Registry<T> registry,
            BiPredicate<CommandContext<?>, Object> suggestionFilter, IntFunction<? extends Object[]> arrayFactory) {
        return new RegistryEntryArgument.GroupedEntries<>(registry, suggestionFilter, arrayFactory);
    }

    @Override
    public T parse(StringReader reader) throws CommandSyntaxException {
        String input = reader.readString();
        Registry<T> registrySnapshot = this.registry;
        Identifier id = Identifier.parse(input);
        Optional<Holder.Reference<T>> entry = registrySnapshot.get(id);
        Supplier<CommandSyntaxException> missingEntry = () -> {
            DynamicCommandExceptionType exceptionTypeSnapshot = new DynamicCommandExceptionType(missingValue -> {
                String argumentText = String.valueOf(missingValue);
                String message = Translations.ui("commands.Arguments.MissingEntryPrefix").concat(argumentText);
                return Component.nullToEmpty(message);
            }
            );
            return exceptionTypeSnapshot.create(input);
        };
        Holder.Reference<T> holder = entry.orElseThrow(missingEntry);
        return holder.value();
    }

    @Override
    public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
        Registry<T> registrySnapshot = this.registry;
        Set<Identifier> ids = registrySnapshot.keySet();
        Stream<String> suggestions = ids.stream()
                .filter(id -> this.suggestionFilter.test(context, this.registry.getValue(id)))
                .map(Identifier::toShortLanguageKey);
        return SharedSuggestionProvider.suggest(suggestions, builder);
    }

    public static class GroupedEntries<T> implements ArgumentType<Object[]>, ClientAccess {
        private final Registry<T> registry;
        private final RegistryGroupMatcher groupMatcher;
        private final BiPredicate<CommandContext<?>, Object> suggestionFilter;
        private final IntFunction<? extends Object[]> arrayFactory;

        public GroupedEntries(Registry<T> registry, BiPredicate<CommandContext<?>, Object> suggestionFilter,
                IntFunction<? extends Object[]> arrayFactory) {
            this.registry = registry;
            this.groupMatcher = RegistryGroupMatcher.forRegistry(registry);
            this.suggestionFilter = suggestionFilter;
            this.arrayFactory = arrayFactory;
        }

        private static Object entryValue(Object entry) {
            return ((NamedRegistryEntry) entry).value();
        }

        @Override
        public Object[] parse(StringReader reader) throws CommandSyntaxException {
            String input = reader.readString();
            Collection<?> groupEntries = this.groupMatcher.getGroupEntries(input);
            if (!groupEntries.isEmpty()) {
                Object[] values = groupEntries.stream().map(GroupedEntries::entryValue).toArray();
                Object[] result = this.arrayFactory.apply(values.length);
                System.arraycopy(values, 0, result, 0, values.length);
                return result;
            }
            Registry<T> registrySnapshot = this.registry;
            Identifier id = Identifier.parse(input);
            Optional<Holder.Reference<T>> entry = registrySnapshot.get(id);
            Supplier<CommandSyntaxException> missingEntry = () -> {
                DynamicCommandExceptionType exceptionTypeSnapshot = new DynamicCommandExceptionType(
                        missingValue -> {
                            String argumentText = String.valueOf(missingValue);
                            String message = Translations.ui("commands.Arguments.MissingEntryPrefixColon").concat(argumentText);
                            return Component.nullToEmpty(message);
                        }
                );
                return exceptionTypeSnapshot.create(input);
            };
            Holder.Reference<T> holder = entry.orElseThrow(missingEntry);
            T value = holder.value();
            Object[] result = this.arrayFactory.apply(1);
            result[0] = value;
            return result;
        }

        @Override
        public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
            Collection<String> groupNames = this.groupMatcher.getGroupNames();
            Stream<String> groupSuggestions = groupNames.stream().filter(candidateName -> {
                Collection<?> groupEntries = this.groupMatcher.getGroupEntries(candidateName);
                return groupEntries.stream().map(GroupedEntries::entryValue)
                        .anyMatch(candidateValue -> this.suggestionFilter.test(context, candidateValue));
            });
            Registry<T> registrySnapshot = this.registry;
            Set<Identifier> ids = registrySnapshot.keySet();
            Stream<String> entrySuggestions = ids.stream()
                    .filter(id -> this.suggestionFilter.test(context, this.registry.getValue(id)))
                    .map(Identifier::toShortLanguageKey);
            Stream<String> suggestions = Stream.concat(groupSuggestions, entrySuggestions);
            return SharedSuggestionProvider.suggest(suggestions, builder);
        }
    }
}
