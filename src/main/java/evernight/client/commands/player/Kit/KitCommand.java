package evernight.client.commands.player.Kit;

import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import evernight.client.ClientContext;
import evernight.client.managers.registry.KitRegistry;
import evernight.client.render.text.Translations;
import evernight.client.utils.chat.ChatUtils;
import evernight.client.utils.inventory.Kit;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import evernight.client.commands.arguments.FancyStringArgument;
import evernight.client.commands.arguments.KitArgumentType;
import evernight.client.commands.Command;
import net.minecraft.commands.SharedSuggestionProvider;

public final class KitCommand extends Command {
    public KitCommand() {
        super("kit");
    }

    @Override
    public void exec(LiteralArgumentBuilder<SharedSuggestionProvider> root) {
        String[] saveAliasNames = {"save", "add"};
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> saveBuilder = Command.aliasedLiteral(saveAliasNames);
        ArgumentBuilder<SharedSuggestionProvider, ?> saveNameBranch = Command.argument("name", FancyStringArgument.fancyString()).executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) context -> {
            String name = context.getArgument("name", String.class);
            KitRegistry capturedRegistry = ClientContext.kitRegistry;
            capturedRegistry.captureInventory(name);
            KitRegistry selectionRegistry = ClientContext.kitRegistry;
            selectionRegistry.setCurrentKitName(name);
            Object[] messageArguments = new Object[]{name};
            String formattedMessage = Translations.format("commands.Kit.Saved", messageArguments);
            MutableComponent message = Component.literal(formattedMessage);
            ChatUtils.printChat(message, ChatUtils.createSignature(-1));
            return 1;
        });
        ArgumentBuilder<SharedSuggestionProvider, ?> saveBranch = saveBuilder.then(saveNameBranch);
        root.then(saveBranch);
        String[] removeAliasNames = {"remove", "delete", "del"};
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> removeBuilder = Command.aliasedLiteral(removeAliasNames);
        ArgumentBuilder<SharedSuggestionProvider, ?> removeKitBranch = Command.argument("kit", new KitArgumentType()).executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) context -> {
            Kit kit = context.getArgument("kit", Kit.class);
            KitRegistry registryForRemoval = ClientContext.kitRegistry;
            registryForRemoval.getRegistry().removeIf(candidate -> {
                String removedNameSnapshot = kit.getName();
                String candidateName = candidate.getName();
                return removedNameSnapshot.equalsIgnoreCase(candidateName);
            });
            Object[] formattedArguments = new Object[1];
            Kit kitForMessage = kit;
            formattedArguments[0] = kitForMessage.getName();
            Object[] messageArguments = formattedArguments;
            String formattedMessage = Translations.format("commands.Kit.Removed", messageArguments);
            MutableComponent message = Component.literal(formattedMessage);
            ChatUtils.printChat(message, ChatUtils.createSignature(-1));
            return 1;
        });
        ArgumentBuilder<SharedSuggestionProvider, ?> removeBranch = removeBuilder.then(removeKitBranch);
        root.then(removeBranch);
        LiteralArgumentBuilder<SharedSuggestionProvider> loadLiteralBuilder = Command.literal("load");
        ArgumentBuilder<SharedSuggestionProvider, ?> loadKitBranch = Command.argument("kit", new KitArgumentType()).executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) context -> {
            Kit kit = context.getArgument("kit", Kit.class);
            KitRegistry selectionRegistry = ClientContext.kitRegistry;
            String kitName = kit.getName();
            selectionRegistry.setCurrentKitName(kitName);
            Object[] formattedArguments = new Object[1];
            Kit kitForMessage = kit;
            formattedArguments[0] = kitForMessage.getName();
            Object[] messageArguments = formattedArguments;
            String formattedMessage = Translations.format("commands.Kit.Loaded", messageArguments);
            MutableComponent message = Component.literal(formattedMessage);
            ChatUtils.printChat(message, ChatUtils.createSignature(-1));
            return 1;
        });
        ArgumentBuilder<SharedSuggestionProvider, ?> loadBranch = loadLiteralBuilder.then(loadKitBranch);
        root.then(loadBranch);
        root.then(Command.literal("rename").then(
                Command.argument("kit", new KitArgumentType()).then(
                        Command.argument("name", FancyStringArgument.fancyString()).executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) context -> {
                            Kit kit = context.getArgument("kit", Kit.class);
                            String name = context.getArgument("name", String.class);
                            boolean currentKit = KitRegistry.getCurrentKit(ClientContext.kitRegistry) == kit;
                            ClientContext.kitRegistry.getRegistry().removeIf(
                                    candidate -> kit.getName().equalsIgnoreCase(candidate.getName()));
                            Kit renamedKit = new Kit(name);
                            Map<Integer, Kit.ItemDescriptor> items = kit.getItemsBySlot();
                            Map<Integer, Kit.ItemDescriptor> renamedItems = renamedKit.getItemsBySlot();
                            items.forEach(renamedItems::put);
                            ClientContext.kitRegistry.getRegistry().add(renamedKit);
                            if (currentKit) {
                                ClientContext.kitRegistry.setCurrentKitName(renamedKit.getName());
                            }
                            MutableComponent message = Component.literal(
                                    Translations.format("commands.Kit.Renamed", kit.getName(), renamedKit.getName())
                            );
                            ChatUtils.printChat(message, ChatUtils.DEFAULT_SIGNATURE);
                            return 1;
                        }))));
        root.executes((com.mojang.brigadier.Command<SharedSuggestionProvider>) context -> {
            KitRegistry currentKitRegistry = ClientContext.kitRegistry;
            Kit currentKit = KitRegistry.getCurrentKit(currentKitRegistry);
            String selectedNameResult;
            if (currentKit == null) {
                selectedNameResult = Translations.ui("commands.Kit.None");
            } else {
                selectedNameResult = currentKit.getName();
            }
            String selectedName = selectedNameResult;
            KitRegistry registryForAvailableKits = ClientContext.kitRegistry;
            Stream<String> availableNameStream = registryForAvailableKits.getRegistry().stream()
                    .filter(candidate -> candidate != currentKit).map(Kit::getName);
            String availableNames = availableNameStream.collect(Collectors.joining(", "));
            Object[] selectionMessageArguments = new Object[]{selectedName};
            String selectionMessageText = Translations.format("commands.Kit.Selected", selectionMessageArguments);
            MutableComponent selectionMessage = Component.literal(selectionMessageText);
            ChatUtils.printChat(selectionMessage, ChatUtils.createSignature(-1));
            Object[] availableMessageArguments = new Object[]{availableNames};
            String availableMessageText = Translations.format("commands.Kit.Available", availableMessageArguments);
            MutableComponent availableMessage = Component.literal(availableMessageText);
            ChatUtils.printChat(availableMessage, ChatUtils.createSignature(-341842));
            return 1;
        });
    }
}
