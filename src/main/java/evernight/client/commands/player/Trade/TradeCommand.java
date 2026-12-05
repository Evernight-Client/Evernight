package evernight.client.commands.player.Trade;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import evernight.client.ClientContext;
import evernight.client.gui.screens.trade.TradeEditorScreen;
import evernight.client.gui.screens.trade.TradeManagerScreen;
import evernight.client.managers.registry.CommandRegistry;
import evernight.client.managers.registry.TradeRegistry;
import evernight.client.render.text.Translations;
import evernight.client.utils.chat.ChatUtils;
import evernight.client.utils.inventory.TradeDefinition;
import evernight.client.utils.inventory.TradeEnchantmentEntry;
import net.minecraft.core.DefaultedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent.RunCommand;
import net.minecraft.network.chat.*;
import net.minecraft.network.chat.HoverEvent.ShowText;
import net.minecraft.world.item.Item;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import evernight.client.commands.arguments.EnchantmentIdArgumentType;
import evernight.client.commands.arguments.FancyStringArgument;
import evernight.client.commands.arguments.RegistryArgumentType;
import evernight.client.commands.arguments.RegistryEntryArgument;
import evernight.client.managers.registry.Registry;
import evernight.client.commands.Command;
import net.minecraft.commands.SharedSuggestionProvider;

public final class TradeCommand extends Command {
    public TradeCommand() {
        super("trade");
    }

    private static Component createTradeListEntry(TradeDefinition trade) {
        String prefix = CommandRegistry.getPrefix();
        String tradeName = trade.getName();
        String editCommand = prefix + "trade edit " + tradeName;
        String name = trade.getName();
        MutableComponent component = Component.literal(name);
        ShowText hoverEvent = new ShowText(Component.literal(Translations.ui("commands.Trade.ClickToEdit")));
        RunCommand clickEvent = new RunCommand(editCommand);
        UnaryOperator<Style> entryStyle = style -> {
            Style hoverStyle = style.withHoverEvent(hoverEvent);
            return hoverStyle.withClickEvent(clickEvent);
        };
        component.withStyle(entryStyle);
        return component;
    }

    private int openNewTradeEditor(CommandContext<SharedSuggestionProvider> context) {
        String name = context.getArgument("name", String.class);
        TradeEditorScreen editor = new TradeEditorScreen(name);
        TradeCommand command = this;
        return command.scheduleScreenChange(editor);
    }

    private int deleteTrade(CommandContext<SharedSuggestionProvider> context) {
        TradeDefinition trade = context.getArgument("trade", TradeDefinition.class);
        Registry<TradeDefinition> registry = ClientContext.tradeRegistry;
        registry.unregisterEntry(trade);
        String message = Translations.format("commands.Trade.Deleted", trade.getName());
        MutableComponent component = Component.literal(message);
        MessageSignature signature = ChatUtils.createSignature(-1);
        ChatUtils.printChat(component, signature);
        return 1;
    }

    private int clearEnchantments(CommandContext<SharedSuggestionProvider> context) {
        TradeDefinition trade = context.getArgument("trade", TradeDefinition.class);
        List<TradeEnchantmentEntry> enchantments = trade.enchants();
        enchantments.clear();
        String message = Translations.format("commands.Trade.EnchantsCleared", trade.getName());
        MutableComponent component = Component.literal(message);
        MessageSignature signature = ChatUtils.createSignature(-1);
        ChatUtils.printChat(component, signature);
        return 1;
    }

