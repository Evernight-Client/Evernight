package evernight.client.commands.social.Chatfilter;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import evernight.client.ClientContext;
import evernight.client.managers.registry.ChatFilterRegistry;
import evernight.client.render.text.Translations;
import evernight.client.utils.chat.ChatFilterEntry;
import evernight.client.utils.chat.ChatUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;

import java.util.Iterator;
import java.util.List;
import evernight.client.commands.arguments.ChatFilterArgumentType;
import evernight.client.commands.arguments.FancyStringArgument;
import evernight.client.commands.Command;
import net.minecraft.commands.SharedSuggestionProvider;

public final class ChatfilterCommand extends Command {
    public ChatfilterCommand() {
        super("chatfilter");
    }

    @Override
    public void exec(LiteralArgumentBuilder<SharedSuggestionProvider> commandBuilder) {
        LiteralArgumentBuilder<SharedSuggestionProvider> branchBuilder = Command.literal("add");
        FancyStringArgument idTypeArgument = FancyStringArgument.fancyString();
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> idArgument = Command.argument("id", idTypeArgument);
        StringArgumentType filterTypeArgument = StringArgumentType.greedyString();
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> filterBuilder = Command.argument("filter", filterTypeArgument);
        com.mojang.brigadier.Command<SharedSuggestionProvider> addCommand = addContext -> {
            Class<String> idType = String.class;
            String idKey = "id";
            CommandContext<SharedSuggestionProvider> idContext = addContext;
            String filterId = (idContext.getArgument(idKey, idType));
            Class<String> filterType = String.class;
            String filterKey = "filter";
            CommandContext<SharedSuggestionProvider> filterContext = addContext;
            String filterText = (filterContext.getArgument(filterKey, filterType));
            ChatFilterRegistry registryCapture = ClientContext.chatFilterRegistry;
            String capturedFilterId = filterId;
            ChatFilterRegistry containsRegistry = registryCapture;
            if (containsRegistry.containsId(capturedFilterId)) {
                Object[] duplicateMessageArguments = new Object[]{filterId};
                String duplicateMessageText = Translations.format("commands.Chatfilter.Duplicate", duplicateMessageArguments);
                Component duplicateMessage = Component.nullToEmpty(duplicateMessageText);
                MessageSignature duplicateSignature = ChatUtils.createSignature(-3469856);
                ChatUtils.MessagePriority duplicatePriority = ChatUtils.MessagePriority.MID;
                ChatUtils.printChat(duplicateMessage, duplicateSignature, duplicatePriority);
            } else {
                registryCapture = ClientContext.chatFilterRegistry;
                registryCapture.add((filterId), (filterText));
                Object[] addedMessageArguments = new Object[]{filterId};
                String addedMessageText = Translations.format("commands.Chatfilter.Added", addedMessageArguments);
                Component addedMessage = Component.nullToEmpty(addedMessageText);
                MessageSignature addedSignature = ChatUtils.createSignature(-3469857);
                ChatUtils.printChat(addedMessage, addedSignature);
            }
            return 1;
        };
        ArgumentBuilder<SharedSuggestionProvider, ?> filterArgumentBranch = filterBuilder.executes(addCommand);
        ArgumentBuilder<SharedSuggestionProvider, ?> addArguments = idArgument.then(filterArgumentBranch);
        ArgumentBuilder<SharedSuggestionProvider, ?> addBranch = branchBuilder.then(addArguments);
        LiteralArgumentBuilder<SharedSuggestionProvider> parentBuilder = commandBuilder.then(addBranch);
        branchBuilder = Command.literal("remove");
        ChatFilterArgumentType entryTypeArgument = new ChatFilterArgumentType();
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> removeArgument = Command.argument("id", entryTypeArgument);
        com.mojang.brigadier.Command<SharedSuggestionProvider> removeCommand = removeContext -> {
            Class<ChatFilterEntry> entryType = ChatFilterEntry.class;
            String entryKey = "id";
            CommandContext<SharedSuggestionProvider> entryContext = removeContext;
            ChatFilterEntry selectedEntry = (entryContext.getArgument(entryKey, entryType));
            ChatFilterEntry entryToRemove = selectedEntry;
            ChatFilterRegistry removeRegistry = ClientContext.chatFilterRegistry;
            removeRegistry.remove(entryToRemove);
            Object[] removedMessageArgumentArray = new Object[1];
            removedMessageArgumentArray[0] = selectedEntry.id();
            String removedMessageText = Translations.format("commands.Chatfilter.Removed", removedMessageArgumentArray);
            Component removedMessage = Component.nullToEmpty(removedMessageText);
            MessageSignature removedSignature = ChatUtils.createSignature(-3469858);
            ChatUtils.printChat(removedMessage, removedSignature);
            return 1;
        };
        ArgumentBuilder<SharedSuggestionProvider, ?> removeArgumentBranch = removeArgument.executes(removeCommand);
        ArgumentBuilder<SharedSuggestionProvider, ?> removeBranch = branchBuilder.then(removeArgumentBranch);
        parentBuilder = parentBuilder.then(removeBranch);
        LiteralArgumentBuilder<SharedSuggestionProvider> listBuilder = Command.literal("list");
        com.mojang.brigadier.Command<SharedSuggestionProvider> listCommand = listContext -> {
            Object[] countMessageArgumentArray = new Object[1];
            ChatFilterRegistry countRegistryCapture = ClientContext.chatFilterRegistry;
            int filterCount = countRegistryCapture.size();
            countMessageArgumentArray[0] = filterCount;
            String countMessageText = Translations.format("commands.Chatfilter.Count", countMessageArgumentArray);
            Component countMessage = Component.nullToEmpty(countMessageText);
            MessageSignature countSignature = ChatUtils.createSignature(-3569855);
            ChatUtils.printChat(countMessage, countSignature);
            int rowSignatureId = -3469852;
            ChatFilterRegistry listRegistryCapture = ClientContext.chatFilterRegistry;
            List<String> filterDescriptions = listRegistryCapture.describeFilters();
            Iterator<String> descriptionIterator = filterDescriptions.iterator();
            while (descriptionIterator.hasNext()) {
                String description = descriptionIterator.next();
                Component descriptionMessage = Component.nullToEmpty(description);
                rowSignatureId++;
                MessageSignature descriptionSignature = ChatUtils.createSignature(rowSignatureId);
                ChatUtils.printChat(descriptionMessage, descriptionSignature);
            }
            return 1;
        };
        ArgumentBuilder<SharedSuggestionProvider, ?> listBranch = listBuilder.executes(listCommand);
        parentBuilder.then(listBranch);
    }
}