package evernight.client.commands.social.Say;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import evernight.client.utils.chat.ChatUtils;
import evernight.client.commands.Command;
import net.minecraft.commands.SharedSuggestionProvider;

public final class SayCommand extends Command {
    public SayCommand() {
        super("say");
    }

    @Override
    public void exec(LiteralArgumentBuilder<SharedSuggestionProvider> commandBuilder) {
        StringArgumentType messageArgumentType = StringArgumentType.greedyString();
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> messageArgument = Command.argument("message", messageArgumentType);
        com.mojang.brigadier.Command<SharedSuggestionProvider> sendMessage = context -> {
            Class<String> messageType = String.class;
            String messageKey = "message";
            CommandContext<SharedSuggestionProvider> messageContext = context;
            String message = (messageContext.getArgument(messageKey, messageType));
            ChatUtils.sendChatOrCommand(message);
            return 1;
        };
        ArgumentBuilder<SharedSuggestionProvider, ?> messageBranch = messageArgument.executes(sendMessage);
        commandBuilder.then(messageBranch);
    }
}