    @Override
    public void exec(LiteralArgumentBuilder<SharedSuggestionProvider> root) {
        LiteralArgumentBuilder<SharedSuggestionProvider> literalBranch = Command.literal("new");
        FancyStringArgument nameArgumentType = FancyStringArgument.fancyString();
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> argumentBranch = Command.argument("name", nameArgumentType);
        DefaultedRegistry<Item> fromRegistry = BuiltInRegistries.ITEM;
        ArgumentType<?> fromItemType = RegistryEntryArgument.registry(fromRegistry);
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> fromArgument = Command.argument("from", fromItemType);
        DefaultedRegistry<Item> toRegistry = BuiltInRegistries.ITEM;
        ArgumentType<?> toItemType = RegistryEntryArgument.registry(toRegistry);
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> toArgument = Command.argument("to", toItemType);
        IntegerArgumentType priceType = IntegerArgumentType.integer(1, 64);
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> priceArgument = Command.argument("max_price", priceType);
        com.mojang.brigadier.Command<SharedSuggestionProvider> priceCallback = this::createTrade;
        ArgumentBuilder<SharedSuggestionProvider, ?> priceBranch = priceArgument.executes(priceCallback);
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> createTradeBranchBuilder = toArgument.then(priceBranch);
        com.mojang.brigadier.Command<SharedSuggestionProvider> createTradeBranchCallback = this::createTrade;
        ArgumentBuilder<SharedSuggestionProvider, ?> createTradeBranch = createTradeBranchBuilder.executes(createTradeBranchCallback);
        ArgumentBuilder<SharedSuggestionProvider, ?> itemsBranch = fromArgument.then(createTradeBranch);
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> newEditorBranchBuilder = argumentBranch.then(itemsBranch);
        com.mojang.brigadier.Command<SharedSuggestionProvider> newEditorBranchCallback = this::openNewTradeEditor;
        ArgumentBuilder<SharedSuggestionProvider, ?> newEditorBranch = newEditorBranchBuilder.executes(newEditorBranchCallback);
        ArgumentBuilder<SharedSuggestionProvider, ?> newBranch = literalBranch.then(newEditorBranch);
        root.then(newBranch);
        literalBranch = Command.literal("edit");
        TradeRegistry capturedEditRegistry = ClientContext.tradeRegistry;
        RegistryArgumentType editArgumentType = RegistryArgumentType.create(capturedEditRegistry);
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> editArgument = Command.argument("trade", editArgumentType);
        com.mojang.brigadier.Command<SharedSuggestionProvider> editCallback = this::editTrade;
        ArgumentBuilder<SharedSuggestionProvider, ?> editTradeBranch = editArgument.executes(editCallback);
        ArgumentBuilder<SharedSuggestionProvider, ?> editBranch = literalBranch.then(editTradeBranch);
        root.then(editBranch);
        literalBranch = Command.literal("delete");
        TradeRegistry capturedDeleteRegistry = ClientContext.tradeRegistry;
        RegistryArgumentType deleteArgumentType = RegistryArgumentType.create(capturedDeleteRegistry);
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> deleteArgument = Command.argument("trade", deleteArgumentType);
        com.mojang.brigadier.Command<SharedSuggestionProvider> deleteCallback = this::deleteTrade;
        ArgumentBuilder<SharedSuggestionProvider, ?> deleteTradeBranch = deleteArgument.executes(deleteCallback);
        ArgumentBuilder<SharedSuggestionProvider, ?> deleteBranch = literalBranch.then(deleteTradeBranch);
        root.then(deleteBranch);
        literalBranch = Command.literal("enchant");
        TradeRegistry capturedEnchantRegistry = ClientContext.tradeRegistry;
        RegistryArgumentType enchantArgumentType = RegistryArgumentType.create(capturedEnchantRegistry);
        argumentBranch = Command.argument("trade", enchantArgumentType);
        LiteralArgumentBuilder<SharedSuggestionProvider> clearBuilder = Command.literal("clear");
        com.mojang.brigadier.Command<SharedSuggestionProvider> clearCallback = this::clearEnchantments;
        ArgumentBuilder<SharedSuggestionProvider, ?> clearBranch = clearBuilder.executes(clearCallback);
        argumentBranch = argumentBranch.then(clearBranch);
        EnchantmentIdArgumentType enchantmentType = new EnchantmentIdArgumentType();
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> enchantmentArgument = Command.argument("enchantment", enchantmentType);
        IntegerArgumentType levelType = IntegerArgumentType.integer();
        RequiredArgumentBuilder<SharedSuggestionProvider, ?> levelArgument = Command.argument("lvl", levelType);
        com.mojang.brigadier.Command<SharedSuggestionProvider> enchantmentCallback = this::addEnchantment;
        ArgumentBuilder<SharedSuggestionProvider, ?> levelBranch = levelArgument.executes(enchantmentCallback);
        ArgumentBuilder<SharedSuggestionProvider, ?> addEnchantmentBranch = enchantmentArgument.then(levelBranch);
        ArgumentBuilder<SharedSuggestionProvider, ?> enchantsBranch = argumentBranch.then(addEnchantmentBranch);
        ArgumentBuilder<SharedSuggestionProvider, ?> enchantBranch = literalBranch.then(enchantsBranch);
        root.then(enchantBranch);
        LiteralArgumentBuilder<SharedSuggestionProvider> listBuilder = Command.literal("list");
        com.mojang.brigadier.Command<SharedSuggestionProvider> listCallback = this::listTrades;
        ArgumentBuilder<SharedSuggestionProvider, ?> listBranch = listBuilder.executes(listCallback);
        root.then(listBranch);
        com.mojang.brigadier.Command<SharedSuggestionProvider> screenCallback = context -> {
            TradeManagerScreen tradeScreen = new TradeManagerScreen();
            TradeCommand command = this;
            return command.scheduleScreenChange(tradeScreen);
        };
        root.executes(screenCallback);
    }

