package evernight.client.commands.arguments;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import evernight.client.render.text.Translations;
import evernight.client.settings.core.NamedEntry;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;

import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

public class EnumArgumentType<T extends Enum<T>> implements ArgumentType<T> {
    private final Class<T> enumClass;
    private final String argumentLabel;

    public EnumArgumentType(Class<T> enumClass) {
        this(enumClass, "Enum");
    }

    public EnumArgumentType(Class<T> enumClass, String argumentLabel) {
        this.enumClass = enumClass;
        this.argumentLabel = argumentLabel;
    }

    private String getEnumName(T value) {
        if (value instanceof NamedEntry namedEntry) {
            return namedEntry.getName();
        }
        return value.name().toLowerCase(Locale.ROOT);
    }

    @Override
    public T parse(StringReader reader) throws CommandSyntaxException {
        String requestedName = reader.readString();
        T[] enumConstants = this.enumClass.getEnumConstants();
        for (T enumConstant : enumConstants) {
            String candidateName = this.getEnumName(enumConstant);
            if (candidateName.equalsIgnoreCase(requestedName)) {
                return enumConstant;
            }
        }
        DynamicCommandExceptionType unknownValueException = new DynamicCommandExceptionType(invalidValue -> {
            Object[] errorArguments = new Object[2];
            errorArguments[0] = this.argumentLabel;
            errorArguments[1] = invalidValue;
            String errorMessage = Translations.format("commands.Arguments.UnknownEnum", errorArguments);
            return Component.literal(errorMessage);
        });
        throw unknownValueException.create(requestedName);
    }

    @Override
    public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
        T[] enumConstants = this.enumClass.getEnumConstants();
        Stream<String> enumNames = Arrays.stream(enumConstants).map(this::getEnumName);
        return SharedSuggestionProvider.suggest(enumNames, builder);
    }
}
