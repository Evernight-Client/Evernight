package evernight.client.commands.arguments;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.BuiltInExceptionProvider;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import evernight.client.settings.types.BooleanSetting;

import java.util.Collection;
import java.util.concurrent.CompletableFuture;

public class BooleanSettingArgument implements ArgumentType<Boolean> {
    private static final Collection<String> EXAMPLES;

    static {
        EXAMPLES = java.util.List.of("true", "false", "toggle");
    }

    private final BooleanSetting setting;

    public BooleanSettingArgument(BooleanSetting setting) {
        this.setting = setting;
    }

    public static BooleanSettingArgument bool(BooleanSetting setting) {
        return new BooleanSettingArgument(setting);
    }

    public static boolean getBool(CommandContext<?> context, String name) {
        return context.getArgument(name, Boolean.class);
    }

    @Override
    public Boolean parse(StringReader reader) throws CommandSyntaxException {
        String input = reader.readString();
        if (input.equals("0") || input.equalsIgnoreCase("false")) {
            return false;
        }
        if (input.equals("1") || input.equalsIgnoreCase("true")) {
            return true;
        }
        if (input.equalsIgnoreCase("toggle")) {
            return !this.setting.getValue();
        }
        BuiltInExceptionProvider exceptionProvider = CommandSyntaxException.BUILT_IN_EXCEPTIONS;
        DynamicCommandExceptionType invalidBoolean = exceptionProvider.readerInvalidBool();
        throw invalidBoolean.createWithContext(reader, input);
    }

    @Override
    public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
        String remaining = builder.getRemainingLowerCase();
        if ("true".startsWith(remaining)) {
            builder.suggest("true");
        }
        if ("false".startsWith(remaining)) {
            builder.suggest("false");
        }
        if ("toggle".startsWith(remaining)) {
            builder.suggest("toggle");
        }
        return builder.buildFuture();
    }

    @Override
    public Collection<String> getExamples() {
        return EXAMPLES;
    }
}