    private int createTrade(CommandContext<SharedSuggestionProvider> context) {
        String name = context.getArgument("name", String.class);
        Item fromItem = context.getArgument("from", Item.class);
        Item toItem = context.getArgument("to", Item.class);
        int maxPrice;
        try {
            Integer priceValue = context.getArgument("max_price", Integer.class);
            maxPrice = priceValue;
        } catch (IllegalArgumentException missingPrice) {
            maxPrice = 64;
        }
        TradeDefinition createdTrade = new TradeDefinition(name, fromItem, toItem, maxPrice, new ArrayList<>());
        TradeRegistry registry = ClientContext.tradeRegistry;
        registry.registerTrade(createdTrade);
        String message = Translations.format("commands.Trade.Created", name);
        MutableComponent component = Component.literal(message);
        MessageSignature signature = ChatUtils.createSignature(-1);
        ChatUtils.printChat(component, signature);
        return 1;
    }

    private int editTrade(CommandContext<SharedSuggestionProvider> context) {
        TradeDefinition trade = context.getArgument("trade", TradeDefinition.class);
        TradeEditorScreen editor = new TradeEditorScreen(trade);
        TradeCommand command = this;
        return command.scheduleScreenChange(editor);
    }

    private int addEnchantment(CommandContext<SharedSuggestionProvider> context) {
        TradeDefinition trade = context.getArgument("trade", TradeDefinition.class);
        String enchantment = context.getArgument("enchantment", String.class);
        int level = context.getArgument("lvl", Integer.class);
        List<TradeEnchantmentEntry> enchantments = trade.enchants();
        TradeEnchantmentEntry enchantmentEntry = new TradeEnchantmentEntry(enchantment, level);
        enchantments.add(enchantmentEntry);
        String message = Translations.format("commands.Trade.EnchantAdded", enchantment, level, trade.getName());
        MutableComponent component = Component.literal(message);
        MessageSignature signature = ChatUtils.createSignature(-1);
        ChatUtils.printChat(component, signature);
        return 1;
    }

    private int listTrades(CommandContext<SharedSuggestionProvider> context) {
        TradeRegistry registry = ClientContext.tradeRegistry;
        List<TradeDefinition> trades = registry.getRegistry();
        Stream<TradeDefinition> tradeStream = trades.stream();
        Function<TradeDefinition, Component> entryMapper = TradeCommand::createTradeListEntry;
        Stream<Component> entryStream = tradeStream.map(entryMapper);
        List<Component> entries = entryStream.toList();
        if (entries.isEmpty()) {
            MutableComponent emptyComponent = Component.literal(Translations.ui("commands.Trade.Empty"));
            ChatUtils.printChat(emptyComponent, -1);
            return 1;
        } else {
            MutableComponent component = Component.empty();
            component.append(Translations.ui("commands.Trade.ListHeader"));
            MutableComponent separatorComponent = Component.literal(Translations.ui("commands.Trade.ListSeparator"));
            Component formattedEntries = ComponentUtils.formatList(entries, separatorComponent);
            component.append(formattedEntries);
            ChatUtils.printChat(component, -1);
            return 1;
        }
    }
